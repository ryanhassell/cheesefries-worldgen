package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.Thermokarst;

/** R394. The blocks of a thermokarst field: {@link Thermokarst}'s column rule and its trees translated into block
 *  states over any block store, so the generator lays a chunk's thaw and a test lays it in memory by the same code.
 *
 *  Per column, after the surface pass: the ground is cut down to its own settled top, so the whole field sags; a
 *  basin's floor is laid as mud with the fresh grey slurry off its headwall fanned across it; a bank is cut steeply
 *  and a HEADWALL is not cut at all -- the turf stands to the edge and the wall under it is opened, R223's frozen peat
 *  for a block or two over a bare face of {@code dirty_ice}, with mud running out of its foot. Water stands in the
 *  ponded basins.
 *
 *  THE DRUNKEN FOREST is the part worth reading. A tree is drawn by WALKING ITS OWN AXIS rather than by stacking logs
 *  in a column: the axis leaves the foot at {@link Thermokarst.Tree#tilt} radians off vertical on its own bearing, and
 *  the walk sets every block the axis passes through, so the trunk is continuous however far it leans. Each log takes
 *  the axis of the step that placed it, so a trunk that has moved sideways carries a horizontal log there and reads as
 *  a lean rather than as a staircase of uprights. The crown is hung on the SAME axis -- its rings are centred on the
 *  leaning trunk, not on the column the tree's foot is in -- which is the whole difference between a leaning tree and
 *  an upright tree standing in a hole. Dead trees are bare poles with a stub or two, which is what a drowned spruce is.
 *
 *  R225: nothing new. The wall is R223's frozen peat and R270's dirty ice, the slurry is R224's grey mud and the floor
 *  is vanilla mud -- this is the same material as the country next door, coming apart. */
final class ThermokarstBlocks {
    private ThermokarstBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    static BlockState cover(Thermokarst.Cover cover,long seed,int x,int z) {
        return switch(cover) {
            case TUSSOCK->tussock(seed,x,z);
            case PEAT->WorldgenContent.FROZEN_PEAT.defaultBlockState();
            case ICE->WorldgenContent.DIRTY_ICE.defaultBlockState();
            case MUD->Blocks.MUD.defaultBlockState();
            case SLURRY->WorldgenContent.GREY_MUD.defaultBlockState();
            case WATER->Blocks.WATER.defaultBlockState();
        };
    }
    /** The thawing surface: a hummocky mat of moss and sedge over peat, with the mineral silt showing where the ground
     *  has turned over. Read off a field rather than a per-block hash, so it is patches and not confetti. */
    private static BlockState tussock(long seed,int x,int z) {
        // Broad patches of three grounds and no gravel: the first oblique read as confetti, four materials at a
        // five-block wavelength over the whole field.
        double u=.5+.5*(.7*Noise.value(seed^0x7A55L,x/13,0,z/13)+.3*Noise.value(seed^0x7A56L,x/4.5,0,z/4.5));
        return u<.58?Blocks.PODZOL.defaultBlockState():u<.80?Blocks.COARSE_DIRT.defaultBlockState()
                :WorldgenContent.FROZEN_PEAT.defaultBlockState();
    }
    private static BlockState log(Thermokarst.Tree tree,Direction.Axis axis) {
        return Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis);
    }
    private static BlockState leaves() {
        return Blocks.SPRUCE_LEAVES.defaultBlockState()
                .setValue(BlockStateProperties.PERSISTENT,Boolean.FALSE).setValue(BlockStateProperties.DISTANCE,1);
    }

    /** Builds the thermokarst in the sixteen columns at (minX, minZ) and every tree that reaches them. */
    static long build(Thermokarst karst,long seed,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Store store) {
        if(!karst.touches(minX,minZ)) return 0;
        var air=Blocks.AIR.defaultBlockState();
        long written=0;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var g=karst.ground(bx,bz);
            if(g==null) continue;
            int surface=ground.applyAsInt(bx,bz);
            if(surface<=minY+8||surface>=maxY-16) continue;
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            if(!loose(store.get(bx,surface,bz))&&!store.get(bx,surface,bz).isSolid()) continue;
            for(int y=surface+1;y<=surface+2&&y<maxY-1;y++) {
                var over=store.get(bx,y,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) {store.set(bx,y,bz,air);written++;}
            }
            int top=g.top();
            if(top<surface) {
                for(int y=surface;y>top&&y>minY+2;y--) {
                    var old=store.get(bx,y,bz);
                    if(!loose(old)&&!old.isSolid()) break;
                    store.set(bx,y,bz,air);written++;
                }
            } else if(top>surface) {
                // The lip a thaw lake needs round its water where the ground between the rule's samples dips: frozen peat,
                // a block or two, which is what a slump's rim is made of anyway.
                for(int y=surface+1;y<=top&&y<maxY-2;y++) {
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) break;
                    store.set(bx,y,bz,WorldgenContent.FROZEN_PEAT.defaultBlockState());written++;
                }
            }
            if(top<=minY+4) continue;
            store.set(bx,top,bz,cover(g.cover()==Thermokarst.Cover.WATER?Thermokarst.Cover.MUD:g.cover(),seed,bx,bz));
            written++;
            // THE FACE. Under a headwall column the whole wall is open: a block or two of frozen peat under the turf,
            // then the ground ice it was standing on, and mud where the ice has already gone at the foot.
            if(g.face()>0) {
                int peat=1+(Noise.unit(Noise.mix(seed^0x1CE7L^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0x632BE59BD9B4E019L)))<.5?1:0);
                for(int i=1;i<=g.face();i++) {
                    int y=top-i;
                    if(y<=minY+2) break;
                    var old=store.get(bx,y,bz);
                    if(!loose(old)&&!old.isSolid()) break;
                    store.set(bx,y,bz,i<=peat?WorldgenContent.FROZEN_PEAT.defaultBlockState()
                            :i>=g.face()?WorldgenContent.GREY_MUD.defaultBlockState()
                            :WorldgenContent.DIRTY_ICE.defaultBlockState());
                    written++;
                }
            } else {
                for(int i=1;i<=3;i++) {
                    int y=top-i;
                    if(y<=minY+2) break;
                    var old=store.get(bx,y,bz);
                    if(!loose(old)&&!old.isSolid()) break;
                    if(!loose(old)) break;
                    store.set(bx,y,bz,g.cover()==Thermokarst.Cover.MUD||g.cover()==Thermokarst.Cover.SLURRY
                            ||g.cover()==Thermokarst.Cover.WATER
                            ?Blocks.MUD.defaultBlockState():WorldgenContent.FROZEN_PEAT.defaultBlockState());
                    written++;
                }
            }
            int water=g.water();
            if(water!=Integer.MIN_VALUE&&water>top) {
                for(int y=top+1;y<=Math.min(water,maxY-2);y++) {
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&!old.canBeReplaced()) break;
                    store.set(bx,y,bz,Blocks.WATER.defaultBlockState());written++;
                }
                continue;
            }
            if(top+1>=maxY-2||!store.get(bx,top+1,bz).isAir()) continue;
            switch(g.plant()) {
                case GRASS->{store.set(bx,top+1,bz,Blocks.SHORT_GRASS.defaultBlockState());written++;}
                case DRY_GRASS->{store.set(bx,top+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());written++;}
                case DEAD_BUSH->{store.set(bx,top+1,bz,Blocks.DEAD_BUSH.defaultBlockState());written++;}
                case MOSS->{store.set(bx,top+1,bz,Blocks.MOSS_CARPET.defaultBlockState());written++;}
                default->{}
            }
        }
        // The forest last, so a tree is never buried by the ground pass that follows it.
        for(var tree:karst.trees(minX,minZ,minX+15,minZ+15)) written+=tree(tree,karst,minX,minZ,minY,maxY,store);
        return written;
    }

    /** One leaning tree, walked up its own axis. Returns blocks written inside the chunk. */
    private static long tree(Thermokarst.Tree tree,Thermokarst karst,int minX,int minZ,int minY,int maxY,Store store) {
        var here=karst.ground(tree.x(),tree.z());
        if(here==null) return 0;
        // On the ground the build has actually left, never on the settled level the layout drew it at: in a bank the
        // ground is cut lower than that, and a trunk started at the settled level stood in the air over it.
        int base=here.top();
        if(base<=minY+4||base+tree.height()+4>=maxY) return 0;
        double dx=Math.cos(tree.bearing()),dz=Math.sin(tree.bearing());
        double rise=Math.cos(tree.tilt()),run=Math.sin(tree.tilt());
        long written=0;
        int lastX=tree.x(),lastY=base,lastZ=tree.z();
        // Walked in short steps along the axis, so the trunk is continuous at any lean: every block the line passes
        // through is set, and each takes the axis of the step that reached it.
        double step=.34;
        var trunk=new java.util.ArrayList<int[]>();
        trunk.add(new int[]{tree.x(),base,tree.z(),Direction.Axis.Y.ordinal()});
        for(double along=step;along<=tree.height();along+=step) {
            int tx=(int)Math.floor(tree.x()+.5+dx*run*along);
            int ty=base+(int)Math.floor(rise*along);
            int tz=(int)Math.floor(tree.z()+.5+dz*run*along);
            if(tx==lastX&&ty==lastY&&tz==lastZ) continue;
            var axis=ty!=lastY?Direction.Axis.Y:Math.abs(tx-lastX)>=Math.abs(tz-lastZ)?Direction.Axis.X:Direction.Axis.Z;
            // A diagonal step is bridged, or the trunk has a hole in it: the vertical one is taken first, and a step that
            // is diagonal in plan too gets the block between, which the first oblique showed as a chain of logs touching
            // only at their corners.
            if(ty!=lastY&&(tx!=lastX||tz!=lastZ)) trunk.add(new int[]{lastX,ty,lastZ,Direction.Axis.Y.ordinal()});
            if(tx!=lastX&&tz!=lastZ) trunk.add(new int[]{tx,ty,lastZ,Direction.Axis.X.ordinal()});
            trunk.add(new int[]{tx,ty,tz,axis.ordinal()});
            lastX=tx;lastY=ty;lastZ=tz;
        }
        for(var at:trunk) {
            if(at[0]<minX||at[0]>minX+15||at[2]<minZ||at[2]>minZ+15) continue;
            var old=store.get(at[0],at[1],at[2]);
            // A trunk goes THROUGH a neighbour's foliage, never round it. Stopped by a leaf, the block test found one
            // trunk in a handful broken where its neighbour's crown lay across it, and its top hanging in the air.
            // And through the moss carpet the ground pass laid: a carpet is not replaceable, and the block test found
            // every hanging trunk in SMALL broken at its first block off the foot's column, over a tuft of moss.
            if(!old.isAir()&&!old.canBeReplaced()&&!old.is(Blocks.SPRUCE_LEAVES)&&!old.is(Blocks.MOSS_CARPET)) continue;
            store.set(at[0],at[1],at[2],log(tree,Direction.Axis.values()[at[3]]));written++;
        }
        if(tree.dead()) {
            // A drowned spruce keeps a stub or two of branch and nothing else, which is what one looks like standing in
            // a thaw lake ten years after the water came up.
            for(int i=0;i<3;i++) {
                long h=Noise.mix(tree.seed()^0x57EBL^i);
                if(Noise.unit(h)>.55) continue;
                double along=tree.height()*(.45+.5*Noise.unit(h^1));
                // Off one face of the trunk and never its corner: a stub that touched only at an edge would hang in the air.
                boolean alongX=Noise.unit(h^3)<.5;
                int side=Noise.unit(h^2)<.5?-1:1;
                int sx=(int)Math.floor(tree.x()+.5+dx*run*along)+(alongX?side:0);
                int sy=base+(int)Math.floor(rise*along);
                int sz=(int)Math.floor(tree.z()+.5+dz*run*along)+(alongX?0:side);
                if(!trunk.stream().anyMatch(b->b[0]==sx-(alongX?side:0)&&b[1]==sy&&b[2]==sz-(alongX?0:side))) continue;
                if(sx<minX||sx>minX+15||sz<minZ||sz>minZ+15||sy>=maxY-2) continue;
                if(!store.get(sx,sy,sz).isAir()) continue;
                store.set(sx,sy,sz,log(tree,alongX?Direction.Axis.X:Direction.Axis.Z));
                written++;
            }
            return written;
        }
        // The crown, hung on the leaning axis: every ring is centred on the trunk where the trunk actually is at that
        // height, so a tree at forty degrees carries its crown out over the hollow it is falling into.
        double from=tree.height()*(tree.kind()==Thermokarst.Kind.LARCH?.45:.34);
        int layer=0;
        for(double along=from;along<=tree.height()+1;along+=1,layer++) {
            int cy=base+(int)Math.floor(rise*along);
            var cells=tree.crown(along,from,layer,cy,karst);
            // A layer of one leaf is the axis's own cell, and where the trunk crosses that height a column over -- a
            // diagonal away -- that one leaf would touch its tree only at an edge. It is laid only against a log.
            if(cells.size()==1&&!besideLog(store,cells.getFirst()[0],cy,cells.getFirst()[1])) continue;
            for(int[] cell:cells) {
                int wx=cell[0],wz=cell[1];
                if(wx<minX||wx>minX+15||wz<minZ||wz>minZ+15||cy>=maxY-2) continue;
                var old=store.get(wx,cy,wz);
                if(!old.isAir()&&!old.canBeReplaced()) continue;
                store.set(wx,cy,wz,leaves());written++;
            }
        }
        return written;
    }
    /** Whether a log touches a block face to face. */
    private static boolean besideLog(Store store,int x,int y,int z) {
        return store.get(x+1,y,z).is(Blocks.SPRUCE_LOG)||store.get(x-1,y,z).is(Blocks.SPRUCE_LOG)
                ||store.get(x,y,z+1).is(Blocks.SPRUCE_LOG)||store.get(x,y,z-1).is(Blocks.SPRUCE_LOG)
                ||store.get(x,y-1,z).is(Blocks.SPRUCE_LOG)||store.get(x,y+1,z).is(Blocks.SPRUCE_LOG)
                ||store.get(x,y,z).is(Blocks.SPRUCE_LOG);
    }
    /** Soil and loose ground the thaw turns over. */
    static boolean loose(BlockState state) {
        return StoneForestBlocks.soil(state)||state.is(Blocks.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.MUD)
                ||state.is(Blocks.CLAY)||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.SNOW)
                ||state.is(WorldgenContent.FROZEN_PEAT)||state.is(WorldgenContent.GREY_MUD)||state.is(WorldgenContent.DIRTY_ICE);
    }
}
