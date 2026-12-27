package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.fabric.WeatherClockService;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonLocal;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * What an animal needs to know about the year where it stands (SEASONS 4.8, SN-13): the local phase and season, the instant
 * {@link SurfaceAir}, the day and week temperatures {@code tDay'} and {@code tWeek'} (the season field's cell values lapsed to
 * the animal's height, SEASONS 3.5), the cell's climate mode and its annual mean. SN-16a..c, SN-21 and SN-25 reuse it.
 *
 * <p>The cell values come from the published season field when it is ready and the cell is land; otherwise (field not ready,
 * open ocean, a service switched off) they come from the same climatology the field is built from
 * ({@link SurfaceMicroclimate#airCelsius}), the week as the mean of six samples over the last three days, the mode and the
 * annual mean from 32 daily samples (the rule of {@code SeasonField.buildStatics}). Either way the sample of one cell is kept
 * for {@link #CACHE_TICKS} game ticks per level, at most {@link #MAX_CELLS} cells, so a call is a cache lookup plus a lapse.
 * Server thread only (it reads the published field's double buffer, which is valid until the next publish).
 */
public final class FaunaClimate {
    /** Game ticks one cell's sample is kept. */
    public static final long CACHE_TICKS = 100;
    /** Cells kept per level. */
    public static final int MAX_CELLS = 256;
    /** Samples of the fallback week: six, half a day apart, back from now. */
    static final int WEEK_SAMPLES = 6;
    static final long WEEK_SAMPLE_STEP_TICKS = Year.TICKS_A_DAY / 2;

    /**
     * One animal's view of the year at one block. Temperatures are degrees C at the block's height.
     *
     * @param southern true on the far side of the equator (half a year out of step)
     * @param mode     {@link SeasonLaws#TEMPERATE}, {@link SeasonLaws#TROPICAL}, {@link SeasonLaws#ASEASONAL} or {@link SeasonLaws#POLAR}
     */
    public record Reading(float localPhase, SeasonCalendar.Season season, boolean southern, double surfaceAirC,
                          double tDay, double tWeek, byte mode, double annualMean) {
        /** True where the cell never has a winter that matters to an animal: a tropical or an aseasonal cell. */
        public boolean noWinter() {return mode == SeasonLaws.TROPICAL || mode == SeasonLaws.ASEASONAL;}
    }

    /** What is cached per cell: everything that does not depend on the block's height. */
    record CellSample(double hCell, double tDay, double tWeek, byte mode, double annualMean, double coarseAirC,
                      double anomalyC, boolean southern) {}

    private FaunaClimate() {}

    // ---------------------------------------------------------------- the pure parts

    /** The lapse of a cell value to a block height (SEASONS 3.5: {@code dT = G (hCell - y)}). */
    public static double lapse(double cellValueC, double hCell, double y) {
        return cellValueC + SeasonLocal.LAPSE_C_PER_BLOCK * (hCell - y);
    }

    /** The climate mode of a cell from its coldest and warmest daily mean (the rule of {@code SeasonField.buildStatics}). */
    public static byte modeOf(double coldestDailyMeanC, double warmestDailyMeanC) {
        if (coldestDailyMeanC >= SeasonLaws.TROPICAL_COLDEST_C) return SeasonLaws.TROPICAL;
        if (warmestDailyMeanC - coldestDailyMeanC < SeasonLaws.ASEASONAL_RANGE_C) return SeasonLaws.ASEASONAL;
        if (warmestDailyMeanC < SeasonLaws.POLAR_WARMEST_C) return SeasonLaws.POLAR;
        return SeasonLaws.TEMPERATE;
    }

    /** The cache bucket of a game tick: a sample is valid inside one bucket. */
    static long bucketOf(long gameTick) {return Math.floorDiv(gameTick, CACHE_TICKS);}

    /** Puts a cell sample together with a block's height, a position's season tick and the hemisphere's phase. */
    static Reading reading(CellSample c, long seasonTick, double y) {
        float phase = Seasons.localSeason(seasonTick, c.southern());
        return new Reading(phase, SeasonCalendar.Season.ofPhase(phase), c.southern(),
                SurfaceAir.compose(c.coarseAirC(), y - c.hCell(), c.anomalyC()),
                lapse(c.tDay(), c.hCell(), y), lapse(c.tWeek(), c.hCell(), y), c.mode(), c.annualMean());
    }

    // ---------------------------------------------------------------- the server read

    /**
     * The year where a block is. On a level without a planet behind it nothing seasonal is known: the reading is ASEASONAL
     * at the vanilla biome's temperature, so no animal hibernates or migrates there.
     */
    public static Reading at(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) throw new IllegalArgumentException("fauna climate needs a level and a position");
        PlanetModel model = MobSpawns.planet(level);
        long seasonTick = Seasons.tick(level);
        if (model == null) {
            double air = org.realisticworldgen.fabric.ThermometerReading.vanillaAirCelsius(
                    level.getBiome(pos).value().getBaseTemperature(), pos.getY());
            float phase = Year.phase(seasonTick);
            return new Reading(phase, SeasonCalendar.Season.ofPhase(phase), false, air, air, air, SeasonLaws.ASEASONAL, air);
        }
        int cell = model.grid.cellAt(pos.getX() + .5, pos.getZ() + .5);
        return reading(sample(level, model, cell, seasonTick), seasonTick, pos.getY());
    }

    private static CellSample sample(ServerLevel level, PlanetModel model, int cell, long seasonTick) {
        long bucket = bucketOf(level.getGameTime());
        Slice slice = SLICES.computeIfAbsent(level, l -> new Slice());
        synchronized (slice) {
            if (slice.bucket != bucket) {
                slice.cells.clear();
                slice.bucket = bucket;
            }
            CellSample cached = slice.cells.get(cell);
            if (cached != null) return cached;
        }
        CellSample built = build(level, model, cell, seasonTick, slice);
        synchronized (slice) {
            if (slice.bucket == bucket) slice.cells.put(cell, built);
        }
        return built;
    }

    private static CellSample build(ServerLevel level, PlanetModel model, int cell, long seasonTick, Slice slice) {
        var clock = WeatherClockService.observe(level);
        double coarse = SurfaceMicroclimate.airCelsius(model, cell, seasonTick);
        double anomaly = SurfaceAir.frame(level, model, cell, clock).anomalyC();
        boolean southern = model.grid.latitude(cell) < 0;
        double hCell = model.height(cell);
        var published = SeasonService.ready(level) ? SeasonService.published(level) : null;
        int li = landIndex(published, cell);
        if (li >= 0) {
            var f = published.field();
            return new CellSample(hCell, f.tDay(li), f.tWeek(li), f.mode(li), f.annualMean(li), coarse, anomaly, southern);
        }
        double week = fallbackWeek(model, cell, seasonTick);
        double[] stat = statics(model, cell, slice);
        return new CellSample(hCell, coarse, week, (byte) stat[0], stat[1], coarse, anomaly, southern);
    }

    private static int landIndex(SeasonService.Published published, int cell) {
        if (published == null || published.landIndexOfCell() == null || cell >= published.landIndexOfCell().length) return -1;
        int li = published.landIndexOfCell()[cell];
        var f = published.field();
        return li >= 0 && f != null && li < f.size() && Double.isFinite(f.tWeek(li)) && Double.isFinite(f.tDay(li)) ? li : -1;
    }

    private static double fallbackWeek(PlanetModel model, int cell, long seasonTick) {
        double week = 0;
        for (int k = 0; k < WEEK_SAMPLES; k++) {
            week += SurfaceMicroclimate.airCelsius(model, cell, Math.floorMod(seasonTick - k * WEEK_SAMPLE_STEP_TICKS, Year.TICKS));
        }
        return week / WEEK_SAMPLES;
    }

    /** For the frog gates, where a decision can permanently remove an animal. A field can become
     *  ready or advance inside one cache bucket. Read just the week, without caching either buffer. */
    static double currentWeek(PlanetModel model, BlockPos pos, long seasonTick, SeasonService.Published published) {
        int cell = model.grid.cellAt(pos.getX() + .5, pos.getZ() + .5);
        int li = landIndex(published, cell);
        double week = li >= 0 ? published.field().tWeek(li) : fallbackWeek(model, cell, seasonTick);
        return lapse(week, model.height(cell), pos.getY());
    }

    /** The mode and the annual mean of a cell from 32 daily samples, kept per level (they never change). */
    private static double[] statics(PlanetModel model, int cell, Slice slice) {
        synchronized (slice) {
            double[] known = slice.statics.get(cell);
            if (known != null) return known;
        }
        double[] made = computeStatics(model, cell);
        synchronized (slice) {
            slice.statics.put(cell, made);
        }
        return made;
    }

    /** The mode and the annual mean of a cell from 32 daily samples of the climatology alone: pure, no level. */
    static double[] computeStatics(PlanetModel model, int cell) {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum = 0;
        for (int d = 0; d < Year.DAYS; d++) {
            double t = SurfaceMicroclimate.airCelsius(model, cell, d * Year.TICKS_A_DAY + Year.TICKS_A_DAY / 2);
            min = Math.min(min, t);
            max = Math.max(max, t);
            sum += t;
        }
        return new double[]{modeOf(min, max), sum / Year.DAYS};
    }

    // ---------------------------------------------------------------- the worldgen read (BD-11)

    /**
     * The year where a block is, read from the planet model and a season tick ALONE (BEAR-DENS 5.4a). {@link #at} is server-thread only (it reads
     * the level's weather clock and saved data, the published season field and a per-level cache), so a chunk generator on a worldgen worker must
     * not call it. This is the same climatology fallback {@link #at} uses when the season field is not ready (the week from six samples, the mode
     * and the annual mean from 32 daily samples) without the weather anomaly, and it keeps nothing: pure, deterministic, thread-safe.
     */
    public static Reading atModel(PlanetModel model, long seasonTick, BlockPos pos) {
        if (model == null || pos == null) throw new IllegalArgumentException("fauna climate needs a model and a position");
        int cell = model.grid.cellAt(pos.getX() + .5, pos.getZ() + .5);
        double coarse = SurfaceMicroclimate.airCelsius(model, cell, seasonTick);
        double week = fallbackWeek(model, cell, seasonTick);
        double[] stat = computeStatics(model, cell);
        boolean southern = model.grid.latitude(cell) < 0;
        return reading(new CellSample(model.height(cell), coarse, week, (byte) stat[0], stat[1], coarse, 0.0, southern), seasonTick, pos.getY());
    }

    /** Cells whose coldest daily mean is kept per level. */
    static final int COLDEST_CELLS = 512;

    /** The coldest daily mean of the cell, lapsed to the block's height; 32 samples, kept per level. Moved here from
     *  {@code RabbitCoats} (SF2-6) so the rabbit, the ptarmigan and the snow monkeys read one cache; the rabbit is unchanged. */
    public static double coldestDailyMean(ServerLevel level, PlanetModel model, BlockPos pos) {
        int cell = model.grid.cellAt(pos.getX() + .5, pos.getZ() + .5);
        Map<Integer, Double> known = COLDEST.computeIfAbsent(level, l -> new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, Double> eldest) {return size() > COLDEST_CELLS;}
        });
        double cold;
        synchronized (known) {
            Double d = known.get(cell);
            cold = d == null ? Double.NaN : d;
        }
        if (Double.isNaN(cold)) {
            cold = Double.POSITIVE_INFINITY;
            for (int d = 0; d < Year.DAYS; d++) {
                cold = Math.min(cold, SurfaceMicroclimate.airCelsius(model, cell, d * Year.TICKS_A_DAY + Year.TICKS_A_DAY / 2));
            }
            synchronized (known) {
                known.put(cell, cold);
            }
        }
        return lapse(cold, model.height(cell), pos.getY());
    }

    // ---------------------------------------------------------------- the site's own summer (PF-MARMOT-WAKE)

    /** Weeks the year is cut into for a site's own summer. */
    public static final int WEEKS_A_YEAR = 52;
    /** Integration steps per week of {@link #weekSeries}. */
    static final int WEEK_STEPS = 6;

    /**
     * The 52 week temperatures of a cell's year (degrees C at the cell's own height), each at the middle of its 1/52 slice of the
     * year, as the season field makes {@code tWeek}: an exponential relaxation with time constant {@link SeasonLaws#TWEEK_TAU} days
     * toward the cell's air climatology ({@link SurfaceMicroclimate#airCelsius}), run for a lap to settle and read on the second.
     * The published field integrates the same law (SeasonField.step), so a bar cut from this series is cut from the quantity
     * the game reads. Pure: no level, no clock. (The fallback week of {@link #at}, a box mean over three days, swings a little wider.)
     */
    public static double[] weekSeries(PlanetModel model, int cell) {
        int steps = WEEKS_A_YEAR * WEEK_STEPS;
        double dtDays = Year.DAYS / (double) steps;
        double gain = SeasonLaws.gain(dtDays, SeasonLaws.TWEEK_TAU);
        double t = SurfaceMicroclimate.airCelsius(model, cell, 0);
        double[] week = new double[WEEKS_A_YEAR];
        for (int lap = 0; lap < 2; lap++) {
            for (int j = 0; j < steps; j++) {
                long tick = Math.floorMod((long) (j + 1) * Year.TICKS / steps, Year.TICKS);
                t += (SurfaceMicroclimate.airCelsius(model, cell, tick) - t) * gain;
                // step j ends at (j+1)/steps of the year; a slice middle is (6w+3)/312, so j+1 == 6w+3
                if (lap == 1 && (j + 1) % WEEK_STEPS == WEEK_STEPS / 2) week[(j + 1) / WEEK_STEPS] = t;
            }
        }
        return week;
    }

    /** The bar a site's week must reach for the species to be about: the {@code warmestWeeks}-th warmest of the cell's 52 weeks
     *  ({@link #weekSeries}), so a cold cell has its own brief summer and a warm one does not stay out all year. Cell height. */
    public static double warmWeekBar(PlanetModel model, int cell, int warmestWeeks) {
        if (warmestWeeks < 1 || warmestWeeks > WEEKS_A_YEAR) throw new IllegalArgumentException("warmest weeks must be 1 to 52");
        double[] w = weekSeries(model, cell);
        java.util.Arrays.sort(w);
        return w[WEEKS_A_YEAR - warmestWeeks];
    }

    /** {@link #warmWeekBar(PlanetModel, int, int)} for the cell under a block, lapsed to the block's height (the same shift
     *  {@link #at} gives {@code tWeek}, so the verdict does not depend on the height), kept per level. */
    public static double warmWeekBar(ServerLevel level, PlanetModel model, BlockPos pos, int warmestWeeks) {
        int cell = model.grid.cellAt(pos.getX() + .5, pos.getZ() + .5);
        long key = (long) cell * 64 + warmestWeeks;
        Map<Long, Double> known = BARS.computeIfAbsent(level, l -> new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long, Double> eldest) {return size() > COLDEST_CELLS;}
        });
        Double bar;
        synchronized (known) {bar = known.get(key);}
        if (bar == null) {
            bar = warmWeekBar(model, cell, warmestWeeks);
            synchronized (known) {known.put(key, bar);}
        }
        return lapse(bar, model.height(cell), pos.getY());
    }

    private static final Map<ServerLevel, Map<Long, Double>> BARS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<ServerLevel, Map<Integer, Double>> COLDEST = Collections.synchronizedMap(new WeakHashMap<>());

    private static final class Slice {
        long bucket = Long.MIN_VALUE;
        final Map<Integer, CellSample> cells = new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, CellSample> eldest) {
                return size() > MAX_CELLS;
            }
        };
        final Map<Integer, double[]> statics = new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, double[]> eldest) {
                return size() > MAX_CELLS * 4;
            }
        };
    }

    private static final Map<ServerLevel, Slice> SLICES = Collections.synchronizedMap(new WeakHashMap<>());
}
