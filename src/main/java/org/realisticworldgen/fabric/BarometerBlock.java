package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/** A wall dial backed by the published weather frames. Comparator queries only read block state. */
public final class BarometerBlock extends Block {
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty LEVEL = IntegerProperty.create("level", 0, BarometerReading.MAX);
    public static final BooleanProperty LIVE = BooleanProperty.create("live");
    private static final String KEY = "block.realistic_worldgen.barometer.";
    private static final Map<ServerLevel, BarometerReading.Cache> CACHES = new WeakHashMap<>();
    private static final Map<Direction, VoxelShape> SHAPES = Map.of(
            Direction.NORTH, Block.box(0, 1, 15, 16, 16, 16),
            Direction.SOUTH, Block.box(0, 1, 0, 16, 16, 1),
            Direction.WEST, Block.box(15, 1, 0, 16, 16, 16),
            Direction.EAST, Block.box(0, 1, 0, 1, 16, 16));

    public BarometerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(LEVEL, BarometerReading.MID).setValue(LIVE, false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LEVEL, LIVE);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction face = state.getValue(FACING);
        BlockPos support = pos.relative(face.getOpposite());
        return level.getBlockState(support).isFaceSturdy(level, support, face);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        if (!face.getAxis().isHorizontal()) return null;
        BlockPos pos = context.getClickedPos();
        var state = defaultBlockState().setValue(FACING, face);
        if (!state.canSurvive(context.getLevel(), pos)) return null;
        return context.getLevel() instanceof ServerLevel server ? display(state, read(server, pos)) : state;
    }

    @Override protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks,
            BlockPos pos, Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (direction == state.getValue(FACING).getOpposite() && !state.canSurvive(level, pos))
            return Blocks.AIR.defaultBlockState();
        return super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }

    @Override protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction direction) {
        return BarometerReading.signal(state.getValue(LIVE), state.getValue(LEVEL));
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (level instanceof ServerLevel server && !oldState.is(this))
            server.scheduleTick(pos, this, ThermometerBlock.initialDelay(pos));
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!level.isLoaded(pos) || !level.getBlockState(pos).is(this)) return;
        refresh(state, level, pos);
        if (level.getBlockState(pos).is(this)) level.scheduleTick(pos, this, ThermometerBlock.UPDATE_TICKS);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        if (!server.isLoaded(pos)) return InteractionResult.PASS;
        var reading = refresh(state, server, pos);
        var trend = Component.translatable(KEY + reading.trend().name().toLowerCase(Locale.ROOT));
        player.sendOverlayMessage(reading.live() ? Component.translatable(KEY + "reading", reading.formatted(), trend) : trend);
        return InteractionResult.SUCCESS_SERVER;
    }

    private static BlockState display(BlockState state, BarometerReading reading) {
        // A stalled clock leaves the needle where it was, but drops the output to zero.
        return state.setValue(LIVE, reading.live()).setValue(LEVEL, reading.live() ? reading.dial() : state.getValue(LEVEL));
    }

    private BarometerReading refresh(BlockState state, ServerLevel level, BlockPos pos) {
        var reading = read(level, pos);
        var next = display(state, reading);
        // Every change here changes the signal. No support or collision geometry changes.
        if (next != state && level.setBlock(pos, next, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE))
            notifyComparators(level, pos);
        return reading;
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        if (state.getValue(LIVE) && !level.getBlockState(pos).is(this)) notifyComparators(level, pos);
    }

    private void notifyComparators(ServerLevel level, BlockPos pos) {
        // Check both sides of a conducting support without pulling in a neighbouring chunk.
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos target = pos.relative(side);
            if (!level.isLoaded(target)) continue;
            var neighbor = level.getBlockState(target);
            if (neighbor.isRedstoneConductor(level, target)) {
                target = target.relative(side);
                if (!level.isLoaded(target)) continue;
                neighbor = level.getBlockState(target);
            }
            if (neighbor.is(Blocks.COMPARATOR)) level.neighborChanged(target, this, null);
        }
    }

    private static BarometerReading read(ServerLevel level, BlockPos pos) {
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return BarometerReading.UNAVAILABLE;
        var clock = WeatherClockService.observe(level);
        var snapshot = AtmosphereService.snapshot(level);
        int x = (pos.getX() & ~15) + 8, z = (pos.getZ() & ~15) + 8;
        var cache = CACHES.computeIfAbsent(level, ignored -> new BarometerReading.Cache());
        return cache.read(snapshot, clock.targetWeatherTick(), clock.pendingTicks(), BlockPos.asLong(x, 0, z),
                pair -> AtmosphereWeatherAdapter.nearGround(level, generator.model(), pair, x, z));
    }
}
