package org.realisticworldgen.client.clouds;

/**
 * Clouds thin out with horizontal distance from the camera and are gone at Minecraft's Cloud Distance in blocks.
 * Opacity is 1 out to {@code fadeStart = 0.75 fadeEnd} and falls to 0 at {@code fadeEnd} along a smoothstep.
 * Every style uses this edge for both visibility and planning.
 * <ul>
 *   <li>Styles A and B (packed-face meshes): the far edge is a real opacity (CLOUD-EDGE-FADE.md). The mesh vertex stage
 *       passes the camera-relative horizontal position and the draw's own end ({@link #edgeEnd}: the smaller of the part's
 *       range and the cloud distance end), the fragment stage multiplies {@code color.a} by {@code cloud_edge_fade}. A
 *       draw whose box reaches past {@code 0.75 x end} ({@link #reachesBand}) goes to the blended {@code MESH_EDGE}
 *       pipeline; every other body stays opaque. The temporal fades of CL-9 (patch flips, hand-overs, cross-fades, the
 *       intro ramp) stay a per-pixel dither. On the CPU the planning ranges are capped to {@code fadeEnd}
 *       ({@link #capRange}). Low tiles also account for the reach of cumulus beyond their centre tile.
 *       A part whose whole box lies beyond the edge is not emitted ({@link #beyond}).</li>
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
    /** Bounds of the 26.4.1 Cloud Distance option, in chunks. Clouds Off is a separate setting. */
    private static final int MIN_CLOUD_CHUNKS = 2, MAX_CLOUD_CHUNKS = 128;
    private static final int BLOCKS_PER_CHUNK = 16;
    /** Minimum and multiplier for legacy render-distance fixtures. */
    public static final int MIN_END_CHUNKS = 8;
    public static final int RENDER_DISTANCE_FACTOR = 2;
    /** Fully opaque out to this fraction of the end. */
    public static final double START_FRACTION = 0.75;
    private static final int MAX_CHUNKS = 4096;

    private static volatile double current;
    private static boolean moving;

    private CloudDistanceFade() {}

    /** The range passed to CloudRenderer.prepare is the unscaled Cloud Distance slider value. */
    public static double cloudEnd(int cloudDistanceChunks) {
        return Math.clamp(cloudDistanceChunks, MIN_CLOUD_CHUNKS, MAX_CLOUD_CHUNKS) * BLOCKS_PER_CHUNK;
    }

    /** The former terrain-based distance for fixed-distance previews and regression fixtures. */
    public static double fadeEnd(int renderDistanceChunks) {
        int rd = Math.max(0, Math.min(MAX_CHUNKS, renderDistanceChunks));
        return Math.max(MIN_END_CHUNKS, RENDER_DISTANCE_FACTOR * rd) * (double) BLOCKS_PER_CHUNK;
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
     * The end of one draw's far edge: the smallest positive of the part's {@code range} and the cloud distance end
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

    /** Set the former terrain-based edge immediately for a fixed-distance fixture. */
    public static void setRenderDistance(int renderDistanceChunks) {
        set(fadeEnd(renderDistanceChunks));
    }

    /**
     * Return the moving edge rounded outwards to whole chunks for the backends. On a large decrease, passing the
     * raw slider value to the field and deck limits would cut off visible tiles before the fade reached them.
     */
    static int advanceCloudDistance(int cloudDistanceChunks, long elapsedNanos) {
        double end = advance(cloudEnd(cloudDistanceChunks), elapsedNanos);
        return (int) Math.ceil(end / BLOCKS_PER_CHUNK);
    }

    /** Retained for the terrain-distance fixtures shared with Weather. */
    static void advanceRenderDistance(int chunks, long elapsedNanos) {
        advance(fadeEnd(chunks), elapsedNanos);
    }

    /**
     * Move the edge at a constant ratio per second, even in the paused settings menu. Limit any one frame to a
     * 1/64 change in range. The 0.75..1 smoothstep has maximum slope 6, bounding the opacity step below 0.094
     * at a fixed point. The first frame in a world has no previous edge to preserve.
     */
    private static double advance(double target, long elapsedNanos) {
        double previous = current;
        double end = target;
        if (previous > 0 && previous != target) {
            double ratio = 1 + Math.min(1.0 / 64, Math.max(0, elapsedNanos) / 1e9);
            end = Math.clamp(target, previous / ratio, previous * ratio);
        }
        current = end;
        moving = end != target;
        return end;
    }

    /** Render thread only. Replan at most one fade band apart and once at the settled edge, even while paused. */
    public static boolean needsReplan(double plannedEnd) {
        double end = current;
        return end != plannedEnd && (!moving
                || Math.abs(end - plannedEnd) >= Math.min(SkyTileGrid.RECOMPUTE_BLOCKS, end - fadeStart(end)));
    }

    /** Sets the current fade end in blocks directly; 0 or less turns the fade off. */
    public static void set(double fadeEndBlocks) {
        current = fadeEndBlocks > 0 ? fadeEndBlocks : 0.0;
        moving = false;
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
