package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.BlockColumn;

/** Vanilla's frozen ocean extension works down from the sky. It treats sea level
 *  as air and only replaces water strictly below it. On a planet the top source
 *  is at sea level, leaving a horizontal water seam through the entire berg.
 *  Join only two fresh packed-ice writes over deep water. Keep the original
 *  noise, heights, random cavities and shallow shore without shifting the column. */
abstract class FrozenOceanColumn implements BlockColumn {
    private final int sea;
    private final boolean atSea;
    private boolean cap;

    FrozenOceanColumn(int sea,int top) {
        this.sea=sea;
        atSea=top==sea;
    }

    abstract void place(int y,BlockState state);

    @Override public final void setBlock(int y,BlockState state) {
        if(atSea&&y==sea+1) cap=state.is(Blocks.PACKED_ICE);
        // The extension visits the keel next. Require four untouched sources
        // before the first keel write, keeping shallow shores and flow intact.
        if(cap&&y==sea-1&&state.is(Blocks.PACKED_ICE)
                &&getBlock(sea)==Blocks.WATER.defaultBlockState()
                &&getBlock(sea-1)==Blocks.WATER.defaultBlockState()
                &&getBlock(sea-2)==Blocks.WATER.defaultBlockState()
                &&getBlock(sea-3)==Blocks.WATER.defaultBlockState()) place(sea,state);
        place(y,state);
    }
}
