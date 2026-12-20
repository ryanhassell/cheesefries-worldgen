package org.realisticworldgen.client.clouds;

/**
 * The cloud distance fade (user request 2026-10-26): clouds thin out with horizontal distance from the camera and are gone
 * at {@code fadeEnd = max(8, 2 x render distance) chunks x 16 blocks}. Opacity is 1 out to {@code fadeStart = 0.75 fadeEnd}
 * and falls to 0 at {@code fadeEnd} along a smoothstep. The law lives here once; every style applies it the cheapest way
 * and routes through this class:
 * <ul>
 *   <li>Styles A and B (packed-face meshes): the far edge is a real opacity (CLOUD-EDGE-FADE.md). The mesh vertex stage
 *       passes the camera-relative horizontal position and the draw's own end ({@link #edgeEnd}: the smaller of the part's
 *       range and the render-distance end), the fragment stage multiplies {@code color.a} by {@code cloud_edge_fade}. A
 *       draw whose box reaches past {@code 0.75 x end} ({@link #reachesBand}) goes to the blended {@code MESH_EDGE}
 *       pipeline; every other body stays opaque. The temporal fades of CL-9 (patch flips, hand-overs, cross-fades, the
 *       intro ramp) stay a per-pixel dither. On the CPU the planning ranges are capped to {@code fadeEnd}
 *       ({@link #capRange}) and a part whose whole box lies beyond it is not emitted ({@link #beyond}), so cloud farther
 *       out is never meshed, uploaded or drawn.</li>
 *   <li>Style C (march): the ray stops at {@code fadeEnd / |dir.xz|}, and every voxel's opacity is multiplied by the same
 *       law at the voxel's ray distance.</li>
 * </ul>
 * The shaders read {@code fadeEnd} from {@code CloudFrame.TimeStyle.w} (0 means no fade). On a settings change
 * the edge starts moving next frame. The same edge drives mesh culling, storm selection and the ray march.
 *
 * <p>Pure (no Minecraft types). The current value is one volatile, set by the router's prepare hook and read by the worker
 * and the style backends; it defaults to 0 (off) so code that never runs under the router is unchanged.
 */
public final class CloudDistanceFade {
    /** The fade never ends nearer than this many chunks. */
    public static final int MIN_END_CHUNKS = 8;
    /** The fade ends at this many render distances. */
    public static final int RENDER_DISTANCE_FACTOR = 2;
    /** Fully opaque out to this fraction of the end. */
    public static final double START_FRACTION = 0.75;
    private static final int MAX_CHUNKS = 4096;

    private static volatile double current;

    private CloudDistanceFade() {}

    /** {@code max(8, 2 x renderDistance) x 16} blocks. A render distance below 0 counts as 0. */
    public static double fadeEnd(int renderDistanceChunks) {
        int rd = Math.max(0, Math.min(MAX_CHUNKS, renderDistanceChunks));
        return Math.max(MIN_END_CHUNKS, RENDER_DISTANCE_FACTOR * rd) * 16.0;
    }

    /** {@code 0.75 x fadeEnd}. */
    public static double fadeStart(double fadeEnd) {
        return START_FRACTION * fadeEnd;
    }

    /**
     * Opacity at a horizontal distance: 1 at or inside the start, 0 at and beyond the end, a smoothstep between. A
     * {@code fadeEnd} of 0 or less means no fade (1). NaN gives 0.
     */
    public static double opacity(double horizontalDistance, double fadeEnd) {
        if (!(fadeEnd > 0)) {
            return 1.0;
        }
        if (Double.isNaN(horizontalDistance)) {
            return 0.0;
        }
        double start = fadeStart(fadeEnd);
        double s = Math.max(0.0, Math.min(1.0, (horizontalDistance - start) / (fadeEnd - start)));
        return 1.0 - s * s * (3.0 - 2.0 * s);
    }

    /**
     * The end of one draw's far edge: the smallest positive of the part's {@code range} and the render-distance end
     * {@code fadeEnd}; 0 when neither is positive (no edge).
     */
    public static double edgeEnd(double range, double fadeEnd) {
        boolean r = range > 0;
        boolean f = fadeEnd > 0;
        if (r && f) {
            return Math.min(range, fadeEnd);
        }
        if (r) {
            return range;
        }
        return f ? fadeEnd : 0.0;
    }

    /**
     * Whether a camera-relative axis-aligned box reaches into the edge band: its farthest horizontal corner lies beyond
     * {@code 0.75 x end}. False when {@code end} is 0 or less (no edge). A draw for which this is false has opacity 1 at
     * every pixel and can stay on the opaque pipeline.
     */
    public static boolean reachesBand(double minX, double minZ, double maxX, double maxZ, double end) {
        if (!(end > 0)) {
            return false;
        }
        double fx = Math.max(Math.abs(minX), Math.abs(maxX));
        double fz = Math.max(Math.abs(minZ), Math.abs(maxZ));
        double start = fadeStart(end);
        return fx * fx + fz * fz > start * start;
    }

    /** Set the edge immediately, for a fresh view or a fixed-distance fixture. */
    public static void setRenderDistance(int renderDistanceChunks) {
        current = fadeEnd(renderDistanceChunks);
    }

    /**
     * Move the edge at a constant ratio per second, even in the paused settings menu. Limit any one frame to a
     * 1/64 change in range. The 0.75..1 smoothstep has maximum slope 6, bounding the opacity step below 0.094
     * at a fixed point. The first frame in a world has no previous edge to preserve.
     */
    static void advanceRenderDistance(int chunks, long elapsedNanos) {
        double target = fadeEnd(chunks);
        double previous = current;
        if (!(previous > 0) || previous == target) {
            current = target;
            return;
        }
        double ratio = 1 + Math.min(1.0 / 64, Math.max(0, elapsedNanos) / 1e9);
        current = Math.clamp(target, previous / ratio, previous * ratio);
    }

    /** Sets the current fade end in blocks directly; 0 or less turns the fade off. */
    public static void set(double fadeEndBlocks) {
        current = fadeEndBlocks > 0 ? fadeEndBlocks : 0.0;
    }

    /** The current fade end in blocks, or 0 when off. */
    public static double fadeEnd() {
        return current;
    }

    /** {@code range} capped to the current fade end (a planning range in blocks); unchanged when the fade is off. */
    public static double capRange(double range) {
        double end = current;
        return end > 0 ? Math.min(range, end) : range;
    }

    /**
     * Whether a camera-relative axis-aligned box lies wholly at or beyond the current fade end horizontally, so nothing
     * of it can be visible. False when the fade is off.
     */
    public static boolean beyond(double minX, double minZ, double maxX, double maxZ) {
        double end = current;
        if (!(end > 0)) {
            return false;
        }
        double dx = gap(minX, maxX);
        double dz = gap(minZ, maxZ);
        return dx * dx + dz * dz >= end * end;
    }

    /** Whether a storm cell (centre distance, radius) has no part within the current fade end; false when off. */
    public static boolean cellBeyond(double centreDistance, double radius) {
        double end = current;
        return end > 0 && centreDistance - Math.max(0.0, radius) >= end;
    }

    /** Distance from the origin to the interval [lo, hi] on one axis. */
    private static double gap(double lo, double hi) {
        if (lo > 0) {
            return lo;
        }
        if (hi < 0) {
            return -hi;
        }
        return 0.0;
    }
}
