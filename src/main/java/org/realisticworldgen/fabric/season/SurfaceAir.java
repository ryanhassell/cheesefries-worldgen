package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.fabric.AtmosphereService;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.ThermometerReading;
import org.realisticworldgen.fabric.WeatherClockService;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.SurfaceTemperatureAnomaly;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The instant surface air temperature at a block (SEASONS 4.3, SN-12): the climate at the season tick
 * ({@link SurfaceMicroclimate#airCelsius}), the model's elevation lapse ({@link ThermometerReading#planetAirCelsius}) and
 * the live atmosphere's anomaly at the position ({@link SeasonFrameSampler}), so a thermometer, ice, frost and the bears
 * see a cold spell and not only the calendar. Without a frame, a level the atmosphere does not serve or a cube level the
 * anomaly is 0 and the answer is the climate exactly as before.
 *
 * <p>The frame sample is cached per level and model cell for {@link #CACHE_TICKS} game ticks (at most
 * {@link #MAX_CELLS} cells, the {@code SeasonalIceService} pattern), so a call is a cache lookup. Server thread.
 */
public final class SurfaceAir {
    /** Game ticks a cell's frame sample is kept. */
    public static final long CACHE_TICKS = 100;
    /** Cells cached per level. */
    public static final int MAX_CELLS = 128;

    private SurfaceAir() {}

    /** The temperature at a block: planet levels as described above, other levels vanilla's biome scale. */
    public static double celsius(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) throw new IllegalArgumentException("surface air needs a level and a position");
        if (level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator) {
            return celsius(level, pos, generator.model(), WeatherClockService.observe(level));
        }
        return ThermometerReading.vanillaAirCelsius(level.getBiome(pos).value().getBaseTemperature(), pos.getY());
    }

    /** {@link #celsius(ServerLevel, BlockPos)} on a planet level whose model and weather clock the caller already holds. */
    public static double celsius(ServerLevel level, BlockPos pos, PlanetModel model, WeatherClockService.Advance clock) {
        int cell = model.grid.cellAt(pos.getX() + .5, pos.getZ() + .5);
        double coarseAir = SurfaceMicroclimate.airCelsius(model, cell, seasonTick(level, clock));
        double elevation = ThermometerReading.elevationAboveClimate(model, cell, pos.getY());
        return compose(coarseAir, elevation, frame(level, model, cell, clock).anomalyC());
    }

    /** The pure rule: climate air at the cell, lapsed to the block's elevation above the model, plus the anomaly. */
    static double compose(double coarseAirCelsius, double elevationAboveModel, double anomalyC) {
        return SurfaceTemperatureAnomaly.withAnomaly(
                ThermometerReading.planetAirCelsius(coarseAirCelsius, elevationAboveModel), anomalyC);
    }

    /** The season tick: the calendar at the processed weather tick, or the processed weather tick before the first snapshot. */
    static long seasonTick(ServerLevel level, WeatherClockService.Advance clock) {
        Seasons.Snapshot snapshot = Seasons.snapshotOf(level);
        return snapshot != null ? snapshot.seasonTick() : clock.processedWeatherTick();
    }

    /**
     * The frame sample at a model cell (the anomaly, precipitation rate, low cloud and wind SN-7a reads), cached per level
     * for {@link #CACHE_TICKS} game ticks. {@link SeasonFrameSampler.Reading#NONE} where the atmosphere does not serve.
     */
    public static SeasonFrameSampler.Reading frame(ServerLevel level, PlanetModel model, int modelCell,
                                                   WeatherClockService.Advance clock) {
        long game = level.getGameTime(), bucket = Math.floorDiv(game, CACHE_TICKS);
        Slice slice = SLICES.computeIfAbsent(level, l -> new Slice());
        synchronized (slice) {
            if (slice.bucket != bucket) {
                slice.cells.clear();
                slice.bucket = bucket;
            }
            SeasonFrameSampler.Reading cached = slice.cells.get(modelCell);
            if (cached != null) return cached;
        }
        SeasonFrameSampler.Reading r = SeasonFrameSampler.Reading.NONE;
        if (AtmosphereWeatherAdapter.active(level)) {
            r = SeasonFrameSampler.sample(AtmosphereService.snapshot(level), AtmosphereService.staticsOf(level), modelCell,
                    clock.targetWeatherTick(), game);
        }
        synchronized (slice) {
            if (slice.bucket == bucket) slice.cells.put(modelCell, r);
        }
        return r;
    }

    private static final class Slice {
        long bucket = Long.MIN_VALUE;
        final Map<Integer, SeasonFrameSampler.Reading> cells = new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, SeasonFrameSampler.Reading> eldest) {
                return size() > MAX_CELLS;
            }
        };
    }

    private static final Map<ServerLevel, Slice> SLICES = Collections.synchronizedMap(new WeakHashMap<>());
}
