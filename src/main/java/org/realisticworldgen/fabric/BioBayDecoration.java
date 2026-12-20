package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.BioBays;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SubBiomes;

/** R212. Mangrove oysters on the prop roots and trunks of the mangroves round a bioluminescent bay, where they stand in its water:
 *  at the waterline most, a little less a block and two under it, and a few in the splash zone just over the
 *  water, only above a crust at the waterline on the same root. In clusters, where a patch field a few blocks across says so,
 *  and never on anything but a mangrove's own wood.
 *
 *  The roots are vanilla's: the mangrove tree feature lays them during the chunk's vegetal decoration, and a tree whose trunk
 *  stands in a neighbouring chunk reaches into this one after this chunk's own features have run. So this pass reads every
 *  column of the chunk and {@link #MARGIN} blocks round it, which is further than a mangrove's roots and trunk reach from the
 *  trunk's column, and writes there (inside the three by three chunks the engine lets decoration write). Each oyster face is
 *  decided by the block it would crust and a roll at its own position, never by the order the pass meets it in, and a root
 *  laid later over an oyster replaces it (the block is in #replaceable_by_trees, as glow lichen is), so whichever chunk
 *  decorates last lays the same oysters as any other order would. */
final class BioBayDecoration {
    private BioBayDecoration() {}
    /** Blocks round the chunk read and written. */
    static final int MARGIN=12;
    /** Chance a face of mangrove wood in the water carries oysters, in a cluster, by depth under the surface block: the
     *  waterline, one and two under it, and the splash zone above. */
    static final double WATERLINE=.8,UNDER_ONE=.5,UNDER_TWO=.22,SPLASH=.4;
    private static final Direction[] SIDES={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};

    static int place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        var bays=BioBays.of(model);
        int minX=chunk.getPos().getMinBlockX()-MARGIN,minZ=chunk.getPos().getMinBlockZ()-MARGIN,span=16+2*MARGIN;
        int sea=model.config.seaLevel(),placed=0;
        var pos=new BlockPos.MutableBlockPos();
        for(int z=minZ;z<minZ+span;z++) for(int x=minX;x<minX+span;x++) {
            if(!bays.oysterShore(x,z)) continue;
            // From the deepest row up, so the splash zone sees the waterline's crust below it.
            for(int y=sea-2;y<=sea+1;y++) {
                var state=crust(level,model.seed,pos.set(x,y,z),sea);
                if(state!=null) {level.setBlock(pos,state,2);placed++;}
            }
        }
        return placed;
    }

    /** The oysters one block would hold, or null. {@code sea} is the top water block, inclusive. */
    static BlockState crust(WorldGenLevel level,long seed,BlockPos pos,int sea) {
        return crust(level,seed,pos,sea,WorldgenContent.MANGROVE_OYSTERS);
    }

    static BlockState crust(WorldGenLevel level,long seed,BlockPos pos,int sea,MultifaceBlock oysters) {
        int depth=sea-pos.getY();
        if(depth < -1 || depth > 2) return null;
        boolean splash=depth<0;
        var here=level.getBlockState(pos);
        // A later tree from a neighbouring chunk can add a support to an already crusted cell.
        boolean existing=here.is(oysters);
        if(existing) {
            if(here.getValue(MultifaceBlock.WATERLOGGED)==splash) return null;
        } else if(splash?!here.isAir():!(here.is(Blocks.WATER)&&level.getFluidState(pos).isSourceOfType(Fluids.WATER))) return null;
        double chance=cluster(seed,pos.getX(),pos.getY(),pos.getZ())*switch(depth) {
            case -1 -> SPLASH;
            case 0 -> WATERLINE;
            case 1 -> UNDER_ONE;
            default -> UNDER_TWO;
        };
        if(chance<=0) return null;
        var below=splash?level.getBlockState(pos.below()):null;
        if(splash&&(!below.is(oysters)||!below.getValue(MultifaceBlock.WATERLOGGED))) return null;
        BlockState state=existing?here:null;
        for(var side:SIDES) {
            if(existing&&MultifaceBlock.hasFace(here,side)) continue;
            var support=pos.relative(side);
            var wood=level.getBlockState(support);
            if(!mangroveWood(wood)) continue;
            // The splash zone is only ever the top of a crust that stands in the water.
            if(splash&&!MultifaceBlock.hasFace(below,side)) continue;
            if(SubBiomes.roll(seed^((long)pos.getY()*0x9E3779B9L)^side.ordinal()*0x51ED27L,pos.getX(),pos.getZ(),0x0457E125L)>=chance) continue;
            if(!MultifaceBlock.canAttachTo(level,side,support,wood)) continue;
            if(state==null) state=oysters.defaultBlockState().setValue(MultifaceBlock.WATERLOGGED,!splash);
            state=state.setValue(MultifaceBlock.getFaceProperty(side),true);
        }
        return state==here?null:state;
    }
    /** How strongly a block lies in a cluster of oysters, 0 to 1: patches a few blocks across, drawn in three dimensions so
     *  one root is crusted over a stretch and bare over the next. */
    static double cluster(long seed,int x,int y,int z) {
        double a=SubBiomes.patch(seed,x+y*3,z-y*2,0x0457E126L,4.3),b=SubBiomes.patch(seed,z+y*5,x,0x0457E127L,6.1);
        return Math.clamp((a*.6+b*.4+.18)*2.2,0,1);
    }
    static boolean mangroveWood(BlockState state) {
        return state.is(Blocks.MANGROVE_ROOTS)||state.is(Blocks.MANGROVE_LOG)||state.is(Blocks.MANGROVE_WOOD)||state.is(Blocks.STRIPPED_MANGROVE_LOG)||state.is(Blocks.STRIPPED_MANGROVE_WOOD);
    }
}
