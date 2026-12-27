package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;

/** A stationary brass wind instrument. Only placement, use and staggered scheduled ticks sample the sky. */
public final class AnemometerBlock extends Block {
    private static final String KEY = "block.realistic_worldgen.anemometer.";

    public AnemometerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(POWER, 0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWER);
    }

    @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }

    @Override protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction direction) {
        return state.getValue(POWER);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (!(context.getLevel() instanceof ServerLevel server)) return defaultBlockState();
        return defaultBlockState().setValue(POWER, read(server, context.getClickedPos(), false).signal());
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (level instanceof ServerLevel server && !oldState.is(this))
            server.scheduleTick(pos, this, ThermometerBlock.initialDelay(pos));
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!level.isLoaded(pos) || !level.getBlockState(pos).is(this)) return;
        refresh(level, pos, false);
        ThermometerBlock.finishTick(level, pos, state);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                         BlockHitResult hit) {
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        if (!server.isLoaded(pos)) return InteractionResult.PASS;
        var reading = refresh(server, pos, StormGameRules.stormWarnings(server.getServer()));
        player.sendOverlayMessage(switch (reading.status()) {
            case UNAVAILABLE -> Component.translatable(KEY + "unavailable");
            case STALE -> Component.translatable(KEY + "stale");
            case LIVE -> {
                var direction = Component.translatable(KEY + reading.heading());
                if (reading.stormNearing()) yield Component.translatableWithFallback(KEY + "nearing",
                        "%s m/s %s · Gust %s · Signal %s · Storm nearing",
                        reading.windText(), direction, reading.peakText(), reading.signal());
                yield reading.freezingRain()
                        ? Component.translatableWithFallback(KEY + "freezing_rain",
                                "Freezing rain · %s m/s %s · Gust %s · Signal %s",
                                reading.windText(), direction, reading.peakText(), reading.signal())
                        : Component.translatable(KEY + "reading", reading.windText(), direction,
                                reading.peakText(), reading.signal());
            }
        });
        return InteractionResult.SUCCESS_SERVER;
    }

    private AnemometerReading refresh(ServerLevel level, BlockPos pos, boolean warnings) {
        var reading = read(level, pos, warnings);
        var current = level.getBlockState(pos);
        if (current.is(this) && current.getValue(POWER) != reading.signal()
                && level.setBlock(pos, current.setValue(POWER, reading.signal()), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE))
            ThermometerBlock.notifyComparators(level, pos, this);
        return reading;
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        if (state.getValue(POWER) > 0 && !level.getBlockState(pos).is(this)) ThermometerBlock.notifyComparators(level, pos, this);
    }

    private static AnemometerReading read(ServerLevel level, BlockPos pos, boolean warnings) {
        if (!level.isLoaded(pos) || !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return AnemometerReading.UNAVAILABLE;
        var clock = WeatherClockService.observe(level);
        // Sample at the instrument elevation. No adjacent heightmap or sky scans.
        return AnemometerReading.read(AtmosphereService.snapshot(level), clock.targetWeatherTick(), clock.pendingTicks(),
                pair -> pair.sample(pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5, pos.getY(),
                        AtmosphereWeatherAdapter.surface(generator.model())), warnings, pos.getX() + .5, pos.getZ() + .5);
    }
}
