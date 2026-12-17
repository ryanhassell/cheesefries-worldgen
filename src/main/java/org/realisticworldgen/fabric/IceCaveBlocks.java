package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.IceCaves;
import org.realisticworldgen.planet.Noise;

/** R210. The blocks of an ice cave: {@link IceCaves.Cave#code} translated into block states over any block store, so the
 *  generator lays a cave in a chunk and a test lays it in memory by the same code. A chunk reads only the cave's precomputed
 *  codes over the part of its box the chunk holds.
 *
 *  Vanilla ice where vanilla ice is honest (R225): clear {@code ice} for the pond's surface, the glaze over the floor, frozen
 *  falls and the cores of stalagmites and columns; {@code packed_ice} for the pond's body and the milky skins; {@code blue_ice}
 *  for the pond's oldest, deepest ice; {@code snow_block} and snow layers where winter snow blew down the entrance. The two
 *  things vanilla has no block for are this mod's: {@link IcicleBlock} and {@link HoarFrostBlock}. */
final class IceCaveBlocks {
    private IceCaveBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** The host rock at a block, chosen by the caller from the region's stratigraphy. */
    interface Rock {
        BlockState at(int x,int y,int z);
    }
    private static final Direction[] FACES={Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};

    /** Lays every cave reaching the sixteen columns at (minX, minZ): the cave's air; round it, fluid turned to rock and stone
     *  repainted as the host rock, a noise cave's air left open; rock behind everything laid against it; and the ice, snow,
     *  icicles and frost. Returns blocks written. */
    static long carve(IceCaves caves,long seed,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        long written=0;
        for(var cave:caves.in(minX,minZ)) {
            var volume=cave.volume();
            int x0=Math.max(minX,cave.minX),x1=Math.min(minX+15,cave.maxX),z0=Math.max(minZ,cave.minZ),z1=Math.min(minZ+15,cave.maxZ);
            int y0=Math.max(minY,cave.minY),y1=Math.min(maxY,cave.maxY);
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) for(int y=y0;y<=y1;y++) {
                var code=volume.code(x,y,z);
                if(code==IceCaves.Block.KEEP) continue;
                var old=store.get(x,y,z);
                BlockState laid=switch(code) {
                    case AIR -> old.isAir()?null:Blocks.AIR.defaultBlockState();
                    case SHELL -> !old.getFluidState().isEmpty()||old.is(BlockTags.BASE_STONE_OVERWORLD)?rock.at(x,y,z):null;
                    case ROCK -> rock.at(x,y,z);
                    case FROST -> frost(volume,x,y,z);
                    default -> taper(state(code,seed,x,y,z),code,volume.code(x,y-1,z),volume.code(x,y+1,z));
                };
                if(laid!=null&&laid!=old) {store.set(x,y,z,laid);written++;}
            }
        }
        return written;
    }
    /** The block state for an ice, snow or icicle code. */
    static BlockState state(IceCaves.Block code,long seed,int x,int y,int z) {
        return switch(code) {
            case ICE -> Blocks.ICE.defaultBlockState();
            case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
            case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
            case SNOW_BLOCK -> Blocks.SNOW_BLOCK.defaultBlockState();
            // A drift's top, two to four layers deep, the depth varying block to block as blown snow lies.
            case SNOW -> Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS,2+(int)Math.floor(3*Noise.unit(Noise.mix(seed^0x5A0L^((long)x*0x9E3779B97F4A7C15L)^((long)y*0xC2B2AE3D27D4EB4FL)^((long)z*0x632BE59BD9B4E019L)))));
            case ICICLE_DOWN_TIP -> icicle(Direction.DOWN,SpeleothemThickness.TIP);
            case ICICLE_DOWN_MIDDLE -> icicle(Direction.DOWN,SpeleothemThickness.MIDDLE);
            case ICICLE_DOWN_BASE -> icicle(Direction.DOWN,SpeleothemThickness.BASE);
            case ICICLE_UP_TIP -> icicle(Direction.UP,SpeleothemThickness.TIP);
            case ICICLE_UP_MIDDLE -> icicle(Direction.UP,SpeleothemThickness.MIDDLE);
            case ICICLE_UP_BASE -> icicle(Direction.UP,SpeleothemThickness.BASE);
            default -> null;
        };
    }
    static BlockState icicle(Direction pointing,SpeleothemThickness thickness) {return WorldgenContent.ICICLE.segment(pointing,thickness);}
    /** The segment next to an icicle's point is its FRUSTUM, the taper, in 26.3's speleothem: the cave's rule names a root,
     *  a shaft and a point, and the one segment before the point -- the root of a two-block icicle, the last shaft block
     *  of a longer one -- is laid as the taper, which is what the block would settle to at its first update anyway. */
    static BlockState taper(BlockState laid,IceCaves.Block code,IceCaves.Block below,IceCaves.Block above) {
        boolean down=code==IceCaves.Block.ICICLE_DOWN_MIDDLE||code==IceCaves.Block.ICICLE_DOWN_BASE;
        boolean up=code==IceCaves.Block.ICICLE_UP_MIDDLE||code==IceCaves.Block.ICICLE_UP_BASE;
        if(down&&below==IceCaves.Block.ICICLE_DOWN_TIP) return icicle(Direction.DOWN,SpeleothemThickness.FRUSTUM);
        if(up&&above==IceCaves.Block.ICICLE_UP_TIP) return icicle(Direction.UP,SpeleothemThickness.FRUSTUM);
        return laid;
    }
    /** Hoar frost on every face of this block the cave laid rock behind: the roof over it and the walls beside it. */
    static BlockState frost(IceCaves.Volume volume,int x,int y,int z) {
        BlockState state=WorldgenContent.HOAR_FROST.defaultBlockState();boolean any=false;
        for(var face:FACES) {
            if(volume.code(x+face.getStepX(),y+face.getStepY(),z+face.getStepZ())!=IceCaves.Block.ROCK) continue;
            state=state.setValue(MultifaceBlock.getFaceProperty(face),true);any=true;
        }
        return any?state:null;
    }
}
