package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The phase-2 facade rules (plan P2-4): what {@code LocalWeatherView} and {@code DistantStormView}
 * answer on a planet level ({@link PlanetDimension}). They answer from {@link AtmosphereView} (interpolated every tick,
 * never a snapshot); while the view has no frame yet the answer is calm (rain 0, sky as clear), never the vanilla value
 * and never an old one.
 *
 * <p>Everything that does not need Minecraft is a pure static function of an {@link AtmosphereNow}, so the tests drive it
 * with hand-built states; the few that read the live view say so.
 */
public final class AtmosphereFacade {
    private AtmosphereFacade() {}

    /** Distant cue filter, the same as the legacy {@code DistantStormLayout}: strength, near and far limits, count. */
    static final double CUE_MIN_STRENGTH = .14;
    static final double CUE_NEAR_BLOCKS = 96;
    static final double CUE_FAR_BLOCKS = 560;
    static final int CUE_MAX = 8;
    /** Blocks per tick per m/s. */
    static final double BLOCKS_PER_TICK = 1.0 / WeatherSampler.TICKS_PER_SECOND;

    // ---- the mode ----

    private static ClientLevel cachedLevel;
    private static boolean cachedPlanet;

    /**
     * Whether this level is a planet level, whose weather is the atmosphere (client thread). The plain planet test: a tripped
     * crash guard does NOT change it, so vanilla weather stays suppressed on a planet level and no caller can reach a legacy arm;
     * the accessors below answer calm instead.
     */
    public static boolean active(ClientLevel level) {
        if (forced != null) return forced;
        if (level == null) return false;
        if (level != cachedLevel) {
            cachedLevel = level;
            cachedPlanet = PlanetDimension.planet(level);
        }
        return cachedPlanet;
    }

    /** Tests only: pins the mode whatever the level (null = the real announcement). */
    private static volatile Boolean forced;

    static void forceForTest(Boolean mode) {
        forced = mode;
    }

    /** Drops the cached level (on disconnect). */
    static void forget() {
        cachedLevel = null;
        cachedPlanet = false;
    }

    // ---- the crash guard and the view seam ----

    /** What the facade reads from the live view; the one seam the tests count calls on. */
    interface ViewSource {
        boolean ready();

        AtmosphereNow player();

        double healthFade();

        WeatherSample sampleAt(double x, double y, double z, double partial, WeatherSample out);
    }

    private static final ViewSource LIVE = new ViewSource() {
        @Override public boolean ready() {
            return AtmosphereView.ready();
        }

        @Override public AtmosphereNow player() {
            return AtmosphereView.player();
        }

        @Override public double healthFade() {
            return AtmosphereView.healthFade();
        }

        @Override public WeatherSample sampleAt(double x, double y, double z, double partial, WeatherSample out) {
            return AtmosphereView.sampleAt(x, y, z, partial, out);
        }
    };

    private static volatile ViewSource view = LIVE;

    /** Tests only: replaces the view the accessors read (null = the live view). */
    static void viewForTest(ViewSource source) {
        view = source == null ? LIVE : source;
    }

    /** Whether the weather visuals are switched off for this session (the crash guard tripped); every accessor is then calm. */
    static boolean tripped() {
        return ClientAtmosphereGuard.disabled();
    }

    /** The view's per-tick state; the calm state without touching the view once the guard has tripped. */
    static AtmosphereNow now() {
        return tripped() ? AtmosphereNow.EMPTY : view.player();
    }

    /** Whether the view holds a frame; false without touching the view once the guard has tripped. */
    static boolean ready() {
        return !tripped() && view.ready();
    }

    /** Camera rain from the view (0 once tripped). */
    static float rain() {
        return rain(now());
    }

    /** Sky and fog rain from the view (0 once tripped). */
    static float skyRain() {
        return skyRain(now());
    }

    /**
     * The camera sample's sky darkness, 0 to 1 (0 once tripped or without a frame). WX-9: the cloud light reads this, never the
     * sky rain level, so the sky's rain floor (WX-3) cannot brighten or darken the clouds.
     */
    public static float skyDarkness() {
        return skyDarkness(now());
    }

    /** A packet edge clamped to a storm outside the local window must not dim the whole cloud layer. */
    public static float cloudDarkness(double eyeX, double eyeZ) {
        var state = now();
        return CameraRain.covered(state, eyeX, eyeZ) ? skyDarkness(state) : 0;
    }

    /** The camera's sky darkness of a state, clamped to 0..1 (calm once tripped). */
    static float skyDarkness(AtmosphereNow now) {
        return clamp01(camera(now).skyDarkness());
    }

    /** Thunder from the view (0 once tripped). */
    static float thunder() {
        return thunder(now());
    }

    /** Precipitation kind from the view (NONE once tripped). */
    static Biome.Precipitation precipitation() {
        return precipitation(now());
    }

    /** Whether the global renderer stands aside (always true once tripped, vanilla stays off on a planet level). */
    static boolean suppressesVanilla() {
        return suppressesVanilla(now());
    }

    /** The camera wind in blocks per tick from the view (zero once tripped). */
    static double[] wind() {
        return wind(now());
    }

    /** The calm state every pure accessor reads once the guard has tripped, whatever state it was handed. */
    private static AtmosphereNow.Player camera(AtmosphereNow now) {
        return tripped() ? AtmosphereNow.Player.CALM : now.camera();
    }

    /**
     * The calm-when-unhealthy factor 0..1 (LW-23). The view applies it once, to the state and the samples it publishes, so every
     * accessor below already reads faded values; nothing here multiplies by it again. Zero (calm) without touching the view once
     * the guard has tripped.
     */
    static double healthFade() {
        return tripped() ? 0 : view.healthFade();
    }

    // ---- LocalWeatherView ----

    // A camera sample may differ from a chunk-centre sample. Given the same intensities,
    // use the block precipitation threshold for both forms, including the fade into sound.
    private static float shown(float intensity) {
        return AtmosphereWeatherAdapter.shown(intensity);
    }

    private static float validIntensity(float intensity) {
        return Float.isFinite(intensity) ? clamp01(intensity) : 0;
    }

    static float rain(AtmosphereNow now) {
        return shown(camera(now).rain());
    }

    static float snow(AtmosphereNow now) {
        return shown(camera(now).snow());
    }

    /** Sky and fog rain: the larger of rain and snow, as the legacy view does. */
    static float skyRain(AtmosphereNow now) {
        return Math.max(rain(now), snow(now));
    }

    /** The sampler's lightning potential is 0..1 already (it is {@code 1 - exp(-sum/3)}), so no rescale. */
    static float thunder(AtmosphereNow now) {
        return clamp01(camera(now).lightningPotential());
    }

    /** Rain where rain is larger, snow where snow is; nothing while both are dry (never the biome's vanilla answer). */
    static Biome.Precipitation precipitation(AtmosphereNow now) {
        var sample = camera(now);
        // Compare before scaling so rounding at the transition cannot flip the dominant form.
        return AtmosphereWeatherAdapter.phase(new AtmosphereWeatherAdapter.Column(
                validIntensity(sample.rain()), validIntensity(sample.snow())));
    }

    /** The global renderer stands aside only when both are dry on screen. */
    static boolean suppressesVanilla(AtmosphereNow now) {
        return rain(now) <= 0 && snow(now) <= 0;
    }

    /** The camera wind in blocks per tick, rings included. */
    static double[] wind(AtmosphereNow now) {
        return new double[] {camera(now).windX(), camera(now).windZ()};
    }

    /** The gust noise phase, in [-1, 1]: the existing {@code AirWind.gust} noise, not its daily hash. */
    static double gustPhase(double x, double z, double time) {
        return Noise.value(9019, x / 512, time / 400.0, z / 512);
    }

    /**
     * The displayed wind: the sample's wind plus {@code gust * n(t)} along its own direction, never reversed. {@code gustMs}
     * is the sample's gust in m/s. Returns {@code {windX, windZ, speed}} in blocks per tick.
     */
    static double[] windWithGust(double windX, double windZ, double gustMs, double phase) {
        double speed = Math.hypot(windX, windZ);
        if (speed <= 1e-9) return new double[] {0, 0, 0};
        double scaled = Math.max(0, speed + gustMs * BLOCKS_PER_TICK * phase);
        return new double[] {windX / speed * scaled, windZ / speed * scaled, scaled};
    }

    /** Applies the atmosphere to the air state (rain, snow, thunder). */
    static void apply(Air.State air, AtmosphereNow now) {
        air.rain = rain(now);
        air.snow = snow(now);
        air.thunder = thunder(now);
        air.localWeather = true;
    }

    /** Applies the displayed wind to the air state; the gust comes from the live sample when the view is ready. */
    static void applyWind(Air.State air, AtmosphereNow now, double gustMs) {
        double[] w = windWithGust(camera(now).windX(), camera(now).windZ(), tripped() ? 0 : gustMs, gustPhase(air.x, air.z, air.time));
        air.windX = w[0];
        air.windZ = w[1];
        air.wind = w[2];
    }

    /** The gust of the live sample at the camera in m/s, 0 while no frame is held (client thread). */
    static double liveGust(Air.State air) {
        if (!ready()) return 0;
        var out = new WeatherSample();
        view.sampleAt(air.x, air.y, air.z, 0, out);
        return out.gust;
    }

    /**
     * The season phase from the frame's own season phase advanced to the displayed weather tick, with the southern
     * hemisphere half a year out, as {@code AirWind.localSeason}. NaN when there is no frame.
     */
    static float season(WeatherFrame frame, double weatherTick, double latitude) {
        return frame == null ? Float.NaN : season(frame.seasonPhase(), frame.tick(), weatherTick, latitude);
    }

    static float season(float framePhase, long frameTick, double weatherTick, double latitude) {
        double advance = (weatherTick - frameTick) / (double) Year.TICKS;
        double phase = (framePhase + advance + (latitude < 0 ? .5 : 0)) % 1;
        if (phase < 0) phase += 1;
        return (float) phase;
    }

    // ---- DistantStormView ----

    /** Whether a point is cold enough that the cell's precipitation there falls as snow (the surface at or below 0 C). */
    interface ColdProbe {
        boolean cold(double x, double z, double surfaceY);
    }

    /**
     * Distant cues from the live cells: position, radius and velocity of each cell and {@code rain = 1 - exp(-coreRate/P0)}
     * (or the same as snow where the probe says cold), filtered, ranked and cut exactly like the legacy layout.
     */
    static List<DistantStormLayout.Cue> cues(AtmosphereNow now, double observerX, double observerZ, double near,
                                             ColdProbe cold) {
        var cues = new ArrayList<DistantStormLayout.Cue>();
        WeatherFrame frame = now.frameB() != null ? now.frameB() : now.frameA();
        for (var c : now.cells()) {
            double strength = 1 - StrictMath.exp(-Math.max(0, c.coreRate) / WeatherSampler.P0);
            if (strength < CUE_MIN_STRENGTH) continue;
            // The sampler folds centres back onto the planet. Fog and curtains need the image beside the observer.
            double x = AtmosphereSkyMapping.nearest(c.x, observerX, frame, true);
            double z = AtmosphereSkyMapping.nearest(c.z, observerZ, frame, false);
            double distance = Math.hypot(x - observerX, z - observerZ);
            if (distance < near || distance > CUE_FAR_BLOCKS) continue;
            boolean snow = cold != null && cold.cold(x, z, c.surfaceY);
            cues.add(new DistantStormLayout.Cue(x, z, snow ? 0 : strength, snow ? strength : 0, c.vx, c.vz, c.r));
        }
        cues.sort(Comparator.comparingDouble(DistantStormLayout.Cue::strength).reversed());
        return List.copyOf(cues.subList(0, Math.min(CUE_MAX, cues.size())));
    }

    private static float clamp01(float v) {
        return v != v ? 0 : Math.max(0, Math.min(1, v));
    }
}
