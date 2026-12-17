package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;

/**
 * Why a planet level has no healthy atmosphere (LW-2). The atmosphere is the only weather on every planet level; a level
 * whose engine does not run is calm, dry and clear and says why. {@link #reason} is null for a healthy level, and one of
 * the texts below otherwise. The server tells every player of a level with a non-null reason once, in one chat line
 * ({@link AtmosphereJoinLine}); {@link #STARTING} is the transient exception: it is not a fault and sends no line.
 */
public final class AtmosphereGate {
    private AtmosphereGate() {}

    public static final String CUBE = "cube planets have no atmosphere yet (phase 6)";
    public static final String OFF = "weather switched off by -Drwg.atmosphere=off";
    public static final String LATE = "level loaded after server start; weather starts at the next server start";
    public static final String STARTING = "starting";

    /**
     * Installs the gate of the atmosphere packets (every served level, whatever its health) and hooks the join line to the
     * server. Called once from {@link RealisticWorldgen}; it replaces the registration of the removed authority shim.
     */
    public static void register() {
        installPacketGate();
        AtmosphereJoinLine.register();
    }

    /** The packet gate alone: a level is served when it is a planet level with an engine, whatever the engine's health. */
    static void installPacketGate() {
        AtmospherePackets.setAuthorityGate(AtmosphereGate::served);
    }

    /** The reason of a level whose engine failed or is paused until the restart. */
    public static String failed(String cause) {
        return "atmosphere failed: " + cause + "; it is rebuilt after one game hour, or at once with /planet atmosphere restart";
    }

    /** As above, naming the next rebuild ({@link AtmosphereRecovery#retryText}) when the worker has scheduled one (LW-24). */
    public static String failed(String cause, String retry) {
        return retry == null || retry.isEmpty() ? failed(cause) : "atmosphere failed: " + cause + "; " + retry;
    }

    /** Whether the level is a planet level (its chunk generator is the planet generator). */
    public static boolean planet(ServerLevel level) {
        return level != null && level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator;
    }

    /** Whether the level has an atmosphere engine, whatever its health. */
    public static boolean served(ServerLevel level) {
        return planet(level) && AtmosphereService.hasRun(level);
    }

    /** Why the level has no healthy atmosphere, or null (not a planet level, or running). Server thread. */
    public static String reason(ServerLevel level) {
        if (!planet(level)) return null;
        var snapshot = AtmosphereService.snapshot(level);
        return reason(true, AtmosphereService.enabled(), AtmosphereService.serviceStarted(), AtmosphereService.hasRun(level),
                AtmosphereService.skippedReason(level), snapshot == null ? null : snapshot.health(),
                snapshot == null ? null : snapshot.reason(), AtmosphereService.preSnapshotFailure(level),
                AtmosphereService.retryNote(level));
    }

    /** Whether a reason is a fault the players are told about: not null and not the transient {@link #STARTING}. */
    public static boolean fault(String reason) {
        return reason != null && !STARTING.equals(reason);
    }

    /**
     * The decision as a pure function.
     *
     * @param skipped the service's skip text for the level (cube, start failure), or null
     * @param health  the snapshot's health, or null when there is no snapshot yet
     * @param detail  the snapshot's reason
     */
    public static String reason(boolean planet, boolean enabled, boolean serviceStarted, boolean hasRun, String skipped,
                                AtmosphereService.Health health, String detail) {
        return reason(planet, enabled, serviceStarted, hasRun, skipped, health, detail, null);
    }

    /**
     * As above, with {@code preSnapshotFailure}: the cause of an engine that failed before it published a snapshot, or
     * null. Without it that level would read {@link #STARTING} forever and nobody would be told why the sky is calm.
     */
    public static String reason(boolean planet, boolean enabled, boolean serviceStarted, boolean hasRun, String skipped,
                                AtmosphereService.Health health, String detail, String preSnapshotFailure) {
        return reason(planet, enabled, serviceStarted, hasRun, skipped, health, detail, preSnapshotFailure, null);
    }

    /** As above, with {@code retry}: the sentence about the next rebuild of a failed engine, or null (LW-24). */
    public static String reason(boolean planet, boolean enabled, boolean serviceStarted, boolean hasRun, String skipped,
                                AtmosphereService.Health health, String detail, String preSnapshotFailure, String retry) {
        if (!planet) return null;
        if (!enabled) return OFF;
        if (skipped != null) return skipped;
        if (!serviceStarted) return STARTING;
        if (!hasRun) return LATE;
        if (health == null) return preSnapshotFailure != null ? failed(preSnapshotFailure, retry) : STARTING;
        if (health == AtmosphereService.Health.FAILED || health == AtmosphereService.Health.PAUSED_UNTIL_RESTART) {
            return failed(detail == null ? health.name() : detail, retry);
        }
        return null;
    }
}
