package org.realisticworldgen.client.clouds.source;

import java.util.function.DoubleSupplier;

/**
 * CM-1: the holder of the GATE's debug sky. {@code CloudSources} answers {@link #current()} instead of the atmosphere while it
 * is set, and the drift with it. Set by {@code /planetclouds debugsky frozen|rigid|evolving|off} and by the cloud-live fixture
 * through {@link #set}. Render thread (and the fixture's client calls).
 */
public final class DebugSky {
    private DebugSky() {}

    private static volatile DebugSkySource current;

    /** The debug sky, or null when the real sky is shown. */
    public static DebugSkySource current() {
        return current;
    }

    /**
     * Shows a debug sky whose deck base is {@code baseY}, positioned so that the pattern's cumulus edge lies under the camera at
     * ({@code camX}, {@code camZ}) when it is set. The motion starts from zero at the clock's value now.
     */
    public static DebugSkySource set(DebugSkySource.Mode mode, double baseY, double camX, double camZ, DoubleSupplier clock) {
        double[] edge = DebugSkySource.cumulusEdge();
        DebugSkySource s = new DebugSkySource(mode, baseY, edge[0] - camX, edge[1] - camZ, clock);
        current = s;
        return s;
    }

    public static void off() {
        current = null;
    }
}
