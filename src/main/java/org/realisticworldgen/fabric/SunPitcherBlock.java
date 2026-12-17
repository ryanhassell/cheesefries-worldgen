package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R381. The sun pitcher ({@code Heliamphora}): the carnivorous funnel of the tepui summits, standing in the wet seams of
 *  the clefts and round the rain pools. Vanilla has no carnivorous plant at all, so nothing stands in for it (R225).
 *
 *  It stands only on what a tepui summit is made of and on the peat a cleft has collected -- a pitcher plant is a plant of
 *  wet, bare, nutrient-poor rock, which is the whole reason it eats insects. */
public final class SunPitcherBlock extends VegetationBlock {
    /** Narrow and tall: three funnels standing off one root. */
    private static final VoxelShape SHAPE=Block.column(10.0,0.0,13.0);
    public SunPitcherBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return state.is(TepuiContent.QUARTZITE)||state.is(TepuiContent.CRUSTED_QUARTZITE)
                ||state.is(WorldgenContent.PEAT)||state.is(net.minecraft.world.level.block.Blocks.MOSS_BLOCK);
    }
}
