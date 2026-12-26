package org.realisticworldgen.client.clouds;

import java.util.List;

/**
 * The read-API seam of the cloud renderer (CLOUD-RENDERER design 1.2). Everything the scene needs from the atmosphere
 * comes through here: no style, tile or GPU code reads a level or a frame directly.
 *
 * <p>Heights are absolute Y in blocks, as the physics gives them, from Y −64 to Y 1,266.3. Nothing behind this interface
 * clamps to the build range. Velocities are in blocks per tick for drift ({@link #steeringWind}) and in m/s for storm
 * motion ({@link CloudCell#vx()}).
 *
 * <p>Implementations are called from the render thread only. They may keep scratch state.
 */
public interface CloudSource {
    /** Layer group index of the low slab, for {@link #steeringWind}. */
    int GROUP_LOW = 0;
    /** Layer group index of the mid slab, for {@link #steeringWind}. */
    int GROUP_MID = 1;
    /** Layer group index of the high slab, for {@link #steeringWind}. */
    int GROUP_HIGH = 2;

    /** Changes when the world, dimension or atmosphere source changes. A change clears every cached tile. */
    long sourceId();

    /** Physical cloud variation. Live feeds exclude client-local cache ownership from this seed. */
    default long geometrySeed() { return sourceId(); }

    /** Identity of the held weather window, for callers sampling across frames. Null for static sources. */
    default Object windowIdentity() {
        return null;
    }

    /** Interpolated client tick, with partial ticks, in day ticks of the planet clock. */
    double tick();

    /** False before the first data. The scene then draws nothing (no vanilla clouds). */
    boolean ready();

    /**
     * Fills {@code out} with the layer slabs of one column at (x, z). {@code groundY} is the caller's ground height under
     * that column (the heightmap on either side of the data). A layer with no cover has base = top = the ground.
     */
    void layers(double x, double z, double groundY, LayerStack out);

    /** Capture a tile node. Live sources can share the weather read when the two sampling heights agree. */
    default float layersAndRain(double x, double z, double groundY, LayerStack out) {
        layers(x, z, groundY, out);
        return rainIntensity(x, z);
    }

    /** Adds to {@code out} every convective cell whose centre lies within {@code radius} blocks of (x, z). */
    void cells(double x, double z, double radius, List<CloudCell> out);

    /**
     * The steering wind of one layer group at (x, z), in blocks per tick (m/s divided by 20), written to
     * {@code outXZ[0]} (east) and {@code outXZ[1]} (south). Clouds drift with it.
     */
    void steeringWind(double x, double z, int layerGroup, double[] outXZ);

    /**
     * The rain intensity at (x, z), 0 for dry air and about 1 for steady rain. It blends the haze between the clear and
     * the rain distances (design 1.7).
     */
    float rainIntensity(double x, double z);

    /**
     * True when the cover this source reports changes continuously with time (the live atmosphere, CR22), false for a
     * static or packet-held feed. A live source makes the renderer rebuild tiles no more often than every
     * {@link CloudSmoothing#LIVE_NEAR_INTERVAL} ticks, no less often than every {@link CloudSmoothing#LIVE_OUTER_MAX_INTERVAL},
     * cross-fade every same-level rebuild over {@link CloudSmoothing#FADE_IN_TICKS} ticks, and drop a rebuild that arrives
     * while a fade runs, so no cloud element appears, vanishes or jumps within a frame.
     */
    default boolean live() {
        return false;
    }

    /**
     * The planet's wrap period in blocks into {@code out[0..1]} (x, z); false when cloud space does not wrap (CLOUD-MAP.md
     * 2.10). The cloud map indexes its cells by the canonical coordinate when this is true.
     */
    default boolean wrapSides(double[] out) {
        return false;
    }
}
