package org.realisticworldgen.client;

import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

import java.util.ArrayList;
import java.util.List;

/**
 * The client's calm-when-unhealthy rule (LW-23), kept free of Minecraft types so it is unit tested directly.
 *
 * <p>The view fades every output to a clear sky over {@link #FADE_TICKS} ticks when (a) the newest point packet carries a
 * health code of PAUSED_UNTIL_RESTART or FAILED (the server fades the same way, so the fade starts {@code staleTicks} into
 * the ramp), or (b) no window or point packet has arrived for more than {@link #SILENCE_TICKS} ticks. A healthy packet after
 * a fade restores the view over {@link #RAMP_TICKS} ticks, the same smoothstep as the intro ramp, from the level it had.
 *
 * <p>Only server time confirmations advance silence. A vanilla time packet can agree exactly with the client's
 * predicted time, while a stalled server can leave that prediction running for thousands of ticks. The server
 * game time carried by each accepted weather packet starts the next silence interval. Local game time still
 * drives the recovery animation.
 *
 * <p>One factor, applied once: {@link AtmosphereView} multiplies every output it publishes by {@link #factor}; consumers
 * (the facade included) read the already faded values and never multiply again.
 */
final class AtmosphereHealthFade {
    /** Health codes of the point packet that fade the view (the {@code Health.code} of the server enum). */
    static final int PAUSED_UNTIL_RESTART_CODE = 4, FAILED_CODE = 5;
    static final double FADE_TICKS = 1_200;
    static final long SILENCE_TICKS = 1_200;
    static final double RAMP_TICKS = AtmosphereTimeline.INTRO_TICKS;

    /** Server-confirmed ticks since the last atmosphere packet. */
    private long silentTicks;
    private long syncGame = Long.MIN_VALUE;
    private long lastLocalGame = Long.MIN_VALUE;
    private boolean unhealthy;
    private long unhealthyGame;
    private int unhealthyStale;
    private double recoverFrom = 1;
    private long recoverStart = Long.MIN_VALUE;

    /** Forgets everything (disconnect, dimension change): the view is healthy again. */
    void reset() {
        syncGame = lastLocalGame = recoverStart = Long.MIN_VALUE;
        silentTicks = 0;
        unhealthy = false;
        recoverFrom = 1;
    }

    void acceptWindow(AtmosphereTimeline timeline, long game, WindowCodec.Window packet) {
        long generation = timeline.generation();
        boolean hadSource = timeline.ready();
        long source = timeline.sourceId();
        if (!timeline.tryOfferWindow(game, packet)) return;
        // A distant recenter discards local frames but keeps the same server's health and recovery.
        if (timeline.generation() != generation && (!hadSource || timeline.sourceId() != source)) reset();
        onWindow(game, packet.clock().serverGameTime());
    }

    void acceptPoint(AtmosphereTimeline timeline, long game, WindowCodec.Point packet) {
        long generation = timeline.generation();
        if (!timeline.tryOfferPoint(game, packet)) return;
        if (timeline.generation() != generation) reset();
        onPoint(game, packet.clock().serverGameTime(), packet.health(), packet.staleTicks());
    }

    /** A window packet (carries no health): proof that the server is alive. */
    private void onWindow(long game, long serverGame) {
        double before = factor(game);
        boolean silent = silentTicks > SILENCE_TICKS;
        touch(serverGame);
        if (silent && !unhealthy && before < 1) startRecovery(game, before);
    }

    /** A point packet: proof of life, and the server's health code with the ticks it has been stale. */
    private void onPoint(long game, long serverGame, int healthCode, int staleTicks) {
        double before = factor(game);
        if (healthCode == PAUSED_UNTIL_RESTART_CODE || healthCode == FAILED_CODE) {
            unhealthy = true;
            unhealthyStale = Math.max(0, staleTicks);
            unhealthyGame = game;
            recoverStart = Long.MIN_VALUE;
            touch(serverGame);
            return;
        }
        boolean restore = unhealthy || silentTicks > SILENCE_TICKS;
        unhealthy = false;
        touch(serverGame);
        if (restore && before < 1) startRecovery(game, before);
    }

    private void touch(long serverGame) {
        silentTicks = 0;
        // A delayed window can fill a gap after a more recent time confirmation.
        syncGame = Math.max(syncGame, serverGame);
    }

    private void startRecovery(long game, double from) {
        recoverFrom = Math.max(0, Math.min(1, from));
        recoverStart = game;
    }

    /** Called only by the server time packet hook. Repeated times and rewinds add no silence. */
    void observe(long game) {
        // A weather packet can start a local fade while the client is predicting
        // ahead. Keep the elapsed animation when vanilla corrects that prediction.
        // Packet order, stale age and silence still use their original clocks.
        if (game < lastLocalGame) {
            long correction = game - lastLocalGame;
            if (unhealthy) unhealthyGame += correction;
            if (recoverStart != Long.MIN_VALUE) recoverStart += correction;
            lastLocalGame = game;
        }
        if (syncGame != Long.MIN_VALUE) silentTicks += Math.max(0, game - syncGame);
        syncGame = game;
    }

    /** The factor 0..1 every output is multiplied by at {@code game}; 1 when healthy. */
    double factor(long game) {
        lastLocalGame = game;
        double elapsed = 0;
        if (unhealthy) elapsed = unhealthyStale + Math.max(0, game - unhealthyGame);
        elapsed = Math.max(elapsed, silentTicks - SILENCE_TICKS);
        double base = 1 - Math.min(1, elapsed / FADE_TICKS);
        if (recoverStart == Long.MIN_VALUE) return base;
        double t = Math.max(0, Math.min(1, (game - recoverStart) / RAMP_TICKS));
        double ramp = recoverFrom + (1 - recoverFrom) * (t * t * (3 - 2 * t));
        return Math.min(base, ramp);
    }

    // ---- application -------------------------------------------------------------------------------------------------------

    /**
     * A terminal health packet carries the same stale age used by the timeline for precipitation.
     * Apply only the remaining attenuation, even if a time correction separated those clocks.
     * Silence and recovery are independent fades. Never amplify a held or expired sample.
     */
    double remainingPrecipitation(double health, double stale) {
        if (!unhealthy || stale >= 1) return health;
        return stale > 0 ? Math.min(1, health / stale) : 0;
    }

    /** The published state with every scalar scaled by {@code f}; the same object at 1. */
    static AtmosphereNow apply(AtmosphereNow n, double f) {
        return apply(n, f, f);
    }

    static AtmosphereNow apply(AtmosphereNow n, double f, double precip) {
        if (f >= 1 || n == null) return n;
        double g = Math.max(0, f);
        List<CellView> cells = new ArrayList<>(g <= 0 ? 0 : n.cells().size());
        if (g > 0) for (CellView c : n.cells()) cells.add(scale(c, g));
        return new AtmosphereNow(n.ready(), n.sourceId(), n.generation(), n.gameTime(), n.weatherTick(), n.jumpBlend(),
                n.introRamp() * precip, n.staleFactor(), n.holding(), n.frameA(), n.frameB(), n.alpha(), n.extrapolateTicks(),
                scale(n.camera(), g, precip), scale(n.feet(), g, precip), cells, g <= 0 ? List.of() : n.flashes());
    }

    private static AtmosphereNow.Player scale(AtmosphereNow.Player v, double g, double precip) {
        float k = (float) g, p = (float) precip;
        return new AtmosphereNow.Player(v.rain() * p, v.snow() * p, v.hailMm() * p,
                v.windX() * k + 0f, v.windZ() * k + 0f, v.skyDarkness() * k,
                v.cloudLow() * k, v.cloudMid() * k, v.cloudHigh() * k, v.cloudConvective() * k,
                v.lightningPotential() * k, v.freezingRain() * p, v.fogDensity() * k, v.sunOcclusion() * k,
                v.rainMm() * p, v.snowMm() * p, v.virga() * p, v.sleet() * p);
    }

    static void scale(WeatherSample s, double g) {
        scale(s, g, g);
    }

    static void scale(WeatherSample s, double g, double precip) {
        if (g >= 1) return;
        float k = (float) Math.max(0, g), p = (float) Math.max(0, precip);
        double wet = s.rainIntensity / 220.0 + s.snowIntensity / 70.0;
        s.windX *= k;
        s.windZ *= k;
        s.gust *= k;
        s.rainMmPerTick *= p;
        s.snowMmPerTick *= p;
        s.rainIntensity *= p;
        s.snowIntensity *= p;
        s.freezingRain *= p;
        s.hailMm *= p;
        s.virga *= p;
        s.sleet *= p;
        s.drizzle *= k;
        s.cloudLow *= k;
        s.cloudMid *= k;
        s.cloudHigh *= k;
        s.cloudConvective *= k;
        s.skyDarkness *= k;
        s.sunOcclusion *= k;
        s.fogDensity *= k;
        s.inCloud *= k;
        // The sky also caps view distance directly from this sample. Blend
        // weather extinction (inverse visibility) towards the clear horizon.
        double clear = 1 / WeatherSampler.CLEAR_VISIBILITY;
        double extinction = s.visibilityBlocks > 0 ? 1.0 / s.visibilityBlocks : clear;
        double weather = Math.max(0, extinction - clear);
        // Timeline.scale already reduced the rain and snow part of extinction.
        s.visibilityBlocks = (float) (1 / (clear + k * weather + (p - k) * Math.min(wet, weather)));
        s.lightningPotential *= k;
        s.cape *= k;
    }

    /** A cell shrunk toward nothing: its rates, reach and updraft scale by {@code g}. */
    static CellView scale(CellView c, double g) {
        float k = (float) g;
        CellView o = new CellView();
        o.id = c.id; o.kind = c.kind; o.stage = c.stage;
        o.x = c.x; o.z = c.z; o.vx = c.vx; o.vz = c.vz; o.a = c.a;
        o.r = c.r * k;
        o.w = c.w * k;
        o.coreRate = c.coreRate * k;
        o.flashPerMin = c.flashPerMin * k;
        o.hailMm = c.hailMm * k;
        o.baseY = c.baseY; o.topY = c.baseY + (c.topY - c.baseY) * k; o.elY = c.elY;
        o.anvilBaseY = c.anvilBaseY; o.anvilTopY = c.anvilBaseY + (c.anvilTopY - c.anvilBaseY) * k;
        o.anvilRadius = c.anvilRadius * k; o.anvilDirX = c.anvilDirX; o.anvilDirZ = c.anvilDirZ;
        o.ringX = c.ringX; o.ringZ = c.ringZ;
        o.ringRadius = c.ringRadius * k;
        o.ringStrength = c.ringStrength * k;
        o.coolN = c.coolN * k;
        o.surfaceY = c.surfaceY;
        o.generation = c.generation;
        return o;
    }
}
