package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SaltCaves;

/** R213. The blocks of a salt cave: {@link SaltCaves.Cave#code} translated into block states over any block store, so the
 *  generator lays a cave in a chunk and a test lays it in memory by the same code. A chunk reads only the cave's precomputed
 *  codes over the part of its box the chunk holds.
 *
 *  The rock is the cave's bedded salt ({@link SaltCaves.Cave#host}): R249's halite, parted by vanilla clay where the parting is
 *  grey clay and by R249's gypsum where it is anhydrite, the calcium sulfate gypsum is with its water driven off. The crust,
 *  rims, flowstone and breakdown are halite; the brine is vanilla water (R225). Only the salt stalactites and the halite
 *  crystals are this mod's: {@link PointedHaliteBlock} and {@link HaliteClusterBlock}. */
final class SaltCaveBlocks {
    private SaltCaveBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** Lays every cave reaching the sixteen columns at (minX, minZ): its air and brine; round it, whatever solid or fluid the world
     *  had laid as the bedded salt, a noise cave's air left open (the way in); the rock held under the brine and behind what hangs
     *  or stands; the floor's crust, rims, flowstone and breakdown; and the stalactites, stalagmites and crystals. Returns blocks
     *  written. */
    static long carve(SaltCaves caves,int minX,int minZ,int minY,int maxY,Store store) {
        long written=0;
        for(var cave:caves.in(minX,minZ)) {
            var volume=cave.volume();
            int x0=Math.max(minX,cave.minX),x1=Math.min(minX+15,cave.maxX),z0=Math.max(minZ,cave.minZ),z1=Math.min(minZ+15,cave.maxZ);
            int y0=Math.max(minY,cave.minY),y1=Math.min(maxY,cave.maxY);
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) for(int y=y0;y<=y1;y++) {
                var code=volume.code(x,y,z);
                if(code==SaltCaves.Block.KEEP) continue;
                var old=store.get(x,y,z);
                BlockState laid=switch(code) {
                    case AIR -> old.isAir()?null:Blocks.AIR.defaultBlockState();
                    case SHELL -> old.isAir()?null:host(cave,x,y,z);
                    case ROCK -> host(cave,x,y,z);
                    default -> state(code);
                };
                if(laid!=null&&laid!=old) {store.set(x,y,z,laid);written++;}
            }
        }
        return written;
    }
    /** The bedded salt at a block: halite, or a parting of clay or anhydrite. */
    static BlockState host(SaltCaves.Cave cave,int x,int y,int z) {
        return switch(cave.host(x,y,z)) {
            case CLAY -> Blocks.CLAY.defaultBlockState();
            case ANHYDRITE -> WorldgenContent.GYPSUM.defaultBlockState();
            case HALITE -> WorldgenContent.HALITE.defaultBlockState();
        };
    }
    /** The block state for every code but the air and the beds. */
    static BlockState state(SaltCaves.Block code) {
        return switch(code) {
            case CRUST,RIM,FLOWSTONE,BREAKDOWN -> WorldgenContent.HALITE.defaultBlockState();
            case WATER -> Blocks.WATER.defaultBlockState();
            case STALACTITE_BASE -> pointed(Direction.DOWN,PointedHaliteBlock.Thickness.BASE);
            case STALACTITE_TIP -> pointed(Direction.DOWN,PointedHaliteBlock.Thickness.TIP);
            case STALAGMITE_BASE -> pointed(Direction.UP,PointedHaliteBlock.Thickness.BASE);
            case STALAGMITE_TIP -> pointed(Direction.UP,PointedHaliteBlock.Thickness.TIP);
            case CLUSTER_UP -> cluster(Direction.UP,false);
            case CLUSTER_DOWN -> cluster(Direction.DOWN,false);
            case CLUSTER_NORTH -> cluster(Direction.NORTH,false);
            case CLUSTER_SOUTH -> cluster(Direction.SOUTH,false);
            case CLUSTER_WEST -> cluster(Direction.WEST,false);
            case CLUSTER_EAST -> cluster(Direction.EAST,false);
            case CLUSTER_WET -> cluster(Direction.UP,true);
            default -> null;
        };
    }
    static BlockState pointed(Direction pointing,PointedHaliteBlock.Thickness thickness) {
        return WorldgenContent.POINTED_HALITE.defaultBlockState().setValue(PointedHaliteBlock.POINTING,pointing).setValue(PointedHaliteBlock.THICKNESS,thickness);
    }
    static BlockState cluster(Direction facing,boolean wet) {
        return WorldgenContent.HALITE_CLUSTER.defaultBlockState().setValue(HaliteClusterBlock.FACING,facing).setValue(HaliteClusterBlock.WATERLOGGED,wet);
    }
}
