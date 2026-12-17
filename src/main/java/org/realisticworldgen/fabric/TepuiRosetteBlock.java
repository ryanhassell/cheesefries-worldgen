package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R381. The stiff rosette of a tepui summit ({@code Stegolepis}): a whorl of narrow strap leaves flat on bare rock, in
 *  mats over the crust. Nothing vanilla stands in for it -- every vanilla ground plant roots in soil, and the point of
 *  this one is that it roots in nothing but a film of grit on quartzite (R225).
 *
 *  It grows ONLY on what a tepui summit is made of, so it cannot be replanted on a lawn: the rosette is the plant that
 *  R381 says grows nowhere below, and letting it take on dirt would make that untrue. */
public final class TepuiRosetteBlock extends VegetationBlock {
    /** Low and wide: a rosette hugs the rock. */
    private static final VoxelShape SHAPE=Block.column(13.0,0.0,5.0);
    public TepuiRosetteBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return state.is(TepuiContent.QUARTZITE)||state.is(TepuiContent.CRUSTED_QUARTZITE);
    }
}
