package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** RL-37a (ROCKS-7, first half). Rock moss: the dry cushion moss that grows on the vertical faces of a boulder above the
 *  water, on the damp poleward side, laid face by face like glow lichen. {@code MultifaceBlock} is waterloggable; this
 *  block is the dry twin of {@link RiverAlgaeBlock}, so it never holds water: no fluid, and no bucket or flowing water
 *  can fill it (a flood simply washes it away like any other non-solid block). It has no collision and no light, breaks at
 *  once, and leaves nothing unless shears or silk touch lift it a face at a time. Nothing places it yet: RL-37b does. */
public final class RockMossBlock extends MultifaceBlock {
    public RockMossBlock(Properties properties) {super(properties);}

    @Override protected FluidState getFluidState(BlockState state) {return Fluids.EMPTY.defaultFluidState();}

    @Override public boolean canPlaceLiquid(LivingEntity user,BlockGetter level,BlockPos pos,BlockState state,net.minecraft.world.level.material.FluidState fluid) {
        return false;
    }

    @Override public boolean placeLiquid(LevelAccessor level,BlockPos pos,BlockState state,FluidState fluid) {return false;}
}
