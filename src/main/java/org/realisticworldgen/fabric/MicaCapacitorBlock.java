package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;

/** A rising rear input charges the stack. Only a discharging stack needs scheduled ticks. */
public final class MicaCapacitorBlock extends Block {
    static final IntegerProperty RATE = IntegerProperty.create("rate", 1, 3);

    MicaCapacitorBlock(Properties properties) {
        super(properties.isRedstoneConductor(Blocks::never));
        registerDefaultState(stateDefinition.any().setValue(HORIZONTAL_FACING, Direction.NORTH)
                .setValue(POWER, 0).setValue(RATE, 1));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_FACING, POWER, RATE);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection());
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(HORIZONTAL_FACING, rotation.rotate(state.getValue(HORIZONTAL_FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(HORIZONTAL_FACING)));
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected boolean shouldRedstoneWireConnectTo(BlockState state, BlockGetter level,
                                                             BlockPos pos, Direction side) {
        return side != null && side.getAxis() == state.getValue(HORIZONTAL_FACING).getAxis();
    }

    // Minecraft passes the direction from the reader to the source. The arrow points at the reader.
    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return side == state.getValue(HORIZONTAL_FACING).getOpposite() ? state.getValue(POWER) : 0;
    }

    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return getSignal(state, level, pos, side);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        if (!player.mayBuild() || !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty())
            return InteractionResult.PASS;
        if (level instanceof ServerLevel server) server.setBlock(pos, state.cycle(RATE), UPDATE_CLIENTS);
        return InteractionResult.SUCCESS;
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (!(level instanceof ServerLevel server) || old.is(this)) return;
        refresh(server, pos, false);
        // A piston can deliver an already charged stack. If refresh left it unchanged,
        // the conductor in front still needs to notify the devices beyond it.
        if (state.getValue(POWER) > 0 && server.getBlockState(pos) == state) {
            notifyOutput(server, pos, state.getValue(HORIZONTAL_FACING));
        }
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block source,
                                             Orientation orientation, boolean moved) {
        if (level instanceof ServerLevel server) refresh(server, pos, false);
    }

    @Override protected void tick(BlockState state, ServerLevel server, BlockPos pos, RandomSource random) {
        refresh(server, pos, true);
    }

    private void refresh(ServerLevel level, BlockPos pos, boolean step) {
        var state = level.getBlockState(pos);
        if (!state.is(this)) return;
        var out = state.getValue(HORIZONTAL_FACING);
        var rear = out.getOpposite();
        var input = pos.relative(rear);
        if (!level.isLoaded(input)) return;
        var source = level.getBlockState(input);
        boolean charge = source.is(Blocks.REDSTONE_WIRE) ? source.getValue(POWER) > 0 : level.hasSignal(input, rear);
        int old = state.getValue(POWER);
        int power = MicaFade.next(old, charge, step);
        if (power != old && level.setBlock(pos, state.setValue(POWER, power), UPDATE_CLIENTS)) {
            notifyOutput(level, pos, out);
        }
        if (!charge && power > 0) level.scheduleTick(pos, this, MicaFade.interval(state.getValue(RATE)));
    }

    private void notifyOutput(ServerLevel level, BlockPos pos, Direction out) {
        var front = pos.relative(out);
        if (!level.isLoaded(front)) return;
        level.neighborChanged(front, this, null);
        level.updateNeighborsAtExceptFromFacing(front, this, out.getOpposite(), null);
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        if (state.getValue(POWER) > 0) notifyOutput(level, pos, state.getValue(HORIZONTAL_FACING));
    }
}
