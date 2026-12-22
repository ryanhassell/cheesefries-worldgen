package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.fabric.WeatherLoggedCoverAccess;
import org.realisticworldgen.fabric.WeatherLoggedCoverData;
import org.realisticworldgen.fabric.WeatherLoggedCoverGeometry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Draws weather cover kept beside an unchanged native block state. */
public final class WeatherLoggedCoverRenderer {
    private static final int CHUNK_RADIUS=6,MAX_FACES=32_768,MAX_ENTRY_BUILDS_PER_FRAME=64,MAX_ENTRY_BUILDS_PER_CHUNK=16;
    private static final Identifier SNOW=Identifier.withDefaultNamespace("block/snow");
    private static final Identifier POWDER=Identifier.withDefaultNamespace("block/powder_snow");
    private static final Identifier WATER=Identifier.withDefaultNamespace("block/water_still");
    private static final Identifier ICE=Identifier.withDefaultNamespace("block/ice");
    private static final Map<Long,CachedChunk> CACHE=new HashMap<>();
    private static final ProgressiveMeshCache.ChunkQueue<LevelChunk,CachedChunk> BUILDS=
            new ProgressiveMeshCache.ChunkQueue<>(CachedChunk::source,chunk->chunk.meshes().complete());
    private static Object world;

    private record Part(BlockPos pos,WeatherLoggedCoverData.Entry entry,WeatherLoggedCoverMesh.Face face) {}
    private record Prepared(WeatherLoggedCoverData.Entry entry,
                            net.minecraft.world.level.block.state.BlockState below,List<Part> parts) {}
    record GeometryKey(long position,net.minecraft.world.level.block.state.BlockState host,
                       WeatherLoggedCoverData.Kind kind,int layers) {}
    private record CachedChunk(LevelChunk source,long revision,ProgressiveMeshCache<GeometryKey,Prepared> meshes) {}
    private record FaceKey(WeatherLoggedCoverData.Kind kind,double x0,double y0,double z0,double x1,double y1,double z1) {}

    private WeatherLoggedCoverRenderer() {}

    public static void forget(){world=null;CACHE.clear();BUILDS.clear();}

    public static void submit(LevelRenderState state,SubmitNodeCollector out) {
        var level=Minecraft.getInstance().level;if(level==null){forget();return;}
        if(world!=level){forget();world=level;}
        var camera=state.cameraRenderState.pos;
        int centerX=((int)Math.floor(camera.x()))>>4,centerZ=((int)Math.floor(camera.z()))>>4;
        var nearest=new ArrayList<CachedChunk>();var retained=new HashSet<Long>();
        for(int ring=0;ring<=CHUNK_RADIUS;ring++)for(int dz=-ring;dz<=ring;dz++)for(int dx=-ring;dx<=ring;dx++) {
            if(Math.max(Math.abs(dx),Math.abs(dz))!=ring)continue;
            int cx=centerX+dx,cz=centerZ+dz;LevelChunk chunk=level.getChunkSource().getChunkNow(cx,cz);if(chunk==null)continue;
            var snapshot=WeatherLoggedCoverAccess.state(chunk);
            if(snapshot.isEmpty())continue; // also evict a previously covered chunk via retained below
            long key=((long)cx<<32)^(cz&0xffffffffL);retained.add(key);
            var cached=CACHE.get(key);
            if(cached==null||cached.source()!=chunk) {
                cached=new CachedChunk(chunk,snapshot.revision(),new ProgressiveMeshCache<>(geometry(snapshot)));CACHE.put(key,cached);
            } else if(cached.revision()!=snapshot.revision()) {
                // A changing snow layer must not hide every other covered block
                // while the per-frame budget rebuilds the chunk.
                cached=new CachedChunk(chunk,snapshot.revision(),cached.meshes().reconcile(geometry(snapshot)));
                CACHE.put(key,cached);
            }
            nearest.add(cached);
        }
        // The face cap limits drawing only. Never lose warmed chunks beyond that prefix.
        CACHE.keySet().removeIf(key->!retained.contains(key));
        BUILDS.advanceChunks(nearest,
                MAX_ENTRY_BUILDS_PER_FRAME,MAX_ENTRY_BUILDS_PER_CHUNK,(cached,allowance)->{
            var chunk=cached.source();var snapshot=WeatherLoggedCoverAccess.state(chunk);
            return cached.meshes().advance(allowance,geometryKey->{
                var entry=snapshot.get(geometryKey.position());BlockPos pos=BlockPos.of(geometryKey.position());
                var view=coverView(level,chunk,pos);
                if(entry==null||!geometryKey.equals(geometryKey(entry))
                        ||!sameGeometry(entry,WeatherLoggedCoverAccess.get(view,pos)))return null;
                var parts=new ArrayList<Part>();
                for(var face:WeatherLoggedCoverMesh.skin(WeatherLoggedCoverGeometry.boxes(level,pos,entry)))
                    parts.add(new Part(pos,entry,move(face,pos)));
                return new Prepared(entry,view.getBlockState(pos.below()),List.copyOf(parts));
            });
        });
        var visible=new ArrayList<Part>();
        outer: for(var cached:nearest) {
            var chunk=cached.source();
            for(int entryIndex=0;entryIndex<cached.meshes().size();entryIndex++) {
                var prepared=cached.meshes().value(entryIndex);if(prepared==null)continue;
                var entry=prepared.entry();BlockPos entryPos=BlockPos.of(entry.position());
                var view=coverView(level,chunk,entryPos);
                if(view.getBlockState(entryPos.below())!=prepared.below()
                        ||!sameGeometry(entry,WeatherLoggedCoverAccess.get(view,entryPos))){
                    cached.meshes().invalidate(entryIndex);continue;
                }
                for(var part:prepared.parts()) {
                    if(!state.cameraRenderState.cullFrustum.isVisible(bounds(part.face())))continue;
                    visible.add(part);if(visible.size()>=MAX_FACES)break outer;
                }
            }
        }
        var mesh=cullSharedFaces(visible);
        if(mesh.isEmpty())return;
        var pose=new PoseStack();pose.translate(-camera.x(),-camera.y(),-camera.z());
        out.submitCustomGeometry(pose,RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS),(at,buffer)->draw(level,mesh,false,at,buffer));
        out.submitCustomGeometry(pose,RenderTypes.entityTranslucent(TextureAtlas.LOCATION_BLOCKS),(at,buffer)->draw(level,mesh,true,at,buffer));
    }

    // Reuse this submission's loaded chunk for the host and support checks only.
    // Keep the level's out-of-height semantics and never wrap a foreign entry into a local slot.
    private static BlockGetter coverView(BlockGetter level,LevelChunk chunk,BlockPos pos) {
        return (pos.getX()>>4)==chunk.getPos().x()&&(pos.getZ()>>4)==chunk.getPos().z()
                &&pos.getY()>chunk.getMinY()&&pos.getY()<=chunk.getMaxY()?chunk:level;
    }

    private static void draw(net.minecraft.client.multiplayer.ClientLevel level,List<Part> parts,boolean translucent,
                             PoseStack.Pose pose,VertexConsumer buffer) {
        var atlas=Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(atlasId());
        for(var part:parts) {
            var kind=part.entry().kind();
            boolean transparent=kind==WeatherLoggedCoverData.Kind.PUDDLE||kind==WeatherLoggedCoverData.Kind.ICE;
            if(transparent!=translucent)continue;
            TextureAtlasSprite sprite=atlas.getSprite(texture(kind));
            int colour=kind==WeatherLoggedCoverData.Kind.PUDDLE?0xff000000|BiomeColors.getAverageWaterColor(level,part.pos()):0xffffffff;
            int light=LightCoordsUtil.pack(level.getBrightness(LightLayer.BLOCK,part.pos().above()),level.getBrightness(LightLayer.SKY,part.pos().above()));
            face(buffer,pose,part.pos(),part.face(),sprite,colour,light);
        }
    }

    /** AtlasManager uses atlas registry ids (minecraft:blocks), not bound texture locations (.../blocks.png). */
    static Identifier atlasId(){return AtlasIds.BLOCKS;}

    static Identifier texture(WeatherLoggedCoverData.Kind kind){return switch(kind){
        case SNOW->SNOW;case POWDER->POWDER;case PUDDLE->WATER;case ICE->ICE;
    };}

    static List<GeometryKey> geometry(WeatherLoggedCoverData.State state) {
        return state.entries().stream().map(WeatherLoggedCoverRenderer::geometryKey).toList();
    }

    static boolean sameGeometry(WeatherLoggedCoverData.Entry cached,WeatherLoggedCoverData.Entry live) {
        return live!=null&&cached.position()==live.position()&&cached.host()==live.host()
                &&cached.kind()==live.kind()&&cached.layers()==live.layers();
    }

    private static GeometryKey geometryKey(WeatherLoggedCoverData.Entry entry) {
        return new GeometryKey(entry.position(),entry.host(),entry.kind(),entry.layers());
    }

    /** Removes the equal opposing side faces produced where neighboring covers of one material meet. */
    private static ArrayList<Part> cullSharedFaces(List<Part> input) {
        var faces=new LinkedHashMap<FaceKey,Part>();
        for(var part:input) {
            var f=part.face();var key=new FaceKey(part.entry().kind(),f.x0(),f.y0(),f.z0(),f.x1(),f.y1(),f.z1());
            var previous=faces.get(key);
            if(previous!=null&&previous.face().direction().getOpposite()==f.direction())faces.remove(key);
            else faces.putIfAbsent(key,part);
        }
        return new ArrayList<>(faces.values());
    }

    private static void face(VertexConsumer out,PoseStack.Pose pose,BlockPos pos,WeatherLoggedCoverMesh.Face f,TextureAtlasSprite s,
                             int colour,int light) {
        f=WeatherLoggedCoverMesh.lift(f);
        double x0=f.x0(),y0=f.y0(),z0=f.z0(),x1=f.x1(),y1=f.y1(),z1=f.z1();
        switch(f.direction()) {
            case UP -> quad(out,pose,x0,y0,z0,x0,y0,z1,x1,y0,z1,x1,y0,z0,s,colour,light,0,1,0,x0-pos.getX(),z0-pos.getZ(),x1-pos.getX(),z1-pos.getZ());
            case NORTH -> quad(out,pose,x0,y0,z0,x0,y1,z0,x1,y1,z0,x1,y0,z0,s,colour,light,0,0,-1,x0-pos.getX(),y0-pos.getY(),x1-pos.getX(),y1-pos.getY());
            case SOUTH -> quad(out,pose,x1,y0,z0,x1,y1,z0,x0,y1,z0,x0,y0,z0,s,colour,light,0,0,1,x0-pos.getX(),y0-pos.getY(),x1-pos.getX(),y1-pos.getY());
            case WEST -> quad(out,pose,x0,y0,z1,x0,y1,z1,x0,y1,z0,x0,y0,z0,s,colour,light,-1,0,0,z0-pos.getZ(),y0-pos.getY(),z1-pos.getZ(),y1-pos.getY());
            case EAST -> quad(out,pose,x0,y0,z0,x0,y1,z0,x0,y1,z1,x0,y0,z1,s,colour,light,1,0,0,z0-pos.getZ(),y0-pos.getY(),z1-pos.getZ(),y1-pos.getY());
            default -> {}
        }
    }

    private static void quad(VertexConsumer out,PoseStack.Pose pose,double ax,double ay,double az,double bx,double by,double bz,
                             double cx,double cy,double cz,double dx,double dy,double dz,TextureAtlasSprite s,int colour,int light,
                             float nx,float ny,float nz,double u0,double v0,double u1,double v1) {
        vertex(out,pose,ax,ay,az,s.getU((float)u0),s.getV((float)v0),colour,light,nx,ny,nz);
        vertex(out,pose,bx,by,bz,s.getU((float)u0),s.getV((float)v1),colour,light,nx,ny,nz);
        vertex(out,pose,cx,cy,cz,s.getU((float)u1),s.getV((float)v1),colour,light,nx,ny,nz);
        vertex(out,pose,dx,dy,dz,s.getU((float)u1),s.getV((float)v0),colour,light,nx,ny,nz);
    }
    private static WeatherLoggedCoverMesh.Face move(WeatherLoggedCoverMesh.Face f,BlockPos p){return new WeatherLoggedCoverMesh.Face(
            f.direction(),f.x0()+p.getX(),f.y0()+p.getY(),f.z0()+p.getZ(),f.x1()+p.getX(),f.y1()+p.getY(),f.z1()+p.getZ());}
    private static AABB bounds(WeatherLoggedCoverMesh.Face f){return new AABB(f.x0(),f.y0(),f.z0(),f.x1(),f.y1(),f.z1()).inflate(1e-4);}

    private static void vertex(VertexConsumer out,PoseStack.Pose pose,double x,double y,double z,float u,float v,int colour,int light,
                               float nx,float ny,float nz) {
        out.addVertex(pose,(float)x,(float)y,(float)z).setColor(colour).setUv(u,v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose,nx,ny,nz);
    }
}
