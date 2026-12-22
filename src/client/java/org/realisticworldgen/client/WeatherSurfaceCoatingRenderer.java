package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.fabric.WeatherSurfaceCoatingAccess;
import org.realisticworldgen.fabric.WeatherSurfaceCoatingData;
import org.realisticworldgen.fabric.WeatherLoggedCoverGeometry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Draws persisted rime and glaze as thin skins over unchanged native block geometry. */
public final class WeatherSurfaceCoatingRenderer {
    private static final int MAX_FACES=32_768,MAX_ENTRY_BUILDS_PER_FRAME=64,MAX_ENTRY_BUILDS_PER_CHUNK=64,
            MAX_FAR_ENTRY_BUILDS_PER_FRAME=64,MAX_FAR_NEIGHBOR_CHECKS_PER_FRAME=256,
            MAX_CHUNK_DISCOVERIES_PER_FRAME=256,EXACT_RADIUS_BLOCKS=96;
    private static final Identifier FROST=Identifier.fromNamespaceAndPath("realistic_worldgen","block/surface_frost");
    private static final Identifier GLAZE=Identifier.withDefaultNamespace("block/ice");
    private static final Map<Long,CachedChunk> CACHE=new HashMap<>();
    private static final Map<Long,FarBuild> FAR_CACHE=new HashMap<>();
    private static final Map<LocalMeshKey,List<WeatherSurfaceCoatingMesh.Face>> LOCAL_MESHES=
            new LinkedHashMap<>(1024,.75f,true){@Override protected boolean removeEldestEntry(Map.Entry<LocalMeshKey,List<WeatherSurfaceCoatingMesh.Face>> eldest){return size()>1024;}};
    private static final ProgressiveMeshCache.ChunkQueue<LevelChunk,CachedChunk> BUILDS=
            new ProgressiveMeshCache.ChunkQueue<>(CachedChunk::source,chunk->chunk.meshes().complete());
    private static Object world;
    private static final Discovery DISCOVERY=new Discovery();
    private static int farBuildChunkCursor,farValidationChunkCursor;

    private record Part(BlockPos pos,WeatherSurfaceCoatingData.Kind kind,WeatherSurfaceCoatingMesh.Face face,boolean normalizedUv) {}
    private record NeighborGuard(BlockPos pos,BlockState state) {}
    private record Prepared(WeatherSurfaceCoatingData.Entry entry,List<NeighborGuard> neighbors,List<Part> parts) {}
    record GeometryKey(long position,BlockState host,WeatherSurfaceCoatingData.Kind kind,int faceLayers) {}
    private record BoxKey(long minX,long minY,long minZ,long maxX,long maxY,long maxZ) {}
    private record LocalMeshKey(List<BoxKey> boxes,int faceLayers) {}
    private record CachedChunk(LevelChunk source,long revision,List<GeometryKey> geometry,
                               ProgressiveMeshCache<GeometryKey,Prepared> meshes) {}
    private static final class FarBuild {
        final LevelChunk source;final List<GeometryKey> geometry;final ArrayList<WeatherSurfaceCoatingFarMesh.Quad<WeatherSurfaceCoatingData.Kind>> input=new ArrayList<>();
        final LinkedHashMap<Long,NeighborGuard> neighborMap=new LinkedHashMap<>();
        final Map<Long,ArrayList<Integer>> neighborEntries=new HashMap<>();
        int cursor,guardCursor;List<Part> complete;List<NeighborGuard> guards=List.of();
        FarBuild(LevelChunk source,List<GeometryKey> geometry){this.source=source;this.geometry=geometry;}
        int advance(ProgressiveMeshCache<GeometryKey,Prepared> meshes,int budget) {
            int used=0;
            while(used<budget&&cursor<meshes.size()) {
                int entryIndex=cursor;var prepared=meshes.value(cursor++);used++;if(prepared==null)continue;
                for(var guard:prepared.neighbors()) {long key=guard.pos().asLong();neighborMap.put(key,guard);
                    neighborEntries.computeIfAbsent(key,ignored->new ArrayList<>()).add(entryIndex);}
                for(var part:prepared.parts())input.add(new WeatherSurfaceCoatingFarMesh.Quad<>(part.kind(),part.face()));
            }
            if(cursor==meshes.size()&&complete==null) {
                var merged=WeatherSurfaceCoatingFarMesh.merge(input);var result=new ArrayList<Part>(merged.size());
                for(var quad:merged)result.add(new Part(origin(quad.face()),quad.material(),quad.face(),true));
                complete=List.copyOf(result);guards=List.copyOf(neighborMap.values());input.clear();neighborMap.clear();
            }
            return used;
        }
        List<Integer> invalidatedByNextNeighbor(net.minecraft.client.multiplayer.ClientLevel level) {
            if(guards.isEmpty())return List.of();var guard=guards.get(guardCursor);guardCursor=(guardCursor+1)%guards.size();
            return level.getBlockState(guard.pos())==guard.state()?List.of():neighborEntries.getOrDefault(guard.pos().asLong(),new ArrayList<>());
        }
    }

    private WeatherSurfaceCoatingRenderer() {}

    public static void forget(){world=null;CACHE.clear();FAR_CACHE.clear();LOCAL_MESHES.clear();DISCOVERY.clear();BUILDS.clear();farBuildChunkCursor=0;farValidationChunkCursor=0;}

    // Far quads and neighbor indices belong to one exact mesh, even across equal revisions.
    static <K,V> ProgressiveMeshCache<K,V> refreshMeshes(long key,Map<Long,?> farCache,
            ProgressiveMeshCache<K,V> previous,List<K> geometry) {
        var next=previous==null?new ProgressiveMeshCache<K,V>(geometry):previous.reconcile(geometry);
        if(next!=previous)farCache.remove(key);
        return next;
    }

    public static void submit(LevelRenderState state,SubmitNodeCollector out) {
        var minecraft=Minecraft.getInstance();var level=minecraft.level;if(level==null){forget();return;}
        if(world!=level){forget();world=level;}
        var camera=state.cameraRenderState.pos;
        int centerX=((int)Math.floor(camera.x()))>>4,centerZ=((int)Math.floor(camera.z()))>>4;
        int chunkRadius=Math.max(2,minecraft.options.getEffectiveRenderDistance());
        int discoveries=DISCOVERY.prepare(centerX,centerZ,chunkRadius);
        for(int scanned=0;scanned<discoveries;scanned++) {
            long key=DISCOVERY.key(scanned);
            int cx=(int)(key>>32),cz=(int)key;
            LevelChunk chunk=level.getChunkSource().getChunkNow(cx,cz);if(chunk==null)continue;
            var snapshot=WeatherSurfaceCoatingAccess.state(chunk);
            if(snapshot.isEmpty()){CACHE.remove(key);FAR_CACHE.remove(key);continue;}
            var cached=CACHE.get(key);
            boolean sameChunk=cached!=null&&cached.source()==chunk;
            if(!sameChunk||cached.revision()!=snapshot.revision()) {
                var geometry=geometry(snapshot);
                var meshes=refreshMeshes(key,FAR_CACHE,sameChunk?cached.meshes():null,geometry);
                CACHE.put(key,new CachedChunk(chunk,snapshot.revision(),geometry,meshes));
            }
        }
        CACHE.entrySet().removeIf(item->{
            int cx=(int)(item.getKey()>>32),cz=(int)(long)item.getKey();
            boolean remove=Math.max(Math.abs(cx-centerX),Math.abs(cz-centerZ))>chunkRadius
                    ||level.getChunkSource().getChunkNow(cx,cz)!=item.getValue().source();
            if(remove)FAR_CACHE.remove(item.getKey());return remove;
        });
        var nearest=new ArrayList<>(CACHE.values());nearest.sort(Comparator.comparingInt(cached->{
            var pos=cached.source().getPos();int dx=pos.x()-centerX,dz=pos.z()-centerZ;return dx*dx+dz*dz;
        }));
        var renderable=nearest.stream().filter(cached->chunkVisible(state,level,cached.source())).toList();
        BUILDS.advanceChunks(renderable,
                MAX_ENTRY_BUILDS_PER_FRAME,MAX_ENTRY_BUILDS_PER_CHUNK,(cached,allowance)->{
            var snapshot=WeatherSurfaceCoatingAccess.state(cached.source());
            return cached.meshes().advance(allowance,geometryKey->{
                var entry=snapshot.get(geometryKey.position());BlockPos pos=BlockPos.of(geometryKey.position());
                if(entry==null||!geometryKey.equals(geometryKey(entry))
                        ||!sameGeometry(entry,WeatherSurfaceCoatingAccess.get(level,pos)))return null;
                var parts=new ArrayList<Part>();
                var boxes=WeatherLoggedCoverGeometry.nativeOutlineShape(level,pos,entry.host()).toAabbs();
                List<WeatherSurfaceCoatingMesh.Face> faces=localMesh(boxes,entry.faceLayers());var guards=new ArrayList<NeighborGuard>();
                for(var direction:net.minecraft.core.Direction.values())if(WeatherSurfaceCoatingMesh.hasBoundary(faces,direction)) {
                    var neighborPos=pos.relative(direction);
                    if(level.getChunkSource().getChunkNow(neighborPos.getX()>>4,neighborPos.getZ()>>4)==null)return null;
                    var neighbor=level.getBlockState(neighborPos);guards.add(new NeighborGuard(neighborPos,neighbor));
                    var neighborBoxes=WeatherLoggedCoverGeometry.nativeOutlineShape(level,neighborPos,neighbor).toAabbs();
                    faces=WeatherSurfaceCoatingMesh.cullBoundary(faces,direction,neighborBoxes);
                }
                for(var face:faces)
                    parts.add(new Part(pos,entry.kind(),move(face,pos),false));
                return new Prepared(entry,List.copyOf(guards),List.copyOf(parts));
            });
        });
        int farBudget=MAX_FAR_ENTRY_BUILDS_PER_FRAME;
        for(int visited=0;visited<renderable.size()&&farBudget>0;visited++) {
            var cached=renderable.get((farBuildChunkCursor+visited)%renderable.size());
            if(!farChunk(cached.source(),camera.x(),camera.z())||!cached.meshes().complete())continue;
            long key=chunkKey(cached.source());var geometry=cached.geometry();
            var far=FAR_CACHE.get(key);
            if(far!=null&&far.source==cached.source()&&far.geometry.equals(geometry)&&far.complete!=null)continue;
            if(far==null||far.source!=cached.source()||!far.geometry.equals(geometry)) {
                far=new FarBuild(cached.source(),geometry);FAR_CACHE.put(key,far);
            }
            farBudget-=far.advance(cached.meshes(),farBudget);
        }
        if(!renderable.isEmpty())farBuildChunkCursor=(farBuildChunkCursor+1)%renderable.size();
        for(int checked=0;checked<Math.min(MAX_FAR_NEIGHBOR_CHECKS_PER_FRAME,renderable.size());checked++) {
            var cached=renderable.get((farValidationChunkCursor+checked)%renderable.size());long key=chunkKey(cached.source());
            var far=FAR_CACHE.get(key);if(far!=null&&far.complete!=null) {
                var invalid=far.invalidatedByNextNeighbor(level);if(!invalid.isEmpty()) {
                    FAR_CACHE.remove(key);for(int index:invalid)if(cached.meshes().value(index)!=null)cached.meshes().invalidate(index);
                }
            }
        }
        if(!renderable.isEmpty())farValidationChunkCursor=(farValidationChunkCursor+MAX_FAR_NEIGHBOR_CHECKS_PER_FRAME)%renderable.size();
        var visible=new ArrayList<Part>();
        for(var cached:renderable) {
            if(visible.size()>=MAX_FACES)continue;
            if(farChunk(cached.source(),camera.x(),camera.z())) {
                var far=FAR_CACHE.get(chunkKey(cached.source()));
                if(far!=null&&far.complete!=null
                        &&cached.revision()==WeatherSurfaceCoatingAccess.state(cached.source()).revision()) {
                    for(var part:far.complete) {
                        if(facesCamera(camera.x(),camera.y(),camera.z(),part.face())
                                &&state.cameraRenderState.cullFrustum.isVisible(bounds(part.face())))visible.add(part);
                        if(visible.size()>=MAX_FACES)break;
                    }
                    continue;
                }
            }
            for(int entryIndex=0;entryIndex<cached.meshes().size()&&visible.size()<MAX_FACES;entryIndex++) {
                var prepared=cached.meshes().value(entryIndex);if(prepared==null)continue;
                var entry=prepared.entry();BlockPos entryPos=BlockPos.of(entry.position());
                if(!sameGeometry(entry,WeatherSurfaceCoatingAccess.get(level,entryPos))||!neighborsMatch(level,prepared.neighbors())) {
                    cached.meshes().invalidate(entryIndex);FAR_CACHE.remove(chunkKey(cached.source()));continue;
                }
                for(var part:prepared.parts()) {
                    if(!facesCamera(camera.x(),camera.y(),camera.z(),part.face())
                            ||!state.cameraRenderState.cullFrustum.isVisible(bounds(part.face())))continue;
                    visible.add(part);if(visible.size()>=MAX_FACES)break;
                }
            }
        }
        if(visible.isEmpty())return;
        var pose=new PoseStack();pose.translate(-camera.x(),-camera.y(),-camera.z());
        out.submitCustomGeometry(pose,RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS),(at,buffer)->draw(level,visible,false,at,buffer));
        out.submitCustomGeometry(pose,RenderTypes.entityTranslucent(TextureAtlas.LOCATION_BLOCKS),(at,buffer)->draw(level,visible,true,at,buffer));
    }

    private static boolean chunkVisible(LevelRenderState state,net.minecraft.client.multiplayer.ClientLevel level,LevelChunk chunk) {
        var pos=chunk.getPos();return state.cameraRenderState.cullFrustum.isVisible(new AABB(pos.getMinBlockX(),level.getMinY(),pos.getMinBlockZ(),
                pos.getMaxBlockX()+1,level.getMaxY()+1,pos.getMaxBlockZ()+1));
    }
    private static boolean neighborsMatch(net.minecraft.client.multiplayer.ClientLevel level,List<NeighborGuard> guards) {
        for(var guard:guards)if(level.getBlockState(guard.pos())!=guard.state())return false;return true;
    }

    private static boolean farChunk(LevelChunk chunk,double cameraX,double cameraZ) {
        var pos=chunk.getPos();double dx=Math.max(Math.max(pos.getMinBlockX()-cameraX,0),cameraX-(pos.getMaxBlockX()+1));
        double dz=Math.max(Math.max(pos.getMinBlockZ()-cameraZ,0),cameraZ-(pos.getMaxBlockZ()+1));
        return dx*dx+dz*dz>EXACT_RADIUS_BLOCKS*EXACT_RADIUS_BLOCKS;
    }
    private static long chunkKey(LevelChunk chunk){var pos=chunk.getPos();return ((long)pos.x()<<32)^(pos.z()&0xffffffffL);}

    private static List<WeatherSurfaceCoatingMesh.Face> localMesh(List<AABB> boxes,int faceLayers) {
        var key=new LocalMeshKey(boxes.stream().map(box->new BoxKey(Double.doubleToLongBits(box.minX),Double.doubleToLongBits(box.minY),
                Double.doubleToLongBits(box.minZ),Double.doubleToLongBits(box.maxX),Double.doubleToLongBits(box.maxY),
                Double.doubleToLongBits(box.maxZ))).toList(),faceLayers);
        return LOCAL_MESHES.computeIfAbsent(key,ignored->WeatherSurfaceCoatingMesh.skin(boxes,faceLayers));
    }

    /** A moving square has one representative of every (x,z) residue pair modulo its width.
     * Keep each pair's turn fixed so a chunk in the overlap cannot move past the cursor. */
    static final class Discovery {
        private final long[] batch=new long[MAX_CHUNK_DISCOVERIES_PER_FRAME];
        private long[] order=new long[0];
        private int centerX,centerZ,radius=-1,anchorX,anchorZ,cursor;

        void clear(){radius=-1;}
        long key(int index){return batch[index];}

        int prepare(int x,int z,int r) {
            int width=2*r+1;
            int jump=Math.max(Math.abs(x-centerX),Math.abs(z-centerZ));
            boolean reset=radius!=r||jump>2*r;
            if(reset) {
                // Only a resize, new world or disjoint view has no previous sweep to keep.
                if(order.length!=width*width)order=rings(r);
                anchorX=x;anchorZ=z;cursor=0;
            }
            centerX=x;centerZ=z;radius=r;
            int count=0,limit=Math.min(batch.length,order.length);
            // A jump beyond the old centre can still leave an overlapping strip. Keep the
            // same seven complete landing rings as a cold scan, then advance the shared sweep.
            int near=reset||jump==0?-1:jump>r?Math.min(7,r):0;
            if(near>=0) {
                int side=2*near+1;
                for(int i=0;i<side*side;i++)batch[count++]=pack(x+(int)(order[i]>>32),z+(int)order[i]);
            }
            while(count<limit) {
                long offset=order[cursor];
                cursor=(cursor+1)%order.length;
                int cx=x-r+Math.floorMod(anchorX+(int)(offset>>32)-(x-r),width);
                int cz=z-r+Math.floorMod(anchorZ+(int)offset-(z-r),width);
                if(near<0||Math.abs(cx-x)>near||Math.abs(cz-z)>near)batch[count++]=pack(cx,cz);
            }
            return count;
        }

        private static long pack(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}

        private static long[] rings(int r) {
            long[] result=new long[(2*r+1)*(2*r+1)];
            int i=0;
            for(int ring=0;ring<=r;ring++)for(int dz=-ring;dz<=ring;dz++)for(int dx=-ring;dx<=ring;dx++)
                if(Math.max(Math.abs(dx),Math.abs(dz))==ring)result[i++]=pack(dx,dz);
            return result;
        }
    }

    private static void draw(net.minecraft.client.multiplayer.ClientLevel level,List<Part> parts,boolean translucent,
                             PoseStack.Pose pose,VertexConsumer buffer) {
        var atlas=Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
        for(var part:parts) {
            boolean transparent=part.kind()==WeatherSurfaceCoatingData.Kind.GLAZE;
            if(transparent!=translucent)continue;
            TextureAtlasSprite sprite=atlas.getSprite(texture(part.kind()));
            int light=LightCoordsUtil.pack(level.getBrightness(LightLayer.BLOCK,part.pos()),level.getBrightness(LightLayer.SKY,part.pos()));
            face(buffer,pose,part.pos(),part.face(),sprite,light,part.normalizedUv());
        }
    }

    static Identifier texture(WeatherSurfaceCoatingData.Kind kind){return switch(kind){case FROST->FROST;case GLAZE->GLAZE;};}
    static List<GeometryKey> geometry(WeatherSurfaceCoatingData.State state){return state.entries().stream().map(WeatherSurfaceCoatingRenderer::geometryKey).toList();}
    static boolean sameGeometry(WeatherSurfaceCoatingData.Entry cached,WeatherSurfaceCoatingData.Entry live) {
        return live!=null&&cached.position()==live.position()&&cached.host()==live.host()
                &&cached.kind()==live.kind()&&cached.faceLayers()==live.faceLayers();
    }
    private static GeometryKey geometryKey(WeatherSurfaceCoatingData.Entry entry){return new GeometryKey(entry.position(),entry.host(),entry.kind(),entry.faceLayers());}

    private static void face(VertexConsumer out,PoseStack.Pose pose,BlockPos pos,WeatherSurfaceCoatingMesh.Face f,
                             TextureAtlasSprite sprite,int light,boolean normalizedUv) {
        double x0=f.x0(),y0=f.y0(),z0=f.z0(),x1=f.x1(),y1=f.y1(),z1=f.z1();
        double ux0=normalizedUv?0:x0-pos.getX(),uy0=normalizedUv?0:y0-pos.getY(),uz0=normalizedUv?0:z0-pos.getZ();
        double ux1=normalizedUv?1:x1-pos.getX(),uy1=normalizedUv?1:y1-pos.getY(),uz1=normalizedUv?1:z1-pos.getZ();
        switch(f.direction()) {
            case DOWN -> quad(out,pose,x0,y0,z1,x0,y0,z0,x1,y0,z0,x1,y0,z1,sprite,light,0,-1,0,ux0,uz0,ux1,uz1);
            case UP -> quad(out,pose,x0,y0,z0,x0,y0,z1,x1,y0,z1,x1,y0,z0,sprite,light,0,1,0,ux0,uz0,ux1,uz1);
            case NORTH -> quad(out,pose,x0,y0,z0,x0,y1,z0,x1,y1,z0,x1,y0,z0,sprite,light,0,0,-1,ux0,uy0,ux1,uy1);
            case SOUTH -> quad(out,pose,x1,y0,z0,x1,y1,z0,x0,y1,z0,x0,y0,z0,sprite,light,0,0,1,ux0,uy0,ux1,uy1);
            case WEST -> quad(out,pose,x0,y0,z1,x0,y1,z1,x0,y1,z0,x0,y0,z0,sprite,light,-1,0,0,uz0,uy0,uz1,uy1);
            case EAST -> quad(out,pose,x0,y0,z0,x0,y1,z0,x0,y1,z1,x0,y0,z1,sprite,light,1,0,0,uz0,uy0,uz1,uy1);
        }
    }

    private static void quad(VertexConsumer out,PoseStack.Pose pose,double ax,double ay,double az,double bx,double by,double bz,
                             double cx,double cy,double cz,double dx,double dy,double dz,TextureAtlasSprite s,int light,
                             float nx,float ny,float nz,double u0,double v0,double u1,double v1) {
        vertex(out,pose,ax,ay,az,s.getU((float)u0),s.getV((float)v0),light,nx,ny,nz);
        vertex(out,pose,bx,by,bz,s.getU((float)u0),s.getV((float)v1),light,nx,ny,nz);
        vertex(out,pose,cx,cy,cz,s.getU((float)u1),s.getV((float)v1),light,nx,ny,nz);
        vertex(out,pose,dx,dy,dz,s.getU((float)u1),s.getV((float)v0),light,nx,ny,nz);
    }
    private static void vertex(VertexConsumer out,PoseStack.Pose pose,double x,double y,double z,float u,float v,int light,
                               float nx,float ny,float nz) {
        out.addVertex(pose,(float)x,(float)y,(float)z).setColor(0xffffffff).setUv(u,v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose,nx,ny,nz);
    }
    private static WeatherSurfaceCoatingMesh.Face move(WeatherSurfaceCoatingMesh.Face f,BlockPos p){return new WeatherSurfaceCoatingMesh.Face(
            f.direction(),f.layers(),f.x0()+p.getX(),f.y0()+p.getY(),f.z0()+p.getZ(),f.x1()+p.getX(),f.y1()+p.getY(),f.z1()+p.getZ());}
    private static AABB bounds(WeatherSurfaceCoatingMesh.Face f){return new AABB(f.x0(),f.y0(),f.z0(),f.x1(),f.y1(),f.z1()).inflate(1e-4);}
    static boolean facesCamera(double cameraX,double cameraY,double cameraZ,WeatherSurfaceCoatingMesh.Face face) {
        double x=(face.x0()+face.x1())*.5,y=(face.y0()+face.y1())*.5,z=(face.z0()+face.z1())*.5;
        var direction=face.direction();
        return direction.getStepX()*(cameraX-x)+direction.getStepY()*(cameraY-y)+direction.getStepZ()*(cameraZ-z)>0;
    }
    private static BlockPos origin(WeatherSurfaceCoatingMesh.Face face){return BlockPos.containing(face.x0(),face.y0(),face.z0());}
}
