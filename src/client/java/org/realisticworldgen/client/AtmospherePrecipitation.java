package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

/**
 * The precipitation forms of the live atmosphere (phase-2 plan P2-7): rain that leans with the sampled wind up to 60
 * degrees, drizzle (short, slow, dense, nearly silent on the ground), virga (streaks hanging from the cloud base that never
 * reach the ground), hail in three size classes, and the cloud-base ceiling above which no rain falls.
 *
 * <p>Everything that does not need Minecraft is a pure static function so the tests drive it directly. The live resolver
 * ({@link #live}) answers {@code null} off a planet level, which is how vanilla's own visuals stay exactly as they were there: every
 * caller treats {@code null} as "run the old code".
 */
public final class AtmospherePrecipitation {
    private AtmospherePrecipitation() {}

    /** Wind in blocks per tick is the sample's m/s divided by 20; rain moves with the air up to 45 m/s. */
    static final double MAX_WIND_MS = 45, TICKS_PER_SECOND = 20;
    static final double MAX_LEAN_DEG = 60;
    static final double TAN_MAX_LEAN = Math.tan(Math.toRadians(MAX_LEAN_DEG));
    /** Drizzle begins above this share and is fully formed {@link #DRIZZLE_RAMP} later (a ramp so a front does not pop). */
    static final double DRIZZLE_FROM = .5, DRIZZLE_RAMP = .1;
    static final double DRIZZLE_LENGTH = .6, DRIZZLE_FALL = .6, DRIZZLE_DENSITY = 1.5, DRIZZLE_SPLASH = .3;
    static final double VIRGA_FROM = .3, VIRGA_GROUND_RAIN_BELOW = .05;
    static final double HAIL_MIN_MM = 2, HAIL_MEDIUM_MM = 10, HAIL_LARGE_MM = 25, HAIL_MAX_MM = 60;
    /** A cloud base within this many blocks of the ground is fog or a ground-hugging deck, not a ceiling for rain. */
    static final double CEILING_MIN_ABOVE_GROUND = 2;
    /** Where the spawn volume of ordinary rain ends above the eye, and of virga (seen hanging from a high base). */
    static final double RAIN_SPAWN_LOW = 5, RAIN_SPAWN_HIGH = 23, VIRGA_SPAWN_HIGH = 64;
    static final double MAX_COLUMN_OFFSET = 40;

    record Drift(double x, double z) {}

    /** What one sample says about the form of the precipitation at the camera. {@code ceilingY} is NaN with no ceiling. */
    record Forms(double drizzle, double virga, double groundRain, double baseY, double groundY, double ceilingY) {
        static Forms of(WeatherSample s, double groundRain, double groundY) {
            double base = s.cloudBaseY;
            double ceiling = Double.isFinite(base) && Double.isFinite(groundY) && base > groundY + CEILING_MIN_ABOVE_GROUND
                    ? base : Double.NaN;
            return new Forms(clamp01(s.drizzle), clamp01(s.virga), clamp01(groundRain), base, groundY, ceiling);
        }
        boolean virgaMode() {
            return virga > VIRGA_FROM && groundRain < VIRGA_GROUND_RAIN_BELOW;
        }
        double drizzleBlend() {
            return AtmospherePrecipitation.drizzleBlend(drizzle);
        }
        double lengthScale() {
            return 1 + (DRIZZLE_LENGTH - 1) * drizzleBlend();
        }
        double fallScale() {
            return 1 + (DRIZZLE_FALL - 1) * drizzleBlend();
        }
        double densityScale() {
            return 1 + (DRIZZLE_DENSITY - 1) * drizzleBlend();
        }
        double splashScale() {
            return 1 + (DRIZZLE_SPLASH - 1) * drizzleBlend();
        }
        /** Streaks of virga exist only at or above this height; -infinity when the form is not virga. */
        double virgaFloorY() {
            return virgaMode() && Double.isFinite(baseY) && Double.isFinite(groundY)
                    ? AtmospherePrecipitation.virgaFloorY(baseY, groundY, virga) : Double.NEGATIVE_INFINITY;
        }
    }

    // ---- pure rules ----

    static double drizzleBlend(double drizzle) {
        return clamp((drizzle - DRIZZLE_FROM) / DRIZZLE_RAMP, 0, 1);
    }

    /** {@code baseY - (1 - virga) (baseY - groundY)}, exactly the plan's formula (P2-7): streaks only at or above this height. */
    static double virgaFloorY(double baseY, double groundY, double virga) {
        return baseY - (1 - clamp01(virga)) * (baseY - groundY);
    }

    /**
     * The sideways drift of a drop for a wind in blocks per tick (the sample's m/s divided by 20): the wind itself, not
     * capped below 45 m/s, but never leaning the streak past 60 degrees from the vertical for the given fall speed.
     */
    static Drift lean(double windX, double windZ, double fall) {
        if (!Double.isFinite(windX) || !Double.isFinite(windZ) || !Double.isFinite(fall)) return new Drift(0, 0);
        double length = Math.hypot(windX, windZ);
        if (length < 1e-12) return new Drift(0, 0);
        double speed = Math.min(length, MAX_WIND_MS / TICKS_PER_SECOND);
        speed = Math.min(speed, TAN_MAX_LEAN * Math.max(.01, Math.abs(fall)));
        return new Drift(windX / length * speed, windZ / length * speed);
    }

    /** The streak angle from the vertical in degrees for a drift and a fall. */
    static double leanDegrees(Drift drift, double fall) {
        return Math.toDegrees(Math.atan2(Math.hypot(drift.x(), drift.z()), Math.max(1e-9, Math.abs(fall))));
    }

    /**
     * A spawn height for a rain streak, or NaN when there is none: between a few blocks and {@code 23} above the eye,
     * below the cloud base, and above the virga floor. A camera at or above the ceiling sees no rain at its level.
     */
    static double spawnY(double cameraY, double ceilingY, double floorY, boolean virga, double unit) {
        double low = cameraY + RAIN_SPAWN_LOW, high = cameraY + (virga ? VIRGA_SPAWN_HIGH : RAIN_SPAWN_HIGH);
        if (Double.isFinite(ceilingY)) {
            if (cameraY >= ceilingY) return Double.NaN;
            // virga hangs from the base itself, however high it is; rain stays within the camera's 23-block volume
            high = virga ? ceilingY - .5 : Math.min(high, ceilingY - .5);
            low = Math.min(low, high);
        }
        if (Double.isFinite(floorY)) low = Math.max(low, floorY);
        if (low > high) return Double.NaN;
        return low + clamp01(unit) * (high - low);
    }

    /**
     * The top of a vanilla rain column: the camera's top cut at the cloud base, never below the column's own bottom (equal
     * to the bottom means a zero-height column, which vanilla skips). {@code ceilingY} NaN is vanilla's own maximum.
     */
    static int columnTop(int cameraTop, int ground, int bottom, double ceilingY) {
        int top = Math.max(cameraTop, ground);
        if (Double.isFinite(ceilingY)) top = Math.max(Math.min(cameraTop, (int) Math.floor(ceilingY)), ground);
        return Math.max(top, bottom);
    }

    /** Hail size class: 0 small (2 to 9 mm), 1 medium (10 to 24 mm), 2 large (25 mm and up); -1 below 2 mm. */
    static int hailClass(double mm) {
        if (!(mm >= HAIL_MIN_MM)) return -1;
        return mm < HAIL_MEDIUM_MM ? 0 : mm < HAIL_LARGE_MM ? 1 : 2;
    }

    static double hailClassMin(int cls) {
        return cls <= 0 ? HAIL_MIN_MM : cls == 1 ? HAIL_MEDIUM_MM : HAIL_LARGE_MM;
    }

    /** Upper bound of a class, just under the next class's lower bound. */
    static double hailClassMax(int cls) {
        return cls <= 0 ? HAIL_MEDIUM_MM - .01 : cls == 1 ? HAIL_LARGE_MM - .01 : HAIL_MAX_MM;
    }

    /** The visual strength of a hail fall: the rain at the feet, at least a light shower that grows with the stone size. */
    static double hailIntensity(double feetRain, double mm) {
        return clamp01(Math.max(feetRain, .1 + mm / 60));
    }

    /** The level vanilla's weather tick uses for splashes and the rain sound: drizzle splashes less, virga not at all. */
    static double splashLevel(Forms forms, double rainLevel) {
        if (forms == null) return rainLevel;
        if (forms.virgaMode()) return 0;
        return rainLevel * forms.splashScale();
    }

    /** The rain level for the vanilla columns: virga hangs aloft and leaves the ground columns dry. */
    static double columnLevel(Forms forms, double rainLevel) {
        return forms != null && forms.virgaMode() ? 0 : rainLevel;
    }

    private static double clamp(double v, double lo, double hi) {
        return v != v ? lo : Math.max(lo, Math.min(hi, v));
    }

    private static double clamp01(double v) {
        return clamp(v, 0, 1);
    }

    // ---- the live resolver (client thread) ----

    private static final WeatherSample SCRATCH = new WeatherSample();
    private static long cachedTime = Long.MIN_VALUE;
    private static long cachedSource = Long.MIN_VALUE;
    private static Forms cached;

    /** The forms at the camera this tick, or null off a planet level or while no frame is held (callers run vanilla's own code). */
    static Forms live(ClientLevel level) {
        if (level == null || !AtmosphereFacade.active(level)) return null;
        try {
            return liveUnguarded(level);
        } catch (Throwable t) {
            ClientAtmosphereGuard.trip("AtmospherePrecipitation.live", t);
            return null;
        }
    }

    private static Forms liveUnguarded(ClientLevel level) {
        if (!AtmosphereView.ready()) return null;
        var now = AtmosphereView.player();
        if (cached != null && cachedTime == now.gameTime() && cachedSource == now.sourceId()) return cached;
        var player = Minecraft.getInstance().player;
        if (player == null) return null;
        var eye = player.getEyePosition();
        int bx = (int) Math.floor(eye.x), bz = (int) Math.floor(eye.z);
        double ground = level.getChunkSource().hasChunk(bx >> 4, bz >> 4)
                ? org.realisticworldgen.fabric.Heights.free(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz)
                : Double.NaN;
        AtmosphereView.sampleAt(eye.x, eye.y, eye.z, ground, 0, SCRATCH);
        cached = Forms.of(SCRATCH, AtmosphereFacade.rain(now), ground);
        cachedTime = now.gameTime();
        cachedSource = now.sourceId();
        return cached;
    }

    // ---- entry points of the mixins (identity off a planet level) ----

    public static float splashRain(ClientLevel level, float rainLevel) {
        return (float) splashLevel(live(level), rainLevel);
    }

    public static float columnRain(ClientLevel level, float rainLevel) {
        return (float) columnLevel(live(level), rainLevel);
    }

    /** The cloud-base ceiling for the vanilla rain columns at the camera, NaN off a planet level or with no ceiling. */
    public static double columnCeiling() {
        var forms = live(Minecraft.getInstance().level);
        return forms == null ? Double.NaN : forms.ceilingY();
    }

    /** The column top for the vanilla extraction: exactly {@code Math.max(cameraTop, ground)} with no ceiling. */
    public static int columnTopOf(int cameraTop, int ground, int bottom, double ceilingY) {
        return Double.isNaN(ceilingY) ? Math.max(cameraTop, ground) : columnTop(cameraTop, ground, bottom, ceilingY);
    }

    /** The shear of a rain column top for the live wind; true in atmosphere authority. */
    public static boolean atmosphereRain() {
        return AtmosphereFacade.active(Minecraft.getInstance().level);
    }
}
