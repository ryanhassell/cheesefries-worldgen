package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.BearDens;
import org.realisticworldgen.planet.BearDens.Code;
import org.realisticworldgen.planet.BearDens.Part;
import org.realisticworldgen.planet.BearDens.Zone;
import org.realisticworldgen.planet.CaveRegistry;
import org.realisticworldgen.planet.Noise;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.realisticworldgen.fabric.BearDenBlocks.Deco;

/**
 * BD-12 (BEAR-DENS 4.2, 3.3). THE DRESSING OF ONE DEN IN ONE CHUNK. Run by {@link BearDenBlocks#dress} on the store {@link BearDenBlocks#carve} just used.
 *
 * <p>Seam rules, the same as the carve's: it reads and writes only cells of its own chunk; every choice is a pure hash of the position (never of what
 * another chunk holds); a thing that must be whole and single (the stash, the old find, the gnawed log, the spoil heap) is an ANCHOR chosen from the
 * den's pure code alone, and only the chunk holding the cell writes it. Writes are collected and applied last, so the order of the cells never changes a
 * verdict; the first write to a cell wins.</p>
 *
 * <p>The family's cells are sacred (5.4a): the bed head and the nook cells, and the two cells above each, are never written (a test lists them). Fur
 * lies on the other bedding cells. No light is placed, no insect, no carcass, no skull: bones are the loose {@code scattered_bones}, half-sunk
 * {@code bone_block}s in the midden floor, {@code fish_bones} and {@code antler_shed}. Surface-relative cells (the claw-marked trunks) are found from the
 * BLOCKS around the model ground, never from a {@code _WG} heightmap (they stay frozen while features run).</p>
 */
final class BearDenDressing {
    private static final long SALT=0x4244_4452_4553_5345L;
    private static final Direction[] H={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};

    private final BearDenBlocks.Store store;
    private final BearDens.Den den;
    private final int minX,minZ;
    private final long seed;
    private final LinkedHashMap<Long,W> writes=new LinkedHashMap<>();
    private final List<B> brush=new ArrayList<>();
    private long refused;

    private record W(int x,int y,int z,BlockState state,Deco deco) {}
    private record B(int x,int y,int z,long seed,ResourceKey<LootTable> table) {}

    BearDenDressing(BearDenBlocks.Store store,BearDens.Den den,int chunkX,int chunkZ) {
        this.store=store;this.den=den;minX=chunkX*16;minZ=chunkZ*16;seed=BearDens.stockSeed(den)^SALT;
    }

    // ------------------------------------------------------------------------------------------------ helpers
    private static double uu(long seed,long salt,int x,int y,int z) {
        return Noise.unit(seed^salt*0x9E3779B97F4A7C15L^(long)x*0xC2B2AE3D27D4EB4FL^(long)y*0x165667B19E3779F9L^(long)z*0xD1B54A32D192ED03L);
    }
    private double u(long salt,int x,int y,int z) {return uu(seed,salt,x,y,z);}
    private boolean in(int x,int z) {return x>=minX&&x<=minX+15&&z>=minZ&&z<=minZ+15;}
    private static boolean open(Code c) {return c==Code.AIR||c==Code.VENT;}
    private static boolean solid(BlockState s) {return s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
    private static boolean family(Code c) {return c==Code.BED_HEAD||c==Code.NOOK;}
    private static long key(int x,int y,int z) {return ((long)(x&0x3FFFFF)<<42)^((long)(z&0x3FFFFF)<<20)^(y&0xFFFFF);}

    /** The bed head, the nook cells and the two cells above each: the family stands there (5.4a), so nothing is ever laid on them. */
    boolean reserved(int x,int y,int z) {return reservedOf(den,x,y,z);}
    private static boolean reservedOf(BearDens.Den den,int x,int y,int z) {
        return family(den.code(x,y,z))||family(den.code(x,y-1,z))||family(den.code(x,y-2,z));
    }
    /** A carved floor cell: open air over a solid, non-water code. Pure from the den. */
    private boolean floorCell(int x,int y,int z) {
        if(den.code(x,y,z)!=Code.AIR) return false;
        var b=den.code(x,y-1,z);
        return !open(b)&&b!=Code.WATER;
    }
    /** A cell a 2 x 2 bear could stand on: three open cells over a solid, non-water floor. Pure from the den. */
    private boolean standable(int x,int y,int z) {
        var b=den.code(x,y-1,z);
        return open(den.code(x,y,z))&&open(den.code(x,y+1,z))&&open(den.code(x,y+2,z))&&!open(b)&&b!=Code.WATER;
    }
    /** The walk guard of every COLLIDING piece on the floor (a stalagmite, a deep snow drift): only where a 5 x 5 patch round it is open floor, so a 2 x 2 bear
     *  always has two free cells beside it and the passages (which are never that wide) are never touched. */
    private boolean roomy(int x,int y,int z) {
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            boolean ok=false;
            for(int dy=-1;dy<=1&&!ok;dy++) ok=standable(x+dx,y+dy,z+dz);
            if(!ok) return false;
        }
        return true;
    }
    /** The walk guard of every COLLIDING piece hung from the roof (a stalactite): at least four open cells under it, so the three the bear needs stay clear. */
    private boolean tallUnder(int x,int y,int z) {
        for(int k=1;k<=4;k++) if(!open(den.code(x,y-k,z))) return false;
        return true;
    }
    private boolean nearTrail(int x,int y,int z,int r) {
        for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) for(int dy=-2;dy<=-1;dy++) if(den.code(x+dx,y+dy,z+dz)==Code.TRAIL) return true;
        return false;
    }
    private boolean wallBeside(int x,int y,int z,Direction d) {
        var c=den.code(x+d.getStepX(),y,z+d.getStepZ());
        return !open(c)&&c!=Code.WATER;
    }

    private boolean put(int x,int y,int z,BlockState state,Deco deco) {
        if(!in(x,z)||reserved(x,y,z)) return false;
        long k=key(x,y,z);
        if(writes.containsKey(k)) return false;
        var old=store.get(x,y,z);
        if(old.hasBlockEntity()||!old.getFluidState().isEmpty()||store.owned(x,y,z)) {refused++;return false;}
        writes.put(k,new W(x,y,z,state,deco));
        return true;
    }
    /** Lays a decal in an air cell: the cell must be air now. */
    private boolean decal(int x,int y,int z,BlockState state,Deco deco) {
        if(!in(x,z)||!store.get(x,y,z).isAir()) return false;
        return put(x,y,z,state,deco);
    }
    /** Replaces the floor block under an air cell with another full block, only over untouched host rock (never the bed, the trail or the rubble). */
    private boolean floorReplace(int x,int y,int z,BlockState state,Deco deco) {
        if(!in(x,z)||den.code(x,y-1,z)!=Code.KEEP) return false;
        var old=store.get(x,y-1,z);
        if(!solid(old)||old.equals(state)) return false;
        return put(x,y-1,z,state,deco);
    }
    private BlockState scatter(net.minecraft.world.level.block.Block block,int x,int y,int z,long salt) {
        var s=block.defaultBlockState();
        s=s.setValue(DenScatterBlock.FACING,H[(int)(u(salt+1,x,y,z)*4)]);
        var prop=((DenScatterBlock)block).amountProperty();
        return s.setValue(prop,1+(int)(u(salt+2,x,y,z)*((DenScatterBlock)block).max()));
    }
    private BlockState litter(int x,int y,int z) {
        var s=Blocks.LEAF_LITTER.defaultBlockState();
        if(s.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) s=s.setValue(BlockStateProperties.HORIZONTAL_FACING,H[(int)(u(71,x,y,z)*4)]);
        return s;
    }

    // ------------------------------------------------------------------------------------------------ the run
    BearDenBlocks.Dressed run() {
        stash();
        oldFind();
        boneBlocks();
        gnawedLog();
        spoilHeap();
        clawTrees();
        planned();
        cells();
        var counts=new EnumMap<Deco,Integer>(Deco.class);
        for(var w:writes.values()) {
            store.set(w.x,w.y,w.z,w.state);
            counts.merge(w.deco,1,Integer::sum);
        }
        for(var b:brush) store.brushable(b.x,b.y,b.z,b.seed,b.table);
        return new BearDenBlocks.Dressed(Collections.unmodifiableMap(counts),refused);
    }

    // ------------------------------------------------------------------------------------------------ anchors
    /** The stash: one suspicious gravel (sand in a sandy host) in the midden floor, under leaf litter. Only the chunk holding its column writes it. */
    private void stash() {
        int sx=den.stashX,sz=den.stashZ;
        if(!in(sx,sz)) return;
        int fy=Integer.MIN_VALUE;
        for(int y=den.stashY+1;y>=den.stashY-1;y--) {
            var a=den.code(sx,y,sz);
            if(!open(a)&&a!=Code.WATER&&den.code(sx,y+1,sz)==Code.AIR) {fy=y;break;}
        }
        if(fy==Integer.MIN_VALUE) return;
        var old=store.get(sx,fy,sz);
        if(!solid(old)||old.hasBlockEntity()) return;
        boolean sandy=old.is(Blocks.SAND)||old.is(Blocks.RED_SAND)||old.is(Blocks.SANDSTONE)||old.is(Blocks.RED_SANDSTONE)||old.is(Blocks.SMOOTH_SANDSTONE);
        if(put(sx,fy,sz,(sandy?Blocks.SUSPICIOUS_SAND:Blocks.SUSPICIOUS_GRAVEL).defaultBlockState(),Deco.STASH)) {
            brush.add(new B(sx,fy,sz,Noise.mix(seed^0x57A5),BearDenBlocks.STASH));
            decal(sx,fy+1,sz,litter(sx,fy+1,sz),Deco.LITTER);
        }
    }

    /** The old find: 1 den in 6 (a GREAT den 1 in 2) has a second brushable at the pool rim, or on the collapse when it has no pool. */
    private void oldFind() {
        double chance=den.size==BearDens.Size.GREAT?.5:1.0/6;
        if(u(50,den.id,0,0)>=chance) return;
        int[] best=null;double bestH=2;
        if(!den.pools.isEmpty()) {
            var pool=den.pools.get(0);
            int reach=(int)Math.ceil(pool.radius*1.2+1.4)+1;
            if(pool.x+reach<minX||pool.x-reach>minX+15||pool.z+reach<minZ||pool.z-reach>minZ+15) return;
            int y=pool.surface;
            for(int z=pool.z-reach;z<=pool.z+reach;z++) for(int x=pool.x-reach;x<=pool.x+reach;x++) {
                if(den.code(x,y,z)!=Code.RIM||den.code(x,y+1,z)!=Code.AIR) continue;
                double h=u(52,x,y,z);
                if(h<bestH) {bestH=h;best=new int[]{x,y,z};}
            }
        } else {
            int vx=den.ventX,vz=den.ventZ;
            if(vx+6<minX||vx-6>minX+15||vz+6<minZ||vz-6>minZ+15) return;
            for(int z=vz-5;z<=vz+5;z++) for(int x=vx-5;x<=vx+5;x++) for(int y=den.minY;y<=den.maxY;y++) {
                if(den.code(x,y,z)!=Code.RUBBLE||den.code(x,y+1,z)!=Code.AIR||open(den.code(x,y-1,z))) continue;
                double h=u(53,x,y,z);
                if(h<bestH) {bestH=h;best=new int[]{x,y,z};}
            }
        }
        if(best==null||!in(best[0],best[2])) return;
        var old=store.get(best[0],best[1],best[2]);
        if(!solid(old)||old.hasBlockEntity()) return;
        boolean sandy=old.is(Blocks.SAND)||old.is(Blocks.RED_SAND)||old.is(Blocks.SANDSTONE)||old.is(Blocks.RED_SANDSTONE);
        if(put(best[0],best[1],best[2],(sandy?Blocks.SUSPICIOUS_SAND:Blocks.SUSPICIOUS_GRAVEL).defaultBlockState(),Deco.OLD_FIND))
            brush.add(new B(best[0],best[1],best[2],Noise.mix(seed^0x01DF),BearDenBlocks.OLD_FIND));
    }

    /** One to three {@code bone_block}s sunk flush in the midden floor, within five blocks of the stash: the cells with the lowest hashes, the same for every chunk. */
    private void boneBlocks() {
        int sx=den.stashX,sz=den.stashZ;
        if(sx+6<minX||sx-6>minX+15||sz+6<minZ||sz-6>minZ+15) return;
        var cand=new ArrayList<int[]>();
        for(int z=sz-5;z<=sz+5;z++) for(int x=sx-5;x<=sx+5;x++) for(int y=den.stashY-1;y<=den.stashY+2;y++) {
            if(den.part(x,y,z)!=Part.MIDDEN||!floorCell(x,y,z)||den.code(x,y-1,z)!=Code.KEEP||x==sx&&z==sz||reserved(x,y,z)) continue;
            cand.add(new int[]{x,y,z});
        }
        cand.sort((a,b)->Double.compare(u(20,a[0],a[1],a[2]),u(20,b[0],b[1],b[2])));
        int n=Math.min(cand.size(),1+(int)(u(21,den.id,0,0)*3));
        for(int i=0;i<n;i++) {
            var c=cand.get(i);
            floorReplace(c[0],c[1],c[2],Blocks.BONE_BLOCK.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,Direction.Axis.values()[(int)(u(22,c[0],c[1],c[2])*3)]),Deco.BONE_BLOCK);
        }
    }

    private static BlockState stripped(BlockState log,double pick,net.minecraft.core.Direction.Axis axis) {
        var b=log.is(Blocks.OAK_LOG)?Blocks.STRIPPED_OAK_LOG:log.is(Blocks.BIRCH_LOG)?Blocks.STRIPPED_BIRCH_LOG:log.is(Blocks.SPRUCE_LOG)?Blocks.STRIPPED_SPRUCE_LOG
                :log.is(Blocks.JUNGLE_LOG)?Blocks.STRIPPED_JUNGLE_LOG:log.is(Blocks.ACACIA_LOG)?Blocks.STRIPPED_ACACIA_LOG:log.is(Blocks.DARK_OAK_LOG)?Blocks.STRIPPED_DARK_OAK_LOG
                :log.is(Blocks.CHERRY_LOG)?Blocks.STRIPPED_CHERRY_LOG:log.is(Blocks.MANGROVE_LOG)?Blocks.STRIPPED_MANGROVE_LOG:log.is(Blocks.PALE_OAK_LOG)?Blocks.STRIPPED_PALE_OAK_LOG
                :pick<.55?Blocks.STRIPPED_SPRUCE_LOG:pick<.8?Blocks.STRIPPED_OAK_LOG:Blocks.STRIPPED_BIRCH_LOG;
        return b.defaultBlockState().setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,axis);
    }

    /** The gnawed log: a stripped log of the local tree lying along a vestibule wall, off the bear's trail, with claw marks on the open side. */
    private void gnawedLog() {
        int mx=den.mouthX,mz=den.mouthZ;
        if(mx+7<minX||mx-7>minX+15||mz+7<minZ||mz-7>minZ+15) return;
        int[] best=null;double bestH=2;Direction wall=null;
        for(int z=mz-6;z<=mz+6;z++) for(int x=mx-6;x<=mx+6;x++) for(int y=den.mouthY-3;y<=den.mouthY+3;y++) {
            if(den.part(x,y,z)!=Part.VESTIBULE||!floorCell(x,y,z)||nearTrail(x,y,z,1)||reserved(x,y,z)) continue;
            Direction w=null;
            for(var d:H) if(wallBeside(x,y,z,d)&&wallBeside(x,y+1,z,d)) {w=d;break;}
            if(w==null) continue;
            double h=u(60,x,y,z);
            if(h<bestH) {bestH=h;best=new int[]{x,y,z};wall=w;}
        }
        if(best==null||!in(best[0],best[2])) return;
        int x=best[0],y=best[1],z=best[2];
        if(!store.get(x,y,z).isAir()||y>store.surface(x,z)) return;
        // The local tree: the nearest log standing in this chunk, else spruce, oak or birch by hash.
        BlockState wood=Blocks.SPRUCE_LOG.defaultBlockState();double near=1e9;
        for(int zz=minZ;zz<=minZ+15;zz++) for(int xx=minX;xx<=minX+15;xx++) {
            double d=Math.hypot(xx-mx,zz-mz);
            if(d>=near||d>14) continue;
            int g=store.surface(xx,zz);
            for(int yy=g;yy<=g+3;yy++) if(store.get(xx,yy,zz).is(BlockTags.LOGS)) {wood=store.get(xx,yy,zz);near=d;break;}
        }
        var axis=wall.getAxis()==Direction.Axis.X?Direction.Axis.Z:Direction.Axis.X;
        if(!put(x,y,z,stripped(wood,u(61,x,y,z),axis),Deco.GNAWED_LOG)) return;
        // A second block along the wall when it is just as free and in the same chunk.
        var along=axis==Direction.Axis.X?Direction.EAST:Direction.SOUTH;
        for(var side:new Direction[]{along,along.getOpposite()}) {
            int ax=x+side.getStepX(),az=z+side.getStepZ();
            if(in(ax,az)&&den.part(ax,y,az)==Part.VESTIBULE&&floorCell(ax,y,az)&&!nearTrail(ax,y,az,1)&&wallBeside(ax,y,az,wall)&&store.get(ax,y,az).isAir()
                    &&put(ax,y,az,stripped(wood,u(61,x,y,z),axis),Deco.GNAWED_LOG)) break;
        }
        var away=wall.getOpposite();
        int mkx=x+away.getStepX(),mkz=z+away.getStepZ();
        if(in(mkx,mkz)&&store.get(mkx,y,mkz).isAir())
            put(mkx,y,mkz,WorldgenContent.CLAW_MARKS.defaultBlockState().setValue(ClawMarksBlock.FACING,away).setValue(ClawMarksBlock.MARKS,1+(int)(u(62,x,y,z)*3)),Deco.GNAWED_LOG);
    }

    /** The spoil heap: 4 to 8 cells of dug-out earth against a chamber wall, away from the bed and the trail, one block high (two on the middle). */
    private void spoilHeap() {
        int nx=den.nestX,nz=den.nestZ;
        if(nx+9<minX||nx-9>minX+15||nz+9<minZ||nz-9>minZ+15) return;
        var anchors=new ArrayList<double[]>();
        for(int z=nz-8;z<=nz+8;z++) for(int x=nx-8;x<=nx+8;x++) for(int y=den.nestY-1;y<=den.nestY+4;y++) {
            if(den.part(x,y,z)!=Part.CHAMBER||!floorCell(x,y,z)||reserved(x,y,z)||Math.hypot(x-nx,z-nz)<3||nearTrail(x,y,z,2)) continue;
            boolean wall=false;
            for(var d:H) if(wallBeside(x,y,z,d)&&wallBeside(x,y+1,z,d)) {wall=true;break;}
            if(!wall) continue;
            anchors.add(new double[]{u(31,x,y,z),x,y,z});
        }
        anchors.sort((p,q)->Double.compare(p[0],q[0]));
        // The walk guard (integration fix): a cell joins the heap only if a 2 x 2 bear walking from the bed still reaches, within 3 blocks, every place it reached
        // without the heap; an anchor that keeps fewer than 3 cells under the guard gives way to the next best (6 tries). Pure from the den codes, so every chunk
        // agrees on the same cells.
        var seed0=bearSeat();
        List<int[]> cells=null;int cy=0;int layers=0;
        for(int ai=0;ai<Math.min(6,anchors.size())&&cells==null;ai++) {
            int cx=(int)anchors.get(ai)[1];cy=(int)anchors.get(ai)[2];int cz=(int)anchors.get(ai)[3];
            var cand=new ArrayList<int[]>();
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
                int x=cx+dx,z=cz+dz;
                if(den.part(x,cy,z)==Part.CHAMBER&&floorCell(x,cy,z)&&!reserved(x,cy,z)&&!nearTrail(x,cy,z,1)) cand.add(new int[]{x,cy,z});
            }
            final int fcx=cx,fcz=cz,fcy=cy;
            cand.sort((p,q)->{
                int da=Math.abs(p[0]-fcx)+Math.abs(p[2]-fcz),db=Math.abs(q[0]-fcx)+Math.abs(q[2]-fcz);
                return da!=db?Integer.compare(da,db):Double.compare(u(32,p[0],fcy,p[2]),u(32,q[0],fcy,q[2]));
            });
            // 4 to 8 blocks in all (the card's heap): from 6 up, the first two cells carry a second layer, so floor cells = blocks - layers.
            int blocks=4+(int)(u(33,cx,cy,cz)*5),lay=blocks>=6?2:0;
            int want=Math.min(cand.size(),blocks-lay);
            var heapKeys=new HashSet<Long>();var kept=new ArrayList<int[]>();
            if(seed0==null) kept.addAll(cand.subList(0,want));
            else {
                var before=bearReach(seed0,heapKeys,cy);
                for(var c:cand) {
                    if(kept.size()>=want) break;
                    heapKeys.add(key(c[0],0,c[2]));
                    if(routesKept(before,bearReach(seed0,heapKeys,cy))) kept.add(c); else heapKeys.remove(key(c[0],0,c[2]));
                }
            }
            if(kept.size()>=3) {cells=kept;layers=lay;}
        }
        if(cells==null) return;
        int n=cells.size();
        for(int i=0;i<n;i++) {
            int x=cells.get(i)[0],z=cells.get(i)[2];
            if(!in(x,z)||!store.get(x,cy,z).isAir()) continue;
            double t=u(34,x,cy,z);
            var block=t<.5?Blocks.COARSE_DIRT:t<.7?Blocks.ROOTED_DIRT:Blocks.GRAVEL;
            if(put(x,cy,z,block.defaultBlockState(),Deco.SPOIL)&&i<layers&&store.get(x,cy+1,z).isAir()) put(x,cy+1,z,Blocks.COARSE_DIRT.defaultBlockState(),Deco.SPOIL);
        }
    }

    /** The standing place near the bed whose walk reaches the most (the bed head is not open air, so the nearest fit may be a closed alcove), or null. */
    private int[] bearSeat() {
        int[] best=null;int bestSize=-1,floods=0;var covered=new HashSet<Long>();
        for(int r=0;r<=4&&floods<4;r++) for(int dz=-r;dz<=r&&floods<4;dz++) for(int dx=-r;dx<=r&&floods<4;dx++) {
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r) continue;
            for(int dy=-2;dy<=2&&floods<4;dy++) {
                int x=den.nestX+dx,y=den.nestY+dy,z=den.nestZ+dz;
                if(covered.contains(key(x,y,z))||!bearFits(x,y,z,null,0)) continue;
                var seat=new int[]{x,y,z};var reach=bearReach(seat,null,0);floods++;
                covered.addAll(reach);
                if(reach.size()>bestSize) {bestSize=reach.size();best=seat;}
            }
        }
        return best;
    }
    /** The 2 x 2 bear fits at the corner (x,y,z): three open cells over each of the four columns, a solid floor under at least one and no deeper than one block
     *  under any. A heap column (its two blocks from {@code hy}) is solid. */
    private boolean bearFits(int x,int y,int z,HashSet<Long> heap,int hy) {
        int carried=0;
        for(int dx=0;dx<2;dx++) for(int dz=0;dz<2;dz++) {
            int px=x+dx,pz=z+dz;boolean h=heap!=null&&heap.contains(key(px,0,pz));
            for(int k=0;k<3;k++) {if(!open(den.code(px,y+k,pz))||h&&y+k>=hy&&y+k<=hy+1) return false;}
            if(carriesBear(px,y-1,pz,h,hy)) carried++;
            else if(!carriesBear(px,y-2,pz,h,hy)) return false;
        }
        return carried>=1;
    }
    private boolean carriesBear(int x,int y,int z,boolean heap,int hy) {
        if(heap&&y>=hy&&y<=hy+1) return true;
        var c=den.code(x,y,z);
        return !open(c)&&c!=Code.WATER;
    }
    /** The 2 x 2 standing places reachable from the seat, within 14 blocks of the bed, with the heap's columns solid. */
    private HashSet<Long> bearReach(int[] seat,HashSet<Long> heap,int hy) {
        var seen=new HashSet<Long>();var queue=new java.util.ArrayDeque<int[]>();
        seen.add(key(seat[0],seat[1],seat[2]));queue.add(seat);
        while(!queue.isEmpty()) {
            var n=queue.poll();
            for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
                if(dx==0&&dz==0) continue;
                int x=n[0]+dx,z=n[2]+dz;
                if(Math.abs(x-den.nestX)>14||Math.abs(z-den.nestZ)>14) continue;
                for(int dy=-1;dy<=1;dy++) {
                    int y=n[1]+dy;
                    if(!bearFits(x,y,z,heap,hy)) continue;
                    if(dx!=0&&dz!=0&&!(bearFitsAny(n[0]+dx,n[1],n[2],heap,hy)&&bearFitsAny(n[0],n[1],n[2]+dz,heap,hy))) break;
                    if(seen.add(key(x,y,z))) queue.add(new int[]{x,y,z});
                    break;
                }
            }
        }
        return seen;
    }
    private boolean bearFitsAny(int x,int y,int z,HashSet<Long> heap,int hy) {
        for(int dy=-1;dy<=1;dy++) if(bearFits(x,y+dy,z,heap,hy)) return true;
        return false;
    }
    /** Every place reachable without the heap has a place reachable with it within 2 blocks, and the heap costs under 4% of the places. */
    private static boolean routesKept(HashSet<Long> before,HashSet<Long> after) {
        if(after.size()*100L<before.size()*96L) return false;
        for(long k:before) {
            if(after.contains(k)) continue;
            int x=(int)((k>>42)&0x3FFFFF);if(x>=0x200000) x-=0x400000;
            int z=(int)((k>>20)&0x3FFFFF);if(z>=0x200000) z-=0x400000;
            int y=(int)(k&0xFFFFF);
            boolean near=false;
            for(int dz=-2;dz<=2&&!near;dz++) for(int dx=-2;dx<=2&&!near;dx++) for(int dy=-1;dy<=1&&!near;dy++) near=after.contains(key(x+dx,y+dy,z+dz));
            if(!near) return false;
        }
        return true;
    }

    /** The aligned 8 x 8 squares (by their corner) that may hold a claw-marked trunk: the squares with at least three eighths of their area in the disc of radius 12 round the mouth, ranked by the
     *  den's hash, the first 4 to 6. Pure from the den, so every chunk agrees and a dense forest never marks more than 6 trees. */
    static List<int[]> clawSquares(BearDens.Den den) {
        long seed=BearDens.stockSeed(den)^SALT;
        int mx=den.mouthX,mz=den.mouthZ;
        var all=new ArrayList<int[]>();
        for(int sz=Math.floorDiv(mz-12,8)*8;sz<=mz+12;sz+=8) for(int sx=Math.floorDiv(mx-12,8)*8;sx<=mx+12;sx+=8) {
            int in=0;
            for(int z=sz;z<sz+8;z++) for(int x=sx;x<sx+8;x++) if(Math.hypot(x-mx,z-mz)<=12) in++;
            if(in>=24&&den.touchesChunk(Math.floorDiv(sx,16),Math.floorDiv(sz,16))) all.add(new int[]{sx,sz}); // at least three eighths of the square lies in the disc, so a forest holds a trunk there, in a chunk the den touches (the only chunks that are dressed)
        }
        all.sort((p,q)->Double.compare(uu(seed,40,p[0],0,p[1]),uu(seed,40,q[0],0,q[1])));
        return all.subList(0,Math.min(all.size(),4+(int)(uu(seed,44,den.id,0,0)*3)));
    }

    /** Claw-marked trunks within 12 blocks of the mouth: one trunk in each of the 4 to 6 squares {@link #clawSquares} names (so never more than 6 trees), the
     *  marked face toward the mouth, 1 to 2.5 blocks above the ground. A trunk is a log standing on a non-log block near the model ground; the blocks are read,
     *  never a heightmap. The first mark of a tree is counted as the tree ({@code CLAW_TREE}), the second as a mark ({@code CLAW_MARK}). */
    private void clawTrees() {
        int mx=den.mouthX,mz=den.mouthZ;
        if(mx+13<minX||mx-13>minX+15||mz+13<minZ||mz-13>minZ+15) return;
        for(var sq:clawSquares(den)) {
            int sx=sq[0],sz=sq[1];
            if(sx<minX||sx>minX+15||sz<minZ||sz>minZ+15) continue;
            int bx=0,by=0,bz=0;double bestH=2;boolean found=false;
            for(int z=sz;z<sz+8;z++) for(int x=sx;x<sx+8;x++) {
                if(Math.hypot(x-mx,z-mz)>12) continue;
                int g=store.surface(x,z);
                for(int y=g-1;y<=g+3;y++) {
                    if(store.get(x,y,z).is(BlockTags.LOGS)&&!store.get(x,y-1,z).is(BlockTags.LOGS)&&solid(store.get(x,y-1,z))) {
                        // A trunk whose marked faces both lie across the chunk seam cannot be marked from here: not a candidate.
                        boolean east=Math.abs(mx-x)>=Math.abs(mz-z);
                        int f1x=east?x+(mx>=x?1:-1):x,f1z=east?z:z+(mz>=z?1:-1),f2x=east?x:x+(mx>=x?1:-1),f2z=east?z+(mz>=z?1:-1):z;
                        if(!in(f1x,f1z)&&!in(f2x,f2z)) break;
                        double h=u(41,x,y,z);
                        if(h<bestH) {bestH=h;bx=x;by=y;bz=z;found=true;}
                        break;
                    }
                }
            }
            if(!found) continue;
            int dx=mx-bx,dz=mz-bz;
            Direction first=Math.abs(dx)>=Math.abs(dz)?(dx>=0?Direction.EAST:Direction.WEST):(dz>=0?Direction.SOUTH:Direction.NORTH);
            Direction second=Math.abs(dx)>=Math.abs(dz)?(dz>=0?Direction.SOUTH:Direction.NORTH):(dx>=0?Direction.EAST:Direction.WEST);
            for(var face:new Direction[]{first,second}) {
                int ax=bx+face.getStepX(),az=bz+face.getStepZ();
                if(!in(ax,az)) continue;
                int marks=0;
                for(int off=1;off<=2;off++) {
                    int y=by+off;
                    if(off==2&&u(42,bx,by,bz)<.5) continue;
                    if(store.get(bx,y,bz).is(BlockTags.LOGS)&&store.get(ax,y,az).isAir()
                            &&put(ax,y,az,WorldgenContent.CLAW_MARKS.defaultBlockState().setValue(ClawMarksBlock.FACING,face).setValue(ClawMarksBlock.MARKS,1+(int)(u(43,bx,y,bz)*3)),
                            marks==0?Deco.CLAW_TREE:Deco.CLAW_MARK))
                        marks++;
                }
                if(marks>0) break;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ the plan (4.2 counts)
    /** What a planned cell becomes. */
    enum Kind {LITTER,FUR,BONES,ANTLER,FISH,BERRY,CEIL_SCRATCH,WALL_SCRATCH}
    /** One planned cell; {@code dir} is the index in H of the wall a wall scratch rakes. */
    record Placed(int x,int y,int z,Kind kind,int dir) {}
    private record Cand(int x,int y,int z,double key,int dir) {}
    /** The den-wide choice of every counted decoration: each kind's number is a hash of the den inside the card's range, the cells are the lowest-ranked
     *  candidates by position hash. Pure from the den's codes, built once per den (cached) and read by every chunk, so the chunks agree to the cell. */
    static final class Plan {
        final List<Placed> placed=new ArrayList<>();
        int count(Kind k) {int n=0;for(var p:placed) if(p.kind==k) n++;return n;}
    }
    private static final Map<String,Plan> PLANS=new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Plan> e) {return size()>48;}
    };
    static Plan planOf(BearDens.Den den) {
        String k=den.fingerprint();
        synchronized(PLANS) {var p=PLANS.get(k);if(p!=null) return p;}
        var built=build(den);
        synchronized(PLANS) {return PLANS.computeIfAbsent(k,x->built);}
    }
    private static int span(long seed,int salt,int id,int lo,int hi) {return lo+(int)(uu(seed,salt,id,0,0)*(hi-lo+1));}
    private static void take(List<Placed> out,HashSet<Long> taken,List<Cand> c,int n,Kind kind) {
        c.sort((p,q)->Double.compare(p.key,q.key));
        for(var e:c) {
            if(n<=0) break;
            if(!taken.add(key(e.x,e.y,e.z))) continue;
            out.add(new Placed(e.x,e.y,e.z,kind,e.dir));n--;
        }
    }
    private static Plan build(BearDens.Den den) {
        long seed=BearDens.stockSeed(den)^SALT;
        var litter=new ArrayList<Cand>();var fur=new ArrayList<Cand>();var bones=new ArrayList<Cand>();var antler=new ArrayList<Cand>();
        var fish=new ArrayList<Cand>();var berry=new ArrayList<Cand>();var ceil=new ArrayList<Cand>();var wall=new ArrayList<Cand>();
        for(long ck:den.chunkKeys()) {
            int cx=CaveRegistry.chunkX(ck),cz=CaveRegistry.chunkZ(ck);
            int x0=Math.max(cx*16,den.minX),x1=Math.min(cx*16+15,den.maxX),z0=Math.max(cz*16,den.minZ),z1=Math.min(cz*16+15,den.maxZ);
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) for(int y=den.minY;y<=den.maxY;y++) {
                if(den.code(x,y,z)!=Code.AIR||reservedOf(den,x,y,z)||den.zone(x,y,z)!=Zone.NONE) continue;
                var part=den.part(x,y,z);
                var below=den.code(x,y-1,z);
                boolean floor=!open(below)&&below!=Code.WATER;
                if(floor&&!(x==den.stashX&&z==den.stashZ)) {
                    boolean trail=below==Code.TRAIL,bedding=below==Code.BEDDING;
                    double dBed=Math.hypot(x-den.nestX,z-den.nestZ);
                    double r=uu(seed,1,x,y,z);
                    switch(part) {
                        case MOUTH -> {if(trail) fur.add(new Cand(x,y,z,1+r,0)); else litter.add(new Cand(x,y,z,r,0));}
                        case VESTIBULE -> {
                            if(trail) fur.add(new Cand(x,y,z,1+r,0));
                            else {litter.add(new Cand(x,y,z,r,0));fish.add(new Cand(x,y,z,r,0));}
                        }
                        case BEND,PASSAGE,LEAD,BACK_ENTRANCE -> {if(trail) fur.add(new Cand(x,y,z,1+r,0));}
                        case SQUEEZE -> fur.add(new Cand(x,y,z,r,0));
                        case SEEP -> fish.add(new Cand(x,y,z,r-1,0));
                        case MIDDEN -> {
                            bones.add(new Cand(x,y,z,r,0));antler.add(new Cand(x,y,z,uu(seed,14,x,y,z),0));
                            litter.add(new Cand(x,y,z,.6+r,0));
                        }
                        case CHAMBER,ALCOVE -> {
                            if(bedding) fur.add(new Cand(x,y,z,r,0));
                            else if(!trail) {
                                litter.add(new Cand(x,y,z,r,0));
                                bones.add(new Cand(x,y,z,1+r,0));
                                berry.add(new Cand(x,y,z,(part==Part.CHAMBER&&dBed>=4?0:1)+r,0));
                            }
                        }
                        default -> {}
                    }
                }
                // Rock scratches: the walls of the rooms in the second and third cell above the floor, and the roof over the bed.
                if(part==Part.VESTIBULE||part==Part.CHAMBER||part==Part.ALCOVE||part==Part.MIDDEN) {
                    int h=0;
                    if(below==Code.AIR) {
                        var c2=den.code(x,y-2,z);
                        if(!open(c2)&&c2!=Code.WATER) h=1;
                        else if(c2==Code.AIR) {var c3=den.code(x,y-3,z);if(!open(c3)&&c3!=Code.WATER) h=2;}
                    }
                    if(h>0) {
                        int start=(int)(uu(seed,8,x,y,z)*4),dir=-1;
                        for(int i=0;i<4&&dir<0;i++) {
                            var d=H[(start+i)&3];
                            int wx=x+d.getStepX(),wz=z+d.getStepZ();
                            if(Math.floorDiv(wx,16)==Math.floorDiv(x,16)&&Math.floorDiv(wz,16)==Math.floorDiv(z,16)&&den.code(wx,y,wz)==Code.KEEP) dir=(start+i)&3;
                        }
                        if(dir>=0) wall.add(new Cand(x,y,z,uu(seed,7,x,y,z)+(part==Part.MIDDEN?.3:part==Part.VESTIBULE?.1:0),dir));
                    }
                }
                if(part==Part.ALCOVE||part==Part.CHAMBER) {
                    var up=den.code(x,y+1,z);
                    if(!open(up)&&up!=Code.WATER) {
                        for(int k=1;k<=5;k++) {
                            var c=den.code(x,y-k,z);
                            if(open(c)) continue;
                            if(c==Code.BEDDING||c==Code.BED_HEAD||c==Code.NOOK) ceil.add(new Cand(x,y,z,uu(seed,6,x,y,z),0));
                            break;
                        }
                    }
                }
            }
        }
        // The card's ranges (4.2). The low end of each is raised a little by the cells another anchor (the log, the heap) may take first, so a den lands inside.
        var plan=new Plan();var taken=new HashSet<Long>();
        take(plan.placed,taken,fur,span(seed,101,den.id,10,20),Kind.FUR);
        take(plan.placed,taken,fish,span(seed,102,den.id,4,8),Kind.FISH);
        take(plan.placed,taken,berry,span(seed,103,den.id,3,6),Kind.BERRY);
        take(plan.placed,taken,antler,span(seed,104,den.id,0,2),Kind.ANTLER);
        take(plan.placed,taken,bones,span(seed,105,den.id,8,18),Kind.BONES);
        take(plan.placed,taken,litter,span(seed,106,den.id,22,39),Kind.LITTER);
        int scr=span(seed,107,den.id,12,30);
        int ceilN=Math.min(ceil.size(),scr/3);
        take(plan.placed,taken,ceil,ceilN,Kind.CEIL_SCRATCH);
        take(plan.placed,taken,wall,scr-ceilN,Kind.WALL_SCRATCH);
        return plan;
    }

    /** Lays this chunk's share of the {@link Plan}. */
    private void planned() {
        for(var p:planOf(den).placed) {
            int x=p.x,y=p.y,z=p.z;
            if(!in(x,z)) continue;
            switch(p.kind) {
                case FUR -> decal(x,y,z,scatter(BearDenContent.FUR_TUFTS,x,y,z,10),Deco.FUR);
                case FISH -> decal(x,y,z,scatter(BearDenContent.FISH_BONES,x,y,z,12),Deco.FISH_BONES);
                case BERRY -> decal(x,y,z,scatter(BearDenContent.BERRY_STAIN,x,y,z,15),Deco.BERRY);
                case ANTLER -> decal(x,y,z,scatter(BearDenContent.ANTLER_SHED,x,y,z,14),Deco.ANTLER);
                case BONES -> decal(x,y,z,scatter(BearDenContent.SCATTERED_BONES,x,y,z,13),Deco.BONES);
                case LITTER -> {
                    var part=den.part(x,y,z);
                    boolean grass=(part==Part.MOUTH||part==Part.VESTIBULE)&&u(3,x,y,z)<.25;
                    decal(x,y,z,grass?Blocks.SHORT_DRY_GRASS.defaultBlockState():litter(x,y,z),Deco.LITTER);
                }
                case CEIL_SCRATCH -> decal(x,y,z,scratch(Direction.DOWN,x,y,z),Deco.SCRATCH);
                case WALL_SCRATCH -> {
                    var d=H[p.dir];
                    int wx=x+d.getStepX(),wz=z+d.getStepZ();
                    if(in(wx,wz)&&RockScratchesBlock.isHost(store.get(wx,y,wz))&&solid(store.get(wx,y,wz)))
                        decal(x,y,z,scratch(d.getOpposite(),x,y,z).setValue(RockScratchesBlock.MARKS,1+(int)(u(9,x,y,z)*3)),Deco.SCRATCH);
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ the cells
    private void cells() {
        int x0=Math.max(minX,den.minX),x1=Math.min(minX+15,den.maxX),z0=Math.max(minZ,den.minZ),z1=Math.min(minZ+15,den.maxZ);
        boolean frost=den.zones.contains(Zone.FROST);
        int lo=den.minY,span=den.maxY-lo+3;
        var codes=new Code[span];
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            int ground=store.surface(x,z);
            int top=Math.min(den.maxY,ground);
            if(top<lo) continue;
            for(int y=lo-1;y<=top+1;y++) codes[y-lo+1]=den.code(x,y,z);
            for(int y=lo;y<=top;y++) {
                var c=codes[y-lo+1];
                if(!open(c)||!store.get(x,y,z).isAir()) continue;
                var below=codes[y-lo];
                var fl=store.get(x,y-1,z);
                boolean floor=solid(fl)&&below!=Code.WATER;
                var up=store.get(x,y+1,z);
                boolean ceil=y+1<=ground&&solid(up)&&codes[y-lo+2]!=Code.WATER;
                int rel=floor?1:(!solid(fl)&&solid(store.get(x,y-2,z))?2:0);
                if(!floor&&!ceil&&rel==0) continue;
                if(reserved(x,y,z)) continue;
                var part=den.part(x,y,z);var zone=den.zone(x,y,z);
                if(floor) floor(x,y,z,part,zone,below,frost);
                if(ceil) ceiling(x,y,z,part,zone,ground,codes,y-lo+1);
                if(rel>0) walls(x,y,z,part,zone,frost);
            }
        }
    }

    private void floor(int x,int y,int z,Part part,Zone zone,Code below,boolean frostDen) {
        boolean trail=below==Code.TRAIL,bedding=below==Code.BEDDING;
        double r=u(1,x,y,z),r2=u(2,x,y,z),r3=u(3,x,y,z);
        switch(zone) {
            case ROOT -> {
                if(r<.30&&floorReplace(x,y,z,Blocks.ROOTED_DIRT.defaultBlockState(),Deco.ROOT_HALL)) return;
                if(r<.45&&floorReplace(x,y,z,Blocks.COARSE_DIRT.defaultBlockState(),Deco.ROOT_HALL)) return;
                if(r2<.20&&decal(x,y,z,Blocks.MOSS_CARPET.defaultBlockState(),Deco.ROOT_HALL)) return;
            }
            case FROST -> {
                if(r<.35&&floorReplace(x,y,z,Blocks.PACKED_ICE.defaultBlockState(),Deco.FROST)) return;
                if(r2<.08&&decal(x,y,z,Blocks.SNOW.defaultBlockState(),Deco.FROST)) return;
            }
            case STILL -> {
                if(r<.10&&floorReplace(x,y,z,Blocks.GRAVEL.defaultBlockState(),Deco.STILL)) return;
                if(r<.16&&floorReplace(x,y,z,Blocks.CLAY.defaultBlockState(),Deco.STILL)) return;
                if(r2<.14&&decal(x,y,z,Blocks.MOSS_CARPET.defaultBlockState(),Deco.STILL)) return;
            }
            case DRIPSTONE -> {
                if(r<.20&&floorReplace(x,y,z,Blocks.DRIPSTONE_BLOCK.defaultBlockState(),Deco.DRIPSTONE)) return;
                if(r2<.06&&!trail&&roomy(x,y,z)&&decal(x,y,z,stalagmite(),Deco.DRIPSTONE)) return;
            }
            default -> {}
        }
        switch(part) {
            case SEEP -> {
                if(r2<.12&&floorReplace(x,y,z,WorldgenContent.SPHAGNUM_MOSS.defaultBlockState(),Deco.MOSS)) return;
            }
            case VENT -> {
                if(frostDen) {
                    if(floorCell(x,y,z)) {boolean wide=roomy(x,y,z);decal(x,y,z,snow((wide?3:1)+(int)(r*(wide?3:2))),Deco.SNOW);}
                }
            }
            default -> {}
        }
        // The snow cone's skirt: the open floor beside a vent foot, in a frost den.
        if(frostDen&&part!=Part.VENT) {
            for(var d:H) if(den.part(x+d.getStepX(),y,z+d.getStepZ())==Part.VENT) {decal(x,y,z,snow(1+(int)(r*2)),Deco.SNOW);break;}
        }
    }

    private static BlockState snow(int layers) {return Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS,Math.max(1,Math.min(8,layers)));}
    private static BlockState stalagmite() {
        return Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(net.minecraft.world.level.block.SpeleothemBlock.TIP_DIRECTION,Direction.UP).setValue(net.minecraft.world.level.block.SpeleothemBlock.THICKNESS,SpeleothemThickness.TIP);
    }
    private static BlockState stalactite() {
        return Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(net.minecraft.world.level.block.SpeleothemBlock.TIP_DIRECTION,Direction.DOWN).setValue(net.minecraft.world.level.block.SpeleothemBlock.THICKNESS,SpeleothemThickness.TIP);
    }

    private void ceiling(int x,int y,int z,Part part,Zone zone,int ground,Code[] codes,int idx) {
        int roof=ground-(y+1);
        double r=u(5,x,y,z);
        switch(zone) {
            case ROOT -> {if(roof<=8&&r<.30) {decal(x,y,z,Blocks.HANGING_ROOTS.defaultBlockState(),Deco.ROOT_HALL);return;}}
            case FROST -> {}
            case STILL -> {if(r<.05&&tallUnder(x,y,z)) {decal(x,y,z,stalactite(),Deco.STILL);return;}}
            case DRIPSTONE -> {if(r<.12&&tallUnder(x,y,z)) {decal(x,y,z,stalactite(),Deco.DRIPSTONE);return;}}
            default -> {}
        }
        boolean home=part==Part.VESTIBULE||part==Part.CHAMBER||part==Part.ALCOVE||part==Part.MIDDEN||part==Part.BEND||part==Part.PASSAGE;
        if(zone==Zone.NONE&&home&&roof<=6&&r<.10) {decal(x,y,z,Blocks.HANGING_ROOTS.defaultBlockState(),Deco.ROOTS);return;}
    }

    private static BlockState scratch(Direction facing,int x,int y,int z) {
        return BearDenContent.ROCK_SCRATCHES.defaultBlockState().setValue(RockScratchesBlock.FACING,facing);
    }

    /** Walls: moss at the seep and the vent foot, the frost reach's ice crust. (The rock scratches are planned: see {@link #build}.) */
    private void walls(int x,int y,int z,Part part,Zone zone,boolean frostDen) {
        double r=u(7,x,y,z);
        if(part==Part.SEEP||part==Part.VENT) {
            if(u(16,x,y,z)<(part==Part.VENT?.5:.25)) {
                var d=H[(int)(u(17,x,y,z)*4)];
                int wx=x+d.getStepX(),wz=z+d.getStepZ();
                if(in(wx,wz)&&solid(store.get(wx,y,wz))&&!store.get(wx,y,wz).hasBlockEntity())
                    decal(x,y,z,RiverLifeContent.Dressing.ROCK_MOSS.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(d),true),Deco.MOSS);
            }
            return;
        }
        if(zone==Zone.FROST&&r<.15) {
            var d=H[(int)(u(18,x,y,z)*4)];
            int wx=x+d.getStepX(),wz=z+d.getStepZ();
            if(in(wx,wz)&&den.code(wx,y,wz)==Code.KEEP&&solid(store.get(wx,y,wz))) put(wx,y,wz,Blocks.PACKED_ICE.defaultBlockState(),Deco.FROST);
        }
    }
}
