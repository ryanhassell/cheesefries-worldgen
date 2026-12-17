package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R296, R225. Shell-sand path: crushed shell laid and trodden down, the pale hard path of a shell midden and of every
 *  coastal track surfaced with what the beach gave. Nothing vanilla is it -- sand is loose and falls, a dirt path is dark,
 *  and calcite is a crystal -- so it is a block of its own, laid a texel under the ground round it as a dirt path is, so a
 *  path reads as a path from along it rather than as a stripe of pale blocks.
 *
 *  It does not fall, it takes a shovel, and nothing turns it back into anything: it is made, not found. */
public final class ShellSandPathBlock extends Block {
    private static final VoxelShape SHAPE=Block.column(16,0,15);
    public ShellSandPathBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected VoxelShape getBlockSupportShape(BlockState state,BlockGetter level,BlockPos pos) {return net.minecraft.world.phys.shapes.Shapes.block();}
    @Override protected boolean useShapeForLightOcclusion(BlockState state) {return true;}
}
