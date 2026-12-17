package org.realisticworldgen.fabric.season;

import org.realisticworldgen.fabric.AtmosphereService;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.SurfaceTemperatureAnomaly;
import org.realisticworldgen.planet.atmosphere.AtmosClimatology;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosStatics;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

/**
 * What the season code reads from the latest published atmosphere frames at one model cell (SEASONS 4.3, SN-7a): the
 * surface temperature anomaly, the precipitation rate, the low cloud cover and the grid wind. One value per atmosphere
 * cell, blended in time between the two frames that bracket the weather tick with the same pair rule the weather sampler
 * uses; there is no terrain, ring or gust work, which the season never needs.
 *
 * <p>The anomaly is the frame's surface temperature minus the atmosphere's own climatology at that cell and frame
 * ({@link AtmosClimatology#tclimS}, built from the frame's own day mean, sun and low cloud, so the day-mean byte and the
 * diurnal wave cancel and only the weather departure is left). It is computed per frame and then blended, which avoids
 * any wrap at the sun's midnight. No frame, a failed run or a cube level answer {@link Reading#NONE}: anomaly 0, calm,
 * dry, clear, so every reader falls back to the climatology.
 *
 * <p>Season-tick proof (SN-22): the climatology uses the frame's own day-mean byte, which the stepper wrote from whatever
 * tick it ran on, so the anomaly stays right when the stepper moves from the weather tick to the season tick.
 */
public final class SeasonFrameSampler {
    private SeasonFrameSampler() {}

    /** One frame's values at one atmosphere cell. NaN means the cell is outside the frame. */
    public interface FrameView {
        long tick();

        /** The sun's fraction of the day at the frame's tick, 0 to 1. */
        double sunFrac();

        double value(WeatherFrame.Field field, int atmosCell);
    }

    /**
     * The sample. {@code anomalyC} is degrees C; {@code precipMmPerTick} is ledger mm per tick (rain and snow together);
     * {@code lowCloud} is cover 0 to 1; {@code windX}, {@code windZ} are the grid wind in m/s.
     */
    public record Reading(double anomalyC, double precipMmPerTick, double lowCloud, double windX, double windZ) {
        /** No frame: no anomaly, dry, clear and calm. */
        public static final Reading NONE = new Reading(SurfaceTemperatureAnomaly.NONE, 0, 0, 0, 0);
    }

    /**
     * The pure blend of two frames at {@code tick}: weight {@code (tick - t0) / (t1 - t0)} clamped to [0, 1] (a frame pair of
     * one tick is taken whole). {@code precipFade} scales the precipitation (the stale rule). A frame that does not hold the
     * cell, or holds a non-finite value, contributes the no-frame answer for the fields it lacks.
     */
    public static Reading blend(FrameView f0, FrameView f1, double tick, double land, int atmosCell, double precipFade) {
        if (f0 == null || f1 == null) return Reading.NONE;
        double w = f1.tick() == f0.tick() ? 0 : Math.clamp((tick - f0.tick()) / (double) (f1.tick() - f0.tick()), 0, 1);
        double fade = Math.clamp(Double.isFinite(precipFade) ? precipFade : 0, 0, 1);
        return new Reading(
                SurfaceTemperatureAnomaly.anomaly(lerp(anomalyOf(f0, land, atmosCell), anomalyOf(f1, land, atmosCell), w), 0),
                fade * Math.max(0, blendField(f0, f1, WeatherFrame.Field.PRECIP, atmosCell, w)),
                Math.clamp(blendField(f0, f1, WeatherFrame.Field.CLOUD_LOW, atmosCell, w), 0, 1),
                blendField(f0, f1, WeatherFrame.Field.WIND_X, atmosCell, w),
                blendField(f0, f1, WeatherFrame.Field.WIND_Z, atmosCell, w));
    }

    /** One frame's anomaly at a cell: its surface temperature minus the climatology at that cell, 0 when anything is missing. */
    static double anomalyOf(FrameView f, double land, int atmosCell) {
        double ts = f.value(WeatherFrame.Field.T_SURF, atmosCell);
        double day = f.value(WeatherFrame.Field.T_DAY, atmosCell);
        if (!Double.isFinite(ts) || !Double.isFinite(day)) return SurfaceTemperatureAnomaly.NONE;
        double low = Math.clamp(read(f, WeatherFrame.Field.CLOUD_LOW, atmosCell), 0, 1);
        long sunTick = Math.floorMod(Math.round(f.sunFrac() * 24_000.0), 24_000L);
        double clim = AtmosClimatology.tclimS(day, land, low, sunTick);
        return SurfaceTemperatureAnomaly.anomaly(ts, clim);
    }

    private static double blendField(FrameView f0, FrameView f1, WeatherFrame.Field field, int atmosCell, double w) {
        return lerp(read(f0, field, atmosCell), read(f1, field, atmosCell), w);
    }

    private static double read(FrameView f, WeatherFrame.Field field, int atmosCell) {
        double v = f.value(field, atmosCell);
        return Double.isFinite(v) ? v : 0;
    }

    private static double lerp(double a, double b, double w) {
        return a + (b - a) * w;
    }

    /** A real frame as a view over the atmosphere cell indices of {@code grid} (a window outside the cell reads NaN). */
    public static FrameView view(WeatherFrame f, AtmosGrid grid) {
        return new FrameView() {
            @Override public long tick() {
                return f.tick();
            }
            @Override public double sunFrac() {
                return f.sunFrac();
            }
            @Override public double value(WeatherFrame.Field field, int atmosCell) {
                if (grid.faces() != 1 || atmosCell < 0 || atmosCell >= grid.count()) return Double.NaN;
                int lx = grid.x(atmosCell) - f.originX(), lz = grid.z(atmosCell) - f.originZ();
                if (lx < 0 || lz < 0 || lx >= f.cellsX() || lz >= f.cellsZ()) return Double.NaN;
                return f.value(f.index(lx, lz), field);
            }
        };
    }

    /**
     * The sample at one model cell from a level's published snapshot. {@link Reading#NONE} with no snapshot, no frames, a
     * run that fades everything (failed or paused until restart) or a cube grid; a merely paused run holds its anomaly,
     * cloud and wind and fades its precipitation. Any thread.
     */
    public static Reading sample(AtmosphereService.AtmosphereSnapshot s, AtmosStatics statics, int modelCell,
                                 long weatherTick, long gameTick) {
        if (s == null || statics == null || s.frameA() == null || s.frameB() == null || s.fadesEverything()) return Reading.NONE;
        AtmosGrid grid = statics.grid();
        if (grid.faces() != 1 || modelCell < 0 || modelCell >= statics.modelCount()) return Reading.NONE;
        int atmos = grid.atmosOfModel(modelCell);
        if (atmos < 0 || atmos >= statics.count()) return Reading.NONE;
        WeatherFrame a = s.frameA(), b = s.frameB(), ahead = s.frameAhead();
        boolean useAhead = ahead != null && ahead.sourceId() == b.sourceId() && ahead.step() > b.step();
        var sel = AtmosphereWeatherAdapter.select(a.tick(), b.tick(), useAhead ? ahead.tick() : b.tick(), useAhead, weatherTick);
        WeatherFrame f0 = sel.segment() == 0 ? a : b, f1 = sel.segment() == 0 ? b : ahead;
        double fade = 1;
        if (s.stale() && s.staleSinceGameTick() != Long.MIN_VALUE) {
            fade = AtmosphereWeatherAdapter.staleFade(gameTick - s.staleSinceGameTick());
        }
        return blend(view(f0, grid), view(f1, grid), sel.tick(), statics.landFrac(atmos), atmos, fade);
    }
}
