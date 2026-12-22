package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;

/** Zinc and copper plates. Redstone reads only the last scheduled measurement. */
public final class GalvanicCellBlock extends Block {
    public GalvanicCellBlock(Properties properties) {
        // Emit the measured power without passing through a rear inventory or a strong input.
        super(properties.isRedstoneConductor(Blocks::never));
        registerDefaultState(stateDefinition.any().setValue(POWER, 0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWER);
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int ownSignal(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getValue(POWER);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (!(context.getLevel() instanceof ServerLevel server)) return defaultBlockState();
        var pos = context.getClickedPos();
        return ThermometerBlock.ready(server, pos) ? defaultBlockState().setValue(POWER, read(server, pos)) : defaultBlockState();
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (level instanceof ServerLevel server && !oldState.is(this))
            server.scheduleTick(pos, this, ThermometerBlock.initialDelay(pos));
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!ThermometerBlock.ready(level, pos) || !level.getBlockState(pos).is(this)) return;
        int power = read(level, pos);
        if (power != state.getValue(POWER)
                && level.setBlock(pos, state.setValue(POWER, power), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE)) {
            // Shape never changes. Wake only loaded neighbors when the signal changes.
            for (Direction side : Direction.values()) {
                BlockPos neighbor = pos.relative(side);
                if (!available(level, pos, neighbor)) continue;
                // finishTick handles facing comparators across a seam after checking their lateral inputs.
                if (!sameChunk(pos, neighbor)) {
                    var target = level.getBlockState(neighbor);
                    if (target.is(Blocks.COMPARATOR) && target.getValue(ThermometerBlock.FACING) == side.getOpposite())
                        continue;
                }
                level.neighborChanged(neighbor, this, null);
            }
        }
        ThermometerBlock.finishTick(level, pos, state);
    }

    private static boolean sameChunk(BlockPos a, BlockPos b) {
        return (a.getX() >> 4) == (b.getX() >> 4) && (a.getZ() >> 4) == (b.getZ() >> 4);
    }

    private static boolean available(ServerLevel level, BlockPos cell, BlockPos pos) {
        return sameChunk(cell, pos) ? level.isLoaded(pos) : ThermometerBlock.ready(level, pos);
    }

    private static int read(ServerLevel level, BlockPos pos) {
        return GalvanicCellReading.measure(pos, p -> available(level, pos, p), neighbor -> {
            BlockState state = level.getBlockState(neighbor);
            if (state.getBlock() instanceof SaltWaterBlock) return GalvanicCellReading.SALT;
            return state.getFluidState().is(FluidTags.WATER) ? GalvanicCellReading.WATER : GalvanicCellReading.DRY;
        }, cell -> level.getBiome(cell).is(BiomeTags.IS_OCEAN), level::isRainingAt);
    }
}
