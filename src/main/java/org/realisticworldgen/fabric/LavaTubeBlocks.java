package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.LavaTubes;

/** R211. The blocks of a lava tube: {@link LavaTubes#codes} translated into block states over any block store, so the generator
 *  lays a chunk's tubes and a test lays them in memory by the same code. A chunk reads only its own precomputed codes.
 *
 *  Every material is the tube's own and vanilla's (R225): basalt for the flow it runs in and for ropes of pahoehoe laid across
 *  its floor, smooth basalt for the floor and benches the last lava froze flat, blackstone for the black glaze that coats its
 *  walls and roof in patches, basalt, blackstone and tuff for the breakdown under a skylight and in a sump, magma where a young
 *  vent's floor is still cracked hot, and moss, fern and hanging roots where daylight and rain come in; the lavacicle is the
 *  one new block. VO-21: an ACTIVE tube's ponds are vanilla lava sources at one level in a trench of smooth basalt, walled on
 *  every side ({@code CHANNEL}), so the stream lights the tube itself and never spreads; no glaze block, no mod lava block. */
final class LavaTubeBlocks {
    private LavaTubeBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** Lays every tube block of the chunk whose north-west block is (minX, minZ), between minY and maxY: the rock and rubble
     *  first, then what hangs from, stands on or grows in it, each only where its support was laid. The bore's air; round it
     *  the lining and floor, left open where a noise cave's air meets them (the way in); and beyond them fluid and loose
     *  ground turned to basalt. Returns blocks written. */
    static long carve(LavaTubes tubes,long planet,int minX,int minZ,int minY,int maxY,Store store) {
        var codes=tubes.codes(minX,minZ);
        if(codes.empty()) return 0;
        long written=0;
        int y0=Math.max(minY,codes.minY),y1=Math.min(maxY,codes.maxY);
        for(int pass=0;pass<2;pass++)
            for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) for(int y=y0;y<=y1;y++) {
                var code=codes.at(x,y,z);
                if(code==LavaTubes.Block.KEEP) continue;
                boolean decoration=code==LavaTubes.Block.LAVACICLE_DOWN||code==LavaTubes.Block.LAVACICLE_UP||code==LavaTubes.Block.FERN||code==LavaTubes.Block.ROOTS;
                if(decoration!=(pass==1)) continue;
                var old=store.get(x,y,z);
                BlockState laid=switch(code) {
                    case SHELL -> !old.getFluidState().isEmpty()||old.is(BlockTags.BASE_STONE_OVERWORLD)||old.getBlock() instanceof FallingBlock?basalt(Direction.Axis.Y):null;
                    case LINING -> old.isAir()?null:LavaTubes.glaze(planet,x,y,z)?Blocks.BLACKSTONE.defaultBlockState():basalt(Direction.Axis.Y);
                    case FLOOR,BENCH -> old.isAir()?null:Blocks.SMOOTH_BASALT.defaultBlockState();
                    case ROPE_X -> old.isAir()?null:basalt(Direction.Axis.X);
                    case ROPE_Z -> old.isAir()?null:basalt(Direction.Axis.Z);
                    case MAGMA -> old.isAir()?null:Blocks.MAGMA_BLOCK.defaultBlockState();
                    // VO-21. The rock round a lava source is laid whatever was there (a noise cave's air included), so vanilla's
                    // spread never finds a free cell beside the stream; the source itself is vanilla lava, light 15.
                    case CHANNEL -> Blocks.SMOOTH_BASALT.defaultBlockState();
                    case LAVA -> Blocks.LAVA.defaultBlockState();
                    case RUBBLE -> rubble(LavaTubes.rubble(planet,x,y,z));
                    case MOSS -> Blocks.MOSS_BLOCK.defaultBlockState();
                    case AIR -> old.isAir()?null:Blocks.AIR.defaultBlockState();
                    case LAVACICLE_DOWN -> solid(store.get(x,y+1,z))?WorldgenContent.LAVACICLE.defaultBlockState().setValue(LavacicleBlock.TIP,Direction.DOWN):air(old);
                    case LAVACICLE_UP -> solid(store.get(x,y-1,z))?WorldgenContent.LAVACICLE.defaultBlockState().setValue(LavacicleBlock.TIP,Direction.UP):air(old);
                    case FERN -> store.get(x,y-1,z).is(Blocks.MOSS_BLOCK)?Blocks.FERN.defaultBlockState():air(old);
                    case ROOTS -> solid(store.get(x,y+1,z))?SpeleoContent.HANGING_ROOT.defaultBlockState():air(old);
                    default -> null;
                };
                if(laid!=null&&laid!=old) {store.set(x,y,z,laid);written++;}
            }
        return written;
    }
    private static BlockState air(BlockState old) {return old.isAir()?null:Blocks.AIR.defaultBlockState();}
    /** A block a drip can hang from or stand on: rock, not air, fluid or another drip. */
    static boolean solid(BlockState state) {
        return !state.isAir()&&state.getFluidState().isEmpty()&&!(state.getBlock() instanceof LavacicleBlock)&&!state.is(Blocks.HANGING_ROOTS)&&!state.is(SpeleoContent.HANGING_ROOT)&&!state.is(Blocks.FERN);
    }
    static BlockState basalt(Direction.Axis axis) {return Blocks.BASALT.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis);}
    static BlockState rubble(int kind) {
        return switch(kind) {
            case 0 -> basalt(Direction.Axis.X);
            case 1 -> basalt(Direction.Axis.Y);
            case 2 -> basalt(Direction.Axis.Z);
            case 3 -> Blocks.BLACKSTONE.defaultBlockState();
            default -> Blocks.TUFF.defaultBlockState();
        };
    }
}
