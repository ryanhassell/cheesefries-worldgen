package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.LimnicLakes;

/** R269. The dead ground under a limnic lake's gas: {@link LimnicLakes#dressing}'s answer turned into blocks.
 *
 *  This is the warning, and it is the whole reason the hazard is fair. A player coming down a valley sees the green
 *  stop: first the grass goes brown and thin, then the soil comes through bare, then there is nothing standing at
 *  all — and only after all of that does the ground begin to take their air. The gradient of the kill is the gradient
 *  of the danger, so the ground is telling the truth about itself from a hundred blocks away.
 *
 *  Only vanilla blocks, because R225 says to reuse one wherever it is honest and every one of these is: coarse dirt
 *  and dirt for soil whose roots have died, gravel where the fines have blown off it, and vanilla's own dry grass and
 *  dead bushes for what is left standing. Nothing here is new and nothing here needs to be.
 *
 *  Run from {@code applyBiomeDecoration} AFTER every vanilla feature, not during the surface pass, so that the
 *  flowers, grass and saplings the biome's neighbours seed across the border are killed too rather than laid on top
 *  of ground that was already dressed. A chunk no gas reaches costs one bin lookup. */
final class LimnicGasBlocks {
    private LimnicGasBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** Whether a block is cover the gas kills: anything rooted and green, and the litter under it. */
    static boolean cover(BlockState state) {
        return state.is(Blocks.SHORT_GRASS)||state.is(Blocks.TALL_GRASS)||state.is(Blocks.FERN)||state.is(Blocks.LARGE_FERN)
                ||state.is(Blocks.BUSH)||state.is(Blocks.SHORT_DRY_GRASS)||state.is(Blocks.TALL_DRY_GRASS)
                ||state.is(Blocks.DEAD_BUSH)||state.is(Blocks.LEAF_LITTER)||state.is(Blocks.MOSS_CARPET)
                ||state.is(Blocks.SWEET_BERRY_BUSH)||state.is(Blocks.SUGAR_CANE)
                ||state.getBlock() instanceof net.minecraft.world.level.block.FlowerBlock
                ||state.getBlock() instanceof net.minecraft.world.level.block.SaplingBlock
                ||state.getBlock() instanceof DoublePlantBlock;
    }
    /** The soil the dressing may work on: what the surface pass lays on dry ground. Rock, sand and the mod's own
     *  materials are left exactly as they are -- bare rock in a gas pool is already bare. */
    static boolean soil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.PODZOL)
                ||state.is(Blocks.ROOTED_DIRT)||state.is(Blocks.MOSS_BLOCK)||state.is(Blocks.MYCELIUM);
    }

    /** Dresses the sixteen columns at (minX, minZ). {@code ground} is each column's TOP BLOCK -- the topmost block that
     *  stops motion, not counting leaves -- as the chunk's own heightmap answers it, the same contract every other
     *  landform's {@code ground} has. */
    static void build(LimnicLakes gas,int minX,int minZ,java.util.function.IntBinaryOperator ground,Store store) {
        if(!gas.touches(minX,minZ)) return;
        var air=Blocks.AIR.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var dressing=gas.dressing(bx,bz);
            if(dressing.floor()==LimnicLakes.Floor.KEEP&&dressing.plant()==LimnicLakes.Plant.NONE) continue;
            // The top block itself, with nothing taken off it. The generator hands this ChunkAccess.getHeight, which
            // already answers with the topmost counted block (getFirstAvailable minus one); it is Level.getHeight that
            // adds the one back and answers with the free block over it. This used to take one off as if it had been
            // given the level's answer, so every column was dressed a block DOWN: the dirt under the grass was turned to
            // coarse dirt or gravel, the grass block stayed green on top of it, and the flower standing on the grass
            // was never reached -- so the dead ground that is R269's whole warning never showed on the surface at all.
            int top=ground.applyAsInt(bx,bz);
            var surface=store.get(bx,top,bz);
            // The surface pass may have left the top block as a plant of its own; step down onto the soil under it.
            if(cover(surface)) {store.set(bx,top,bz,air);top--;surface=store.get(bx,top,bz);}
            if(!soil(surface)) continue;
            var over=store.get(bx,top+1,bz);
            if(cover(over)) {
                // A tall plant is two blocks; take its head off as well, or it floats.
                if(store.get(bx,top+2,bz).getBlock() instanceof DoublePlantBlock) store.set(bx,top+2,bz,air);
                store.set(bx,top+1,bz,air);
                over=air;
            }
            switch(dressing.floor()) {
                case COARSE->store.set(bx,top,bz,Blocks.COARSE_DIRT.defaultBlockState());
                case DIRT->store.set(bx,top,bz,Blocks.DIRT.defaultBlockState());
                case GRAVEL->store.set(bx,top,bz,Blocks.GRAVEL.defaultBlockState());
                case KEEP->{}
            }
            if(!over.isAir()) continue;
            switch(dressing.plant()) {
                case DRY_GRASS->store.set(bx,top+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());
                case TALL_DRY_GRASS->store.set(bx,top+1,bz,Blocks.TALL_DRY_GRASS.defaultBlockState());
                case DEAD_BUSH->store.set(bx,top+1,bz,Blocks.DEAD_BUSH.defaultBlockState());
                case NONE->{}
            }
        }
    }
}
