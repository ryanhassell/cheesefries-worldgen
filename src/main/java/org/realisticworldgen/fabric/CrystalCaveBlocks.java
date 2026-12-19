package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.CrystalCaves;

/** R209. The blocks of a crystal chamber: {@link CrystalCaves.Chamber#code} translated into block states over any block store,
 *  so the generator lays a chamber in a chunk and a test lays it in memory by the same code. A chunk reads only the
 *  chamber's precomputed codes over the part of its box the chunk holds. */
final class CrystalCaveBlocks {
    private CrystalCaveBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** The exact host rock at a block, chosen by the caller from the integer lithology profile. */
    interface Rock {
        BlockState at(int x,int y,int z);
    }

    /** Lays every chamber reaching the sixteen columns at (minX, minZ): the chamber's air; selenite along each crystal's axis;
     *  clusters facing out of their rock; the host rock under every cluster; and round the chamber, fluid turned to rock and
     *  stone repainted as the exact native host rock, while a noise cave's air is left open. The chamber's regional
     *  evaporite proxy does not override the integer lithology profile. Returns blocks written. */
    static long carve(CrystalCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        long written=0;
        for(var chamber:caves.in(minX,minZ)) {
            int x0=Math.max(minX,chamber.minX),x1=Math.min(minX+15,chamber.maxX),z0=Math.max(minZ,chamber.minZ),z1=Math.min(minZ+15,chamber.maxZ);
            int y0=Math.max(minY,chamber.minY),y1=Math.min(maxY,chamber.maxY);
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) for(int y=y0;y<=y1;y++) {
                var code=chamber.code(x,y,z);
                if(code==CrystalCaves.Block.KEEP) continue;
                var old=store.get(x,y,z);
                BlockState laid=switch(code) {
                    case AIR -> old.isAir()?null:Blocks.AIR.defaultBlockState();
                    case SHELL -> !old.getFluidState().isEmpty()||old.is(BlockTags.BASE_STONE_OVERWORLD)?host(chamber,rock,x,y,z):null;
                    case ROCK -> host(chamber,rock,x,y,z);
                    case SELENITE_X,SELENITE_Y,SELENITE_Z -> selenite(code);
                    default -> {
                        var bloom=cluster(code);
                        // A few wall clusters grow as fibrous flowers. Reuse the chamber's
                        // reserved rock supports, keeping the passage and crystal axes intact.
                        var facing=bloom.getValue(SeleniteClusterBlock.FACING);
                        if(facing.getAxis().isHorizontal()&&org.realisticworldgen.planet.Noise.unit(
                                chamber.seed^x*0x9E3779B97F4A7C15L^y*0xC2B2AE3D27D4EB4FL^z*0x165667B19E3779F9L)<.125)
                            yield WorldgenContent.GYPSUM_FLOWER.defaultBlockState().setValue(GypsumFlowerBlock.FACING,facing);
                        yield bloom;
                    }
                };
                if(laid!=null&&laid!=old) {store.set(x,y,z,laid);written++;}
            }
        }
        return written;
    }
    /** The native host at a block of a chamber's shell, from the caller's exact integer lithology profile. */
    static BlockState host(CrystalCaves.Chamber chamber,Rock rock,int x,int y,int z) {
        return rock.at(x,y,z);
    }
    /** Selenite along a crystal's axis. */
    static BlockState selenite(CrystalCaves.Block code) {
        var axis=switch(code) {case SELENITE_X -> Direction.Axis.X;case SELENITE_Z -> Direction.Axis.Z;default -> Direction.Axis.Y;};
        return WorldgenContent.SELENITE.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis);
    }
    /** A cluster facing out of the rock it grew on. */
    static BlockState cluster(CrystalCaves.Block code) {
        var facing=switch(code) {
            case CLUSTER_DOWN -> Direction.DOWN;case CLUSTER_NORTH -> Direction.NORTH;case CLUSTER_SOUTH -> Direction.SOUTH;
            case CLUSTER_WEST -> Direction.WEST;case CLUSTER_EAST -> Direction.EAST;default -> Direction.UP;
        };
        return WorldgenContent.SELENITE_CLUSTER.defaultBlockState().setValue(SeleniteClusterBlock.FACING,facing);
    }
}
