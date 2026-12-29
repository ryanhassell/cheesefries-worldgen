package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.VortexParams;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The server adapter that lets the gameplay, the event classes and {@code isRainingAt} answer from the live atmosphere.
 * Every planet level answers from it ({@link #active} is {@link AtmosphereGate#planet}); a level whose engine is not running
 * reads as a calm clear sky.
 *
 * <p><b>Time.</b> A server sample is taken from the snapshot's frames (A, B, run-ahead) at the weather clock's target tick,
 * the same pair rule as the client's view: the pair {@code (A, B)} while the tick is before {@code t_B}, then
 * {@code (B, ahead)}, and once the tick is past the newest frame the sample holds at that frame's end (the jump rule: no
 * extrapolation on the server). So gameplay rain equals displayed rain. {@link #select} is the pure rule; P2-3's
 * {@code AtmosphereTimeline} is the same rule with extrapolation and may replace it at integration.
 *
 * <p><b>Mapping</b> ({@link #natural}). Rain, snow and hail diameter follow the client precipitation channels. Scale all three by
 * the stale fade of plan section 1, rule 2 ({@code 1 - min(1, staleTicks / 1200)}); convective is the clamped lightning
 * potential; wind is the sample's wind without the texture gust (the sampler adds the gust separately). Wind and temperature
 * hold while stale.
 *
 * <p><b>Event classes</b> ({@link #classify}), with the legacy classifier's ladder and thresholds but the sample's own
 * inputs: hail diameter and freezing-rain share come from the sampler, thunder from the lightning potential, dust from the
 * loaded aeolian supply (the atmosphere has no dust). A class is entered at its threshold and left at 0.8 times it, and once
 * entered it is held for at least {@link #MIN_DWELL_TICKS} game ticks against a decay to a less severe class (a more
 * severe class is entered at once, and a class that cannot be represented is never held). Gameplay thresholds are not
 * changed here: the push above 28 m/s and the hail damage from 10 mm live in the gameplay services.
 *
 * <p><b>Precipitation at a block</b> ({@link #column}, {@link #phase}): RAIN when the rain intensity exceeds 0.05 and is the
 * larger, SNOW when the snow intensity exceeds 0.05, cached by chunk and local ground height for up to 10 game ticks (least recently used, at
 * most {@link #CACHE_MAX} entries per level). Vanilla snow placement is disabled on planet levels
 * ({@code PlanetPrecipitationMixin#realisticWorldgen$regionalSnowOwner}), so reporting SNOW here changes only the readers of
 * {@code precipitationAt} (R6 of the plan).
 */
public final class AtmosphereWeatherAdapter {
    private AtmosphereWeatherAdapter() {}

    /** An intensity above this is precipitation (rain or snow) at a block. */
    public static final double PHASE_MIN = 0.05;
    /** Shared threshold in display units. New cover must wait for visible flakes. */
    public static final float FLAKE_MIN = .04F;
    public static float shown(float intensity) {
        if(!Float.isFinite(intensity)||intensity<=PHASE_MIN) return 0;
        return (float)((Math.min(1,intensity)-PHASE_MIN)/(1-PHASE_MIN));
    }
    private static final double BLIZZARD_WIND = 15.6;
    /** A class is left at this share of its entry threshold. */
    public static final double LEAVE = 0.8;
    /** Game ticks a class is held against a decay to a less severe class. */
    public static final long MIN_DWELL_TICKS = 200;
    /** Game ticks a class stays the previous class of a player (the legacy hold). */
    public static final long HOLD_TICKS = 1200;
    /** Stale fade length (plan section 1, rule 2). */
    public static final double STALE_FADE_TICKS = 1200;
    /** Game ticks one cached column answer is kept. */
    public static final long CACHE_TICKS = 10;
    /** Cached chunk and ground-height pairs per level. */
    public static final int CACHE_MAX = 4096;
    /**
     * Wind cap in m/s: the bound that {@code WeatherEventState} validates for {@code windMetresPerSecond} (it throws above 100)
     * and that the {@code weather_event_v1} packet therefore carries. The clamp in {@link #natural} stays: a vortex core of the
     * atmosphere exceeds 100 m/s, and strict validation has already crashed once at 100.00000000000001.
     */
    static final double MAX_WIND = 100;

    /** Whether the level's weather answers from the atmosphere: every planet level does. Server thread. */
    public static boolean active(ServerLevel level) {
        return AtmosphereGate.planet(level);
    }

    // ---- time -----------------------------------------------------------------------------------------------------------

    /** The pair and tick a sample is taken at: {@code segment} 0 is {@code (A, B)}, 1 is {@code (B, ahead)}. */
    public record Selection(int segment, double tick, boolean held) {}

    /**
     * The pair rule. Frame ticks are {@code tA <= tB <= tAhead}. {@code hasAhead} false keeps the pair {@code (A, B)} and
     * holds at {@code t_B} when the clock is past it. A tick before {@code t_A} holds at {@code t_A}.
     */
    public static Selection select(long tA, long tB, long tAhead, boolean hasAhead, long weatherTick) {
        if (weatherTick < tB || !hasAhead) {
            double t = Math.max(tA, Math.min((double) weatherTick, tB));
            return new Selection(0, t, weatherTick > tB || weatherTick < tA);
        }
        if (weatherTick < tAhead) return new Selection(1, weatherTick, false);
        return new Selection(1, tAhead, weatherTick > tAhead);
    }

    private static final class SurfaceHolder {
        final PlanetModel model;
        final WeatherSampler.Surface surface;
        SurfaceHolder(PlanetModel model) {
            this.model = model;
            this.surface = WeatherSampler.surfaceOf(model);
        }
    }
    private static volatile SurfaceHolder surfaces;

    /** The sampler's surface of a model (built once per model). */
    static WeatherSampler.Surface surface(PlanetModel model) {
        SurfaceHolder h = surfaces;
        if (h == null || h.model != model) surfaces = h = new SurfaceHolder(model);
        return h.surface;
    }

    /** Pin the pair and the sample time together. A worker publication cannot split a storm from its wind. */
    record FramePair(WeatherFrame a, WeatherFrame b, double tick, boolean held) {
        WeatherSample sample(double x, double y, double z, double ground, WeatherSampler.Surface surface) {
            return WeatherSampler.sample(a, b, x, y, z, ground, tick, surface, null);
        }

        List<VortexView> vortices(double x, double z) {
            List<VortexView> out = new ArrayList<>();
            try {
                WeatherSampler.vortices(a, b, x, z, VortexParams.PACKET_CYCLONE_REACH, tick, out);
            } catch (RuntimeException e) {
                RealisticWorldgen.LOGGER.warn("[atmosphere] vortex sampling failed", e);
                out.clear();
            }
            return out;
        }
    }

    static FramePair framesAt(AtmosphereService.AtmosphereSnapshot s, long weatherTick) {
        if (s == null || s.frameA() == null || s.frameB() == null) return null;
        WeatherFrame a = s.frameA(), b = s.frameB(), ahead = s.frameAhead();
        boolean useAhead = ahead != null && ahead.sourceId() == b.sourceId() && ahead.step() > b.step();
        Selection sel = select(a.tick(), b.tick(), useAhead ? ahead.tick() : b.tick(), useAhead, weatherTick);
        return sel.segment() == 0
                ? new FramePair(a, b, sel.tick(), sel.held())
                : new FramePair(b, ahead, sel.tick(), sel.held());
    }

    /** Once per level pass. The worker can wait a whole bracket after publishing its target tick. */
    static FramePair liveStorms(ServerLevel level) {
        if (!AtmosphereGate.served(level)) return null;
        var snapshot = AtmosphereService.snapshot(level);
        if (snapshot == null) return null;
        return liveStorms(snapshot, WeatherClockService.observe(level).targetWeatherTick());
    }

    /** A hold is useful for point packets, but must not repeat damage, capture or warnings at an old centre. */
    static FramePair liveStorms(AtmosphereService.AtmosphereSnapshot s, long weatherTick) {
        if (s == null || !VortexEntityEffects.healthAllows(s.health())) return null;
        FramePair pair = framesAt(s, weatherTick);
        return pair == null || pair.held() ? null : pair;
    }

    /** Live storms never need stale fading. Keep the normal wind cap and remove the storm's own contribution once. */
    static double[] baseWind(WeatherSample atCentre, double ownX, double ownZ) {
        Natural n = natural(atCentre, 1);
        return new double[] {n.windX() - ownX, n.windZ() - ownZ};
    }

    /** The sample at a point from the snapshot's frames, or null when the snapshot has no frames yet. */
    static WeatherSample sampleAt(AtmosphereService.AtmosphereSnapshot s, double x, double y, double z, double ground,
                                  long weatherTick, WeatherSampler.Surface surface) {
        return sampleAt(s, x, y, z, ground, weatherTick, surface, false);
    }

    // First-send powder can draw on stored snow without a second block sample. Require the
    // same live bracket as loaded growth. General weather observations may still hold a frame.
    static WeatherSample sampleAt(AtmosphereService.AtmosphereSnapshot s, double x, double y, double z, double ground,
                                  long weatherTick, WeatherSampler.Surface surface, boolean powder) {
        FramePair pair = powder ? liveStorms(s, weatherTick) : framesAt(s, weatherTick);
        return pair == null ? null : pair.sample(x, y, z, ground, surface);
    }

    // ---- mapping --------------------------------------------------------------------------------------------------------

    /** What the server reads from one sample: clamped, finite, stale-faded. */
    public record Natural(double rain, double snow, double convective, double windX, double windZ, double hailMm,
                          double freezingRain) {
        /** A calm clear sky: the answer before any frame exists (section 1, rule 4). */
        public static final Natural CALM = new Natural(0, 0, 0, 0, 0, 0, 0);

        public double windSpeed() {
            return Math.hypot(windX, windZ);
        }
    }

    /** Section 1, rule 2: {@code 1 - min(1, staleTicks / 1200)}. */
    public static double staleFade(long staleTicks) {
        return 1 - Math.min(1, Math.max(0, staleTicks) / STALE_FADE_TICKS);
    }

    /** The mapping of one sample: precipitation fades with {@code fade}; wind and convective do not (a healthy or PAUSED run). */
    public static Natural natural(WeatherSample s, double fade) {
        return natural(s, fade, false);
    }

    /**
     * The mapping of one sample for a snapshot of {@code health}: FAILED and PAUSED_UNTIL_RESTART fade every field (rain,
     * snow, wind, lightning potential, hail, freezing rain) to {@link Natural#CALM} over {@link #STALE_FADE_TICKS}; the
     * other healths keep the rule of {@link #natural(WeatherSample, double)} (LW-23).
     */
    public static Natural natural(WeatherSample s, double fade, AtmosphereService.Health health) {
        return natural(s, fade, health == AtmosphereService.Health.FAILED
                || health == AtmosphereService.Health.PAUSED_UNTIL_RESTART);
    }

    private static Natural natural(WeatherSample s, double fade, boolean fadeEverything) {
        double f = finite(fade) ? Math.clamp(fade, 0, 1) : 1;
        double all = fadeEverything ? f : 1;
        double wx = finite(s.windX) ? s.windX : 0, wz = finite(s.windZ) ? s.windZ : 0;
        double speed = Math.hypot(wx, wz);
        if (speed >= MAX_WIND) {
            double scale = (MAX_WIND - 1e-6) / speed;
            wx *= scale;
            wz *= scale;
        }
        return new Natural(unit(s.rainIntensity) * f, unit(s.snowIntensity) * f, unit(s.lightningPotential) * all,
                fadeEverything ? wx * all + 0.0 : wx, fadeEverything ? wz * all + 0.0 : wz,
                (finite(s.hailMm) ? Math.clamp(s.hailMm, 0, 60) : 0) * f, unit(s.freezingRain) * all);
    }

    private static boolean finite(double v) {
        return Double.isFinite(v);
    }

    private static double unit(double v) {
        return finite(v) ? Math.clamp(v, 0, 1) : 0;
    }

    // ---- event classes --------------------------------------------------------------------------------------------------

    /** The class a player was last in, when it was entered and when it was last reported. */
    public record Memory(WeatherEventState.Kind kind, long enteredTick, long lastTick) {}

    /** The class of one reading and the memory to keep. */
    public record Classified(WeatherEventState event, Memory next) {}

    /** How serious a class is; a decay to a lower rank waits out the dwell. */
    static int severity(WeatherEventState.Kind kind) {
        return switch (kind) {
            case CLEAR -> 0;
            case WIND -> 1;
            case RAIN, SNOW -> 2;
            case SANDSTORM, FREEZING_RAIN -> 3;
            case STORM, BLIZZARD -> 4;
            case THUNDERSNOW, HAIL -> 5;
        };
    }

    /** The class held from the memory at {@code now}: only a fresh memory (not older than the hold, not from the future). */
    static WeatherEventState.Kind held(Memory memory, long now) {
        if (memory == null) return null;
        long age = now - memory.lastTick();
        return age >= 0 && age <= HOLD_TICKS ? memory.kind() : null;
    }

    private static double m(WeatherEventState.Kind stay, WeatherEventState.Kind kind) {
        return stay == kind ? LEAVE : 1;
    }

    /** Thunder: moderate rain under a charged sky (enter 0.32, stay 0.8 times it). */
    private static boolean thunder(Natural n, WeatherEventState.Kind stay) {
        double k = m(stay, WeatherEventState.Kind.STORM);
        return n.rain() >= 0.15 * k && n.convective() >= 0.32 * k;
    }

    /** The class one reading is in, with the hysteresis of {@code stay} (the class held, or null) and no dwell. */
    static WeatherEventState.Kind candidate(Natural n, double dust, WeatherEventState.Kind stay) {
        double precipitation = Math.max(n.rain(), n.snow()), wind = n.windSpeed();
        double charged = 0.45 * m(stay, WeatherEventState.Kind.THUNDERSNOW);
        if (n.snow() >= 0.35 * m(stay, WeatherEventState.Kind.THUNDERSNOW) && n.snow() >= n.rain()
                && n.convective() >= charged) return WeatherEventState.Kind.THUNDERSNOW;
        // Hail is already local to a delivering shaft. A single core peaks near .115 rain intensity.
        if (n.rain() > n.snow() && n.hailMm() >= 5 * m(stay, WeatherEventState.Kind.HAIL))
            return WeatherEventState.Kind.HAIL;
        double blizzardK = m(stay, WeatherEventState.Kind.BLIZZARD);
        if (n.snow() >= 0.40 * blizzardK && wind >= BLIZZARD_WIND * blizzardK) return WeatherEventState.Kind.BLIZZARD;
        double sandK = m(stay, WeatherEventState.Kind.SANDSTORM);
        if (dust > 0 && wind >= 12 * sandK && precipitation < 0.15) return WeatherEventState.Kind.SANDSTORM;
        if (n.rain() > 0.01 && n.freezingRain() >= 0.5 * m(stay, WeatherEventState.Kind.FREEZING_RAIN))
            return WeatherEventState.Kind.FREEZING_RAIN;
        if (thunder(n, stay)) return WeatherEventState.Kind.STORM;
        if (n.snow() > n.rain() && n.snow() > 0.01) return WeatherEventState.Kind.SNOW;
        if (n.rain() > 0.01) return WeatherEventState.Kind.RAIN;
        if (wind >= 10 * m(stay, WeatherEventState.Kind.WIND)) return WeatherEventState.Kind.WIND;
        return WeatherEventState.Kind.CLEAR;
    }

    /** The event of {@code kind} built from a reading (every value inside the event record's bounds). */
    static WeatherEventState build(WeatherEventState.Kind kind, Natural n, double dust, WeatherEventState.Kind stay) {
        double wind = n.windSpeed(), precipitation = Math.max(n.rain(), n.snow());
        boolean thunder = thunder(n, stay);
        return switch (kind) {
            case CLEAR -> WeatherEventState.clear(wind);
            case WIND -> new WeatherEventState(kind, Math.clamp((wind - 8) / 22, 0, 1), 0, false, wind);
            case RAIN -> new WeatherEventState(kind, unit(n.rain()), 0, false, wind);
            case SNOW -> new WeatherEventState(kind, unit(n.snow()), 0, false, wind);
            case STORM -> new WeatherEventState(kind, unit(precipitation), 0, true, wind);
            case BLIZZARD -> new WeatherEventState(kind, unit(n.snow()), 0, thunder, wind);
            case THUNDERSNOW -> new WeatherEventState(kind, unit(n.snow()), 0, true, wind);
            // Match the client pellet shower strength without increasing the liquid rain itself.
            case HAIL -> new WeatherEventState(kind, unit(Math.max(n.rain(), 0.1 + n.hailMm() / 60)), Math.clamp(n.hailMm(), 2, 60), true, wind);
            case SANDSTORM -> new WeatherEventState(kind, unit(dust), 0, false, wind);
            case FREEZING_RAIN -> new WeatherEventState(kind, unit(n.rain()), 0, thunder, wind);
        };
    }

    /**
     * One player's class with hysteresis and dwell. The class a place is in stays on 0.8 times its entry thresholds, and
     * for {@link #MIN_DWELL_TICKS} after it was entered it is also held against a decay to a less severe class. A class
     * that the reading cannot represent (a hailstorm with no hail) is not held.
     */
    public static Classified classify(Natural n, double dust, Memory memory, long now) {
        WeatherEventState.Kind stay = held(memory, now);
        WeatherEventState.Kind kind = candidate(n, unit(dust), stay);
        if (stay != null && kind != stay && now - memory.enteredTick() < MIN_DWELL_TICKS && stay != WeatherEventState.Kind.CLEAR
                && severity(kind) < severity(stay)
                // A snow lull can keep the warning, but calm snow cannot inherit freezing damage.
                && (stay != WeatherEventState.Kind.BLIZZARD || n.windSpeed() >= BLIZZARD_WIND * LEAVE)
                && (stay != WeatherEventState.Kind.HAIL || n.rain() > n.snow() && n.hailMm() >= 2)) kind = stay;
        long entered = kind == stay ? memory.enteredTick() : now;
        return new Classified(build(kind, n, unit(dust), stay), new Memory(kind, entered, now));
    }

    // ---- per player -----------------------------------------------------------------------------------------------------

    private record Entry(Memory memory, Object level) {}
    private static final Map<ServerPlayer, Entry> PLAYERS = Collections.synchronizedMap(new WeakHashMap<>());

    /** Drops a departed player's class history. */
    static void forgetPlayer(ServerPlayer player) {
        PLAYERS.remove(player);
    }

    private static Memory memoryOf(ServerPlayer player, ServerLevel level) {
        Entry e = PLAYERS.get(player);
        return e == null || e.level() != level ? null : e.memory();
    }

    /**
     * One player's sample from the atmosphere: the mapping and the class with its hysteresis. Never null.
     */
    static RegionalWeatherService.Sample atFor(ServerPlayer player, ServerLevel level, PlanetModel model,
                                               WeatherClockService.Advance clock, double x, double z) {
        long game = level.getGameTime();
        var snapshot = AtmosphereService.snapshot(level);
        double ground = ground(level, x, z);
        WeatherSample sample = sampleAt(snapshot, x, player.getY(), z, ground, clock.targetWeatherTick(), surface(model));
        Natural n = sample == null ? Natural.CALM
                : natural(sample, staleFade(AtmospherePackets.staleTicks(snapshot, game)), snapshot.health());
        double dust = AeolianDustLiveService.intensity(level, model, model.grid.cellAt(x, z));
        Classified c = classify(n, dust, memoryOf(player, level), game);
        PLAYERS.put(player, new Entry(c.next(), level));
        return new RegionalWeatherService.Sample(n.rain(), n.snow(), n.convective(), n.windX(), n.windZ(), c.event(), false);
    }

    /**
     * The mapping of the server samplers with no player ({@link #at}, {@link #eventAt}): stale-faded, and on a FAILED or
     * PAUSED_UNTIL_RESTART snapshot every field fades to calm, wind, hail and freezing rain included, the same rule as a
     * player's sample (LW-23). Without it a failed level would keep its wind, hail and freezing rain, and the blizzard and
     * powder triggers could stay on. CALM when there is no sample.
     */
    static Natural naturalOf(WeatherSample sample, AtmosphereService.AtmosphereSnapshot snapshot, long game) {
        return sample == null ? Natural.CALM
                : natural(sample, staleFade(AtmospherePackets.staleTicks(snapshot, game)), snapshot.health());
    }

    /**
     * Plain sampling from the live atmosphere for server consumers with no player (puddles, ice sheets, snow, drips, wetness
     * triggers; P3-8). The same mapping and class ladder as {@link #atFor}, but it keeps no hysteresis
     * and writes no memory, so these samplers can never change the class a player is told. Never null.
     */
    static RegionalWeatherService.Sample at(ServerLevel level, PlanetModel model, WeatherClockService.Advance clock,
                                            double x, double z) {
        var snapshot = AtmosphereService.snapshot(level);
        return at(level, model, snapshot, framesAt(snapshot, clock.targetWeatherTick()), x, z);
    }

    /** Sample and validate the same worker publication when the caller also needs the hold flag. */
    static RegionalWeatherService.Sample at(ServerLevel level, PlanetModel model,
                                            AtmosphereService.AtmosphereSnapshot snapshot, FramePair pair,
                                            double x, double z) {
        long game = level.getGameTime();
        WeatherSample sample = nearGround(level, model, pair, x, z);
        Natural n = naturalOf(sample, snapshot, game);
        double dust = AeolianDustLiveService.intensity(level, model, model.grid.cellAt(x, z));
        Classified c = classify(n, dust, null, game);
        return new RegionalWeatherService.Sample(n.rain(), n.snow(), n.convective(), n.windX(), n.windZ(), c.event(), false);
    }

    /** Weather at a point without player memory, including all solid precipitation. */
    static WeatherEventState eventAt(ServerLevel level, PlanetModel model, WeatherClockService.Advance clock,
                                     double x, double z) {
        return eventAt(level, model, clock, x, z, false);
    }

    static WeatherEventState powderEventAt(ServerLevel level, PlanetModel model, WeatherClockService.Advance clock,
                                           double x, double z) {
        return eventAt(level, model, clock, x, z, true);
    }

    // The sampler includes ice pellets in snowIntensity. Only the flake share can
    // build loose powder. Scale the already faded intensity to keep stale frames faded.
    static Natural powderWeather(WeatherSample sample, Natural n) {
        if (sample == null || !(sample.sleet > 0) || n.snow() == 0) return n;
        double flakes = n.snow() * (1 - unit((double) sample.sleet / sample.snowIntensity));
        return new Natural(n.rain(), flakes, n.convective(), n.windX(), n.windZ(), n.hailMm(), n.freezingRain());
    }

    private static WeatherEventState eventAt(ServerLevel level, PlanetModel model, WeatherClockService.Advance clock,
                                              double x, double z, boolean powder) {
        long game = level.getGameTime();
        var snapshot = AtmosphereService.snapshot(level);
        int cell = model.grid.cellAt(x, z);
        double ground = ground(level, x, z);
        double y = Double.isNaN(ground) ? model.height(cell) : ground;
        WeatherSample sample = sampleAt(snapshot, x, y, z, ground, clock.targetWeatherTick(), surface(model), powder);
        Natural n = naturalOf(sample, snapshot, game);
        if (powder) n = powderWeather(sample, n);
        return classify(n, AeolianDustLiveService.intensity(level, model, cell), null, game).event();
    }

    static WeatherSample nearGround(ServerLevel level, PlanetModel model, FramePair pair, double x, double z) {
        if (pair == null) return null;
        double ground = ground(level, x, z);
        double y = Double.isNaN(ground) ? model.config.seaLevel() + 1 : ground + 1;
        return pair.sample(x, y, z, ground, surface(model));
    }

    /** The motion-blocking ground at a column, or NaN (the frame's mean surface) where the chunk is not loaded. */
    private static double ground(ServerLevel level, double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        if (!level.hasChunk(bx >> 4, bz >> 4)) return Double.NaN;
        return Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
    }

    // ---- per block ------------------------------------------------------------------------------------------------------

    /** The precipitation over a chunk column: rain and snow intensity, stale-faded. */
    public record Column(double rain, double snow) {
        /** The larger of the two: the visibility of the column. */
        public double visibility() {
            return Math.max(rain, snow);
        }
    }

    /** RAIN, SNOW or null (dry) for a column: the larger intensity wins and must exceed {@link #PHASE_MIN}. */
    public static net.minecraft.world.level.biome.Biome.Precipitation phase(Column c) {
        if (!(c.visibility() > PHASE_MIN)) return net.minecraft.world.level.biome.Biome.Precipitation.NONE;
        return c.rain() >= c.snow() ? net.minecraft.world.level.biome.Biome.Precipitation.RAIN
                : net.minecraft.world.level.biome.Biome.Precipitation.SNOW;
    }

    // A publication can change within a single game tick. Share one weak stamp per
    // level so old LRU entries never pin the worker's frame grids.
    private record Stamp(WeakReference<AtmosphereService.AtmosphereSnapshot> publication,
                         WeatherClock.Source source, long offset) {}
    private record Slot(long bucket, Stamp stamp, Column column) {}

    static final class ColumnCache extends LinkedHashMap<Long, Slot> {
        private Stamp current;

        ColumnCache() {
            super(64, .75f, true);
        }
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Slot> eldest) {
            return size() > CACHE_MAX;
        }

        Column sample(long key, AtmosphereService.AtmosphereSnapshot snapshot, WeatherClockService.Advance clock,
                      long game, double x, double z, double ground, WeatherSampler.Surface surface) {
            if (snapshot == null || snapshot.frameA() == null || snapshot.frameB() == null) return DRY;
            long bucket = Math.floorDiv(game, CACHE_TICKS);
            // Normal and frozen daylight advance weather one-for-one with game time.
            // A sleep or /time jump changes the offset even if no column was read on the jump tick.
            long offset = clock.targetWeatherTick() - game;
            Stamp stamp;
            synchronized (this) {
                if (current == null || current.offset() != offset || !current.source().equals(clock.source())
                        || !current.publication().refersTo(snapshot)) {
                    current = new Stamp(new WeakReference<>(snapshot), clock.source(), offset);
                }
                stamp = current;
                Slot slot = get(key);
                if (slot != null && slot.bucket() == bucket && slot.stamp() == stamp) return slot.column();
            }
            Column c = sampleColumn(snapshot, x, ground + 1, z, ground, clock, game, surface);
            synchronized (this) {
                if (current == stamp) put(key, new Slot(bucket, stamp, c));
            }
            return c;
        }
    }
    private static final Map<ServerLevel, ColumnCache> CACHES = Collections.synchronizedMap(new WeakHashMap<>());

    /** Drops a level's cache (unload). */
    static void forgetLevel(ServerLevel level) {
        CACHES.remove(level);
    }

    /** The weather grid is shared horizontally, but the sampler lapses phase to the
     *  receiving surface. A player flying over a valley still sees the valley's phase. */
    public static long columnKey(BlockPos pos, int groundY) {
        return BlockPos.asLong(pos.getX() >> 4, groundY, pos.getZ() >> 4);
    }

    private static final Column DRY = new Column(0, 0);

    /** Pin one publication for both lookup and sampling. Never cache an unloaded column's frame mean. */
    static Column column(ServerLevel level, PlanetModel model, BlockPos pos, WeatherClockService.Advance clock) {
        long game = level.getGameTime();
        double ground = ground(level, pos.getX(), pos.getZ());
        int x = (pos.getX() & ~15) + 8, z = (pos.getZ() & ~15) + 8;
        var snapshot = AtmosphereService.snapshot(level);
        if (!Double.isFinite(ground)) {
            return sampleColumn(snapshot, x, model.config.seaLevel() + 1, z, ground, clock, game, surface(model));
        }
        ColumnCache cache = CACHES.computeIfAbsent(level, l -> new ColumnCache());
        return cache.sample(columnKey(pos, (int) ground), snapshot, clock, game, x, z, ground, surface(model));
    }

    private static Column sampleColumn(AtmosphereService.AtmosphereSnapshot snapshot, double x, double y, double z,
                                       double ground, WeatherClockService.Advance clock, long game,
                                       WeatherSampler.Surface surface) {
        WeatherSample s = sampleAt(snapshot, x, y, z, ground, clock.targetWeatherTick(), surface);
        if (s == null) return DRY;
        return columnOf(s, staleFade(AtmospherePackets.staleTicks(snapshot, game)));
    }

    /** The column answer of one sample. */
    public static Column columnOf(WeatherSample s, double fade) {
        Natural n = natural(s, fade);
        return new Column(n.rain(), n.snow());
    }
}
