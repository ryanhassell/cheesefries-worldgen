package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.client.clouds.source.DebugSky;
import org.realisticworldgen.client.clouds.source.DebugSkySource;

/**
 * The cloud source selector (P2-5, PHASE2-TASKS section 6). {@link #active()} returns the {@link AtmosphereCloudSource} on a
 * planet level ({@link AtmosphereFacade#active}) and no source anywhere else; one instance per level, rebuilt on a level change.
 * The renderer, the cloud shadows and the router's id supplier all call it, so a change of level changes the source id and the
 * router tears its tiles down and dissolves the new sky in. A view that has no frame yet answers {@code ready() == false}
 * (draw nothing), and a tripped client crash guard on a planet level answers no source at all (see
 * {@link #selectsAtmosphere(boolean, boolean)}). Render thread only.
 */
public final class CloudSources {
    private CloudSources() {}

    private static ClientLevel level;
    private static CloudSource source;
    private static final AtmosphereCloudDrift DRIFT = new AtmosphereCloudDrift();
    private static long driftSource;

    /** The selector and its live feed both cache the level. There may be no next cloud prepare to replace them. */
    static void forget() {
        // A debug deck is anchored to the old level and masks both live clouds and wind wisps.
        DebugSky.off();
        source = null;
        level = null;
        DRIFT.reset();
        driftSource = 0;
        statsTick = Double.NaN;
        statsWindX = statsWindZ = statsDriftX = statsDriftZ = 0;
    }

    /**
     * The selection table: only a planet level selects the live atmosphere source, and a tripped crash guard on a planet level
     * selects no source at all. A client crash never brings an old cloud feed back; the sky simply draws no clouds until the
     * next world. Any other level has no source.
     */
    public static boolean selectsAtmosphere(boolean atmosphereActive, boolean guardTripped) {
        return atmosphereActive && !guardTripped;
    }

    /** The atmosphere source id the feed reports: the view's source id mixed with the dimension and the level. */
    public static long atmosphereSourceId(long viewSourceId, String dimension, int levelIdentity) {
        return atmosphereGeometrySeed(viewSourceId, dimension) + levelIdentity;
    }

    /** The server's 64-bit world and atmosphere key, scoped to the dimension on every client. */
    static long atmosphereGeometrySeed(long viewSourceId, String dimension) {
        long h = viewSourceId;
        h = h * 0x9E3779B97F4A7C15L + dimension.hashCode();
        return h * 0x9E3779B97F4A7C15L;
    }

    /**
     * CM-1: shows the GATE's debug sky (null clears it), its deck base {@code baseY} blocks up and the pattern's cumulus edge under
     * ({@code camX}, {@code camZ}). The clock is the client tick plus the partial tick, one value per frame.
     */
    public static void debugSky(DebugSkySource.Mode mode, double baseY, double camX, double camZ) {
        if (mode == null) {
            DebugSky.off();
        } else {
            DebugSky.set(mode, baseY, camX, camZ, CloudSources::debugClock);
        }
    }

    private static double debugClock() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel l = mc.level;
        return l == null ? 0 : l.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    /** The current cloud source, or null without a level. */
    public static CloudSource active() {
        ClientLevel l = Minecraft.getInstance().level;
        if (l == null) {
            return null;
        }
        DebugSkySource debug = DebugSky.current();
        if (debug != null) {
            // CM-1: the GATE's synthetic sky replaces the atmosphere while it is set
            return debug;
        }
        if (!selectsAtmosphere(AtmosphereFacade.active(l), ClientAtmosphereGuard.disabled())) {
            // not a planet level, or the guard tripped on one: no source at all
            if (source != null) DRIFT.reset();
            level = l;
            source = null;
            return null;
        }
        if (l != level || source == null) {
            level = l;
            source = AtmosphereCloudFeed.source();
            DRIFT.reset();
        }
        return source;
    }

    /** Whether the atmosphere cloud source is the selected one (the crash guard's "was the atmosphere involved"). */
    public static boolean atmosphereSelectedForGuard() {
        return source instanceof AtmosphereCloudSource;
    }

    /** The router's id supplier: the active source's id, 0 without a level. */
    public static long activeSourceId() {
        CloudSource s = active();
        return s == null ? 0 : s.sourceId();
    }

    /**
     * The cloud-space drift of the active source at this frame: the integrated camera wind of the atmosphere. Null while there
     * is no source or no data. Calling it twice in a frame is harmless.
     */
    static CloudMotion.Offset drift(ClientLevel l) {
        CloudSource s = active();
        if (s instanceof DebugSkySource d) {
            return new CloudMotion.Offset(d.driftX(), d.driftZ());
        }
        if (s instanceof AtmosphereCloudSource a) {
            if (Minecraft.getInstance().player == null || !a.ready()) {
                return null;
            }
            advanceAtmosphereDrift();
            return new CloudMotion.Offset(DRIFT.x(), DRIFT.z());
        }
        return null;
    }

    /** The integrated cloud-space drift, in blocks, advanced to the current tick (0 without an atmosphere source). */
    static double atmosphereDriftX() {
        advanceAtmosphereDrift();
        return DRIFT.x();
    }

    static double atmosphereDriftZ() {
        advanceAtmosphereDrift();
        return DRIFT.z();
    }

    private static double statsWindX, statsWindZ, statsDriftX, statsDriftZ, statsTick = Double.NaN;

    /**
     * CL-17: the environment half of a [cloudstats] line: the view lag, the steering wind at the player (m/s) and the measured
     * drift speed of the cloud space (blocks/s, from the integrated drift since the last line). Called once per line.
     */
    public static String statsEnvironment() {
        double lag = AtmosphereView.lagTicks();
        double tick = source instanceof AtmosphereCloudSource a ? a.tick() : Double.NaN;
        double wind = Math.hypot(statsWindX, statsWindZ) * 20, drift = Double.NaN;
        if (Double.isFinite(tick) && Double.isFinite(statsTick) && tick > statsTick) {
            drift = Math.hypot(DRIFT.x() - statsDriftX, DRIFT.z() - statsDriftZ) / ((tick - statsTick) / 20.0);
        }
        statsTick = tick;
        statsDriftX = DRIFT.x();
        statsDriftZ = DRIFT.z();
        return String.format(java.util.Locale.ROOT,
                "view %s ticks behind, steering wind %.2f m/s (%.2f, %.2f), drift %s blocks/s",
                Double.isFinite(lag) ? String.format(java.util.Locale.ROOT, "%.0f", lag) : "?", wind,
                statsWindX * 20, statsWindZ * 20, Double.isFinite(drift) ? String.format(java.util.Locale.ROOT, "%.2f", drift) : "?");
    }

    private static void advanceAtmosphereDrift() {
        if (source instanceof AtmosphereCloudSource a && a.ready()) {
            var player = Minecraft.getInstance().player;
            if (player == null) {
                return;
            }
            long id = a.sourceId();
            if (id != driftSource) {
                driftSource = id;
                DRIFT.reset();
            }
            double[] wind = new double[2];
            a.steeringWind(player.getX(), player.getZ(), CloudSource.GROUP_LOW, wind);
            statsWindX = wind[0];
            statsWindZ = wind[1];
            DRIFT.advance(a.tick(), wind[0], wind[1]);
        }
    }

    /** Start the sky with the first usable frame. Rain and sound have separate ramps. */
    static double intro(ClientLevel l) {
        if (DebugSky.current() != null) {
            return 1;
        }
        return source instanceof AtmosphereCloudSource live && live.ready() ? 1 : 0;
    }
}
