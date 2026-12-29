package org.realisticworldgen.client.clouds.style.a;

import org.joml.Matrix4f;
import org.realisticworldgen.client.AtmosphereCloudDrift;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudFadeStats;
import org.realisticworldgen.client.clouds.CloudSmoothing;
import org.realisticworldgen.client.clouds.FarStormScale;
import org.realisticworldgen.client.clouds.LowDeck;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.CloudMeshHash;
import org.realisticworldgen.client.clouds.gpu.CloudPixelNoise;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The render-thread side of style A (CLOUD-RENDERER.md 1.4, 1.5, 1.7, 1.9 and 2.1, task CR12): which meshes are on the
 * GPU, how each one fades, and what to draw this frame with which model matrix.
 *
 * <p><b>Objects and slots.</b> Every part of a built tile or storm ({@link StyleAPart}) is an object keyed by its job key
 * and part kind. An object holds a <em>current</em> slot and, during a level-of-detail hand-over, an <em>old</em> one. A
 * slot is one {@link TileStore} entry under a handle that is unique for the whole process (the store is shared, and a
 * second backend during a style switch must never write over this one's meshes).
 *
 * <p><b>Rebuilds and the dissolve</b> (design 1.9, CLOUD-SMOOTHING.md R1). Every fade runs on game time plus partial tick, so it lasts
 * the same wall time at 30 and at 144 fps:
 * <ul>
 *   <li>A rebuild at the same level is offered under the current handle: the store swaps it in at a frame boundary, with no
 *       fade (the geometry differs by at most a layer per cloud). Only when the object's previous swap was at least
 *       {@link CloudSmoothing#SAME_LEVEL_FADE_MIN_GAP_TICKS} ticks ago (an outer tile) and the mesh really changed does it go
 *       to a new handle and cross-fade over {@link CloudSmoothing#FADE_IN_TICKS} ticks.</li>
 *   <li>A rebuild at another level goes to a new handle and cross-fades over {@link CloudSmoothing#LOD_FADE_TICKS} ticks.</li>
 *   <li>In a cross-fade the new version keeps a pixel when the screen noise there is below the level {@code t}, and the
 *       old one keeps it when the noise is at or above {@code t} (the complementary dither, carried by
 *       {@code ColorModulator.g = 0}), so a face present in both versions is drawn exactly once per pixel at every {@code t}
 *       (CL-9: a fine per-pixel see-through fade, never cell-sized squares). At most two versions of an object exist.</li>
 *   <li>A new object fades in from nothing over {@link CloudSmoothing#FADE_IN_TICKS} ticks, once it is on the GPU.</li>
 *   <li>An object whose part comes back empty, or whose job the worker forgot, fades out over
 *       {@link CloudSmoothing#FADE_OUT_TICKS} ticks, and a rebuild that brings it back turns the fade round from where it is.</li>
 * </ul>
 * The fade level also carries the end of range (1.7): a tile's cumulus over the last 15% of the field range, its decks over
 * the last 15% of the deck range, storms from 24 to 26 km; and the first-data ramp ({@code intro}). Everything multiplies.
 *
 * <p><b>Placement</b> (2.1 and 1.5). A tile part lies in its group's cloud space, so its matrix adds the group's current
 * drift. The cumulus part of each tile also rises by a tiny height that differs between all eight neighbours of a tile, so
 * two clouds of neighbouring tiles that overlap draw their coincident faces in a fixed order instead of flickering. A storm
 * part moves at its cell's velocity from the tick it was built, and stretches by E(d) of its current distance: heights
 * above the drawn base by E and widths by {@code sqrt E}; the part under the base widens only.
 *
 * <p><b>Culling.</b> A part outside the four side planes of the view frustum is not drawn (the far rule keeps every vertex
 * on its eye ray, so the near and far planes do not apply), and only the direction ranges that can face the camera are.
 *
 * <p>Render thread only. Pure apart from JOML; the GPU sits behind {@link TileStore.Gpu}, so this runs in tests.
 *
 * @param <B> the buffer type
 */
public final class StyleAObjects<B> {
    /** Frames a style hand-over waits after the near ring is built (the fades themselves are time-based). */
    public static final int DISSOLVE_FRAMES = 20;
    /** The fair field and the decks dissolve over this last fraction of their range (design 1.7). */
    public static final double RANGE_FADE_FRACTION = 0.15;
    /** Storms dissolve between these distances (design 1.7). */
    public static final double STORM_FADE_START = 24_000, STORM_FADE_END = 26_000;
    /** The height step between neighbouring tiles' cumulus, at least {@link #MIN_BIAS} and this many blocks per block of
     *  distance, so the depth buffer still separates it far away. */
    public static final double BIAS_PER_BLOCK = 2e-5, MIN_BIAS = 0.01;

    /** Handles of every style A slot in the process; never {@code Long.MIN_VALUE} (the probe's key). */
    private static final AtomicLong HANDLES = new AtomicLong(1);

    /** What the frame needs. Drift is per layer group (world = cloud space + drift). A null projection culls nothing. */
    public record View(double camX, double camY, double camZ, double tick, long gameTick, SceneSnapshot.Drift low,
                       SceneSnapshot.Drift mid, SceneSnapshot.Drift high, double fieldRange, double deckRange,
                       double intro, Matrix4f viewProjection) {
        SceneSnapshot.Drift drift(int group) {
            SceneSnapshot.Drift d = group == 0 ? low : group == 1 ? mid : high;
            return d == null ? SceneSnapshot.Drift.ZERO : d;
        }
    }

    /**
     * One draw: the buffer, the model matrix (the shader's {@code TextureMat}), the fade level (the shader's
     * {@code ColorModulator.a}), and the runs of faces to draw as pairs {@code first, count}. {@code edgeEnd} is the end of
     * the draw's far edge in blocks (the shader's {@code ColorModulator.b}; 0 means the frame's fade end) and {@code band}
     * says the draw's box reaches the edge band, so it goes to the blended {@code MESH_EDGE} pipeline (CLOUD-EDGE-FADE.md).
     */
    public record Draw<B>(long handle, B buffer, Matrix4f model, float alpha, int[] runs, int kind, double distance,
                          boolean complement, float upper, int cellX, int cellY, int cellZ, float edgeEnd, boolean band) {
        /** A plain dither draw: it keeps a pixel when its noise is below {@code alpha}. */
        public Draw(long handle, B buffer, Matrix4f model, float alpha, int[] runs, int kind, double distance) {
            this(handle, buffer, model, alpha, runs, kind, distance, false, 1f, 0, 0, 0);
        }

        /** A draw with no edge of its own (end 0, not in the band). */
        public Draw(long handle, B buffer, Matrix4f model, float alpha, int[] runs, int kind, double distance,
                    boolean complement, float upper, int cellX, int cellY, int cellZ) {
            this(handle, buffer, model, alpha, runs, kind, distance, complement, upper, cellX, cellY, cellZ, 0f, false);
        }

        /**
         * The world-cell hash of a tile-local cell (CL-8: {@code CellOrigin} is this draw's {@code cellX, cellY, cellZ}). The
         * shader no longer dithers by it (CL-9: a fade is per pixel, {@link CloudPixelNoise}); it stays as the identity of a
         * cell across re-captures, which the reproducer measures.
         */
        public float hash(int x, int y, int z) {
            return CloudMeshHash.cell(x + cellX, y + cellY, z + cellZ);
        }

        /** The lowest noise this draw keeps (the shader's {@code faceBand.x}): the fade level for the outgoing half of a cross-fade. */
        public float bandLow() {
            return complement ? alpha : 0f;
        }

        /** The noise this draw stays below (the shader's {@code faceBand.y}); above 1 means every noise value. */
        public float bandHigh() {
            return complement ? (upper >= 1 ? CloudPixelNoise.ALL : upper) : (alpha >= 1 ? CloudPixelNoise.ALL : alpha);
        }

        /** Faces this draw sends. */
        public int faces() {
            int n = 0;
            for (int i = 1; i < runs.length; i += 2) {
                n += runs[i];
            }
            return n;
        }
    }

    /**
     * What the shader does with a draw (CL-9): a pixel whose noise {@code n} is in {@code [bandLow, bandHigh)} is kept. A plain
     * draw keeps {@code n < alpha} (every pixel at 1); a complementary draw keeps {@code alpha <= n < upper}. Tests and previews
     * use this to mirror {@code rwg_cloud_mesh.fsh} with {@link CloudPixelNoise#at}.
     */
    public static boolean cellPresent(Draw<?> draw, double noise) {
        return noise >= draw.bandLow() && noise < draw.bandHigh();
    }

    /** The fraction of its cells a draw keeps: its level, or for the outgoing half of a cross-fade what the level leaves. */
    public static double presence(Draw<?> draw) {
        return draw.complement() ? Math.max(0, draw.upper() - draw.alpha()) : draw.alpha();
    }

    private record Key(long key, int kind) {}

    private static final class Slot {
        final long handle;
        PackedTile offeredTile, drawnTile;
        StyleAPart offered, drawn;
        // Only a fresh slot receives a face diff. Keep the unexpanded part for the next capture.
        StyleAPart fadingBounds;
        double heldTick = Double.NaN;
        double deckFadeEnd = Double.NaN;
        Growth growth, initial;
        double[] placedBox;
        boolean retained, handover;
        double baseStep;
        double growthStart = Double.NaN;

        double remaining(double now) {
            return Double.isFinite(growthStart)
                    ? 1 - CloudSmoothing.progress(growthStart, now, CloudSmoothing.LIVE_NEAR_INTERVAL) : 0;
        }
        /** CL-16: the kept, new and ghost face groups of the offered and the drawn tile (null: a plain mesh). */
        LiveHandOver.Groups offeredGroups, drawnGroups;
        /** The range fade it was last placed at (a field write per draw; read only by the CL-17 diagnostic). */
        double lastRangeFade = 1;

        Slot(long handle) {
            this.handle = handle;
        }
    }

    private static final class Obj {
        Slot current, old;
        int lod;
        /** Game time the fade-in began (NaN until the current mesh is on the GPU), and its length in ticks. */
        double fadeStart = Double.NaN, fadeTicks = CloudSmoothing.FADE_IN_TICKS;
        boolean fadingIn;
        /** A fade-out: the object is on its way off screen and is freed when it ends. */
        boolean fadingOut;
        // Freeze the mesh swap while the whole object fades. Reversing the swap would
        // bring back deleted faces and leave shared faces visible until the final frame.
        double outStart, outMix;
        // A returning object resumes its swap and restores coverage independently.
        double returnStart = Double.NaN;

        void shiftGrowth(double delta) {
            if (Double.isFinite(current.growthStart)) current.growthStart += delta;
            if (old != null && Double.isFinite(old.growthStart)) old.growthStart += delta;
        }

        double returnLevel(double clock) {
            return Double.isNaN(returnStart) ? 1
                    : CloudSmoothing.progress(returnStart, clock, CloudSmoothing.FADE_IN_TICKS);
        }

        /** Game time of the last rebuild that changed the mesh (or the object's birth). */
        double lastSwap;
        /** The range fade (0..1) it was last drawn at: how far from its range edge it was (CL-17 diagnostic). */
        double lastRangeFade = 1;
    }

    private final Map<Key, Obj> objects = new LinkedHashMap<>();
    private final LowDeck.Probe deckProbe = new LowDeck.Probe();

    /** Read the GPU-resident version, without consulting the worker's mutable map or the view frustum. */
    public LowDeck lowDeck(View view, boolean merged) {
        if (view == null) return deckProbe.read(null, 0, 0);
        int group = merged ? CloudSource.GROUP_MID : CloudSource.GROUP_LOW;
        var drift = view.drift(group);
        double x = view.camX() - drift.x(), z = view.camZ() - drift.z();
        var tile = SkyTileGrid.tileOf(group, x, z);
        Obj obj = objects.get(new Key(SkyTileGrid.id(tile), StyleAPart.DECK));
        StyleAPart part = obj == null || obj.current == null ? null : obj.current.drawn;
        if (part == null && obj != null && obj.old != null) part = obj.old.drawn;
        return deckProbe.read(part == null ? null : part.mesh(), x, z);
    }
    /** The game time of the last frame: a fade that starts between frames starts then. */
    private double clock;

    static final class Blend<B> {
        static final int HANDOVER_HEIGHT = 448;
        final long key;
        final float fraction;
        final boolean handover;
        final List<Draw<B>> before = new ArrayList<>(2), after = new ArrayList<>(2);

        Blend(long key, float fraction) {
            this(key, fraction, false);
        }

        Blend(long key, float fraction, boolean handover) {
            this.handover = handover;
            this.key = key;
            this.fraction = fraction;
        }
        private double minX = 1, minY = 1, maxX = -1, maxY = -1;
        private double lowerLimit = -1, upperLimit = 1;

        // Project the two actual boxes, including the foot, before any crop.
        // Radial compression keeps directions. A box across the eye can fill the screen.
        void include(View v, double[] box) {
            var m = v.viewProjection();
            for (int i = 0; i < 8; ++i) {
                double x = box[(i & 1) * 3] - v.camX();
                double y = box[1 + ((i >> 1) & 1) * 3] - v.camY();
                double z = box[2 + (i >> 2) * 3] - v.camZ();
                double w = m.m03() * x + m.m13() * y + m.m23() * z + m.m33();
                if (handover && w <= 0) {
                    // For a lower clip plane y >= k*w, a negative w requires
                    // k >= y/w. Keep the tighter front bound only if every
                    // corner behind the eye also satisfies it. Reverse for top.
                    minX = -1;
                    maxX = 1;
                    double yClip = m.m01() * x + m.m11() * y + m.m21() * z + m.m31();
                    if (w < 0) {
                        lowerLimit = Math.max(lowerLimit, yClip / w);
                        upperLimit = Math.min(upperLimit, yClip / w);
                    } else {
                        if (yClip < 0) minY = -1;
                        if (yClip > 0) maxY = 1;
                    }
                    continue;
                }
                if (!(w > 0)) {
                    minX = minY = -1;
                    maxX = maxY = 1;
                    return;
                }
                double sx = (m.m00() * x + m.m10() * y + m.m20() * z + m.m30()) / w;
                double sy = (m.m01() * x + m.m11() * y + m.m21() * z + m.m31()) / w;
                minX = Math.min(minX, sx);
                minY = Math.min(minY, sy);
                maxX = Math.max(maxX, sx);
                maxY = Math.max(maxY, sy);
            }
        }

        boolean withinBudget(Crop crop) {
            // Limit both fill and magnification to 1.5x per axis.
            return !handover || (crop.width() <= crop.targetWidth() * 3 / 2
                    && crop.height() <= crop.targetHeight() * 3 / 2);
        }

        Crop crop(int screenWidth, int screenHeight) {
            int w = Math.min(screenWidth, 1280), h = Math.min(screenHeight, handover ? HANDOVER_HEIGHT : 896);
            int left = pixel(minX, screenWidth, -6), right = pixel(maxX, screenWidth, 6);
            int bottom = pixel(minY < lowerLimit ? -1 : minY, screenHeight, -6);
            int top = pixel(maxY > upperLimit ? 1 : maxY, screenHeight, 6);
            int width = extent(right - left, w, screenWidth);
            int height = extent(top - bottom, h, screenHeight);
            int x = Math.clamp((right + left - width) / 2, 0, screenWidth - width);
            int y = Math.clamp((top + bottom - height) / 2, 0, screenHeight - height);
            return new Crop(x, y, width, height, w, h);
        }

        private static int pixel(double ndc, int size, int guard) {
            return Math.clamp((int) Math.round((.5 + .5 * Math.clamp(ndc, -1, 1)) * size) + guard, 0, size);
        }

        // Keep full pixel density on small clouds. Above the target size, change
        // sampling in eighths, never allocating a new texture as the storm moves.
        private static int extent(int pixels, int target, int screen) {
            int step = Math.max(1, target / 8);
            return Math.min(screen, Math.max(target, (pixels + step - 1) / step * step));
        }
    }

    record Crop(int x, int y, int width, int height, int targetWidth, int targetHeight) {
        Matrix4f capture(int w, int h, Matrix4f vp) {
            return new Matrix4f().translation((w - width - 2f * x) / width, (h - height - 2f * y) / height, 0)
                    .scale((float) w / width, (float) h / height, 1).mul(vp);
        }

        Matrix4f restore(int w, int h) {
            return new Matrix4f().translation((width + 2f * x - w) / w, (height + 2f * y - h) / h, 0)
                    .scale((float) width / w, (float) height / h, 1);
        }

    }

    private Blend<B> blend;

    Blend<B> blend() { return blend; }
    private double lastWeather = Double.NaN, beforeJump = Double.NaN, afterJump = Double.NaN;
    private long handOverFaces, handOverChanged, handOverNanos, handOverNanosMax, diffs;
    private long accepted, released, crossFades, handOvers, culled, drawn, droppedLive;
    /** CL-17: the whole-object fades by cause, counted only while {@code /planetclouds stats} is on. */
    private final CloudFadeStats.Tally tally = new CloudFadeStats.Tally();
    /** True while the source is live (CR22): every same-level rebuild cross-fades and a rebuild during a fade is dropped. */
    private boolean live;
    private boolean withoutShells;
    // A newly visible live tile is immediate. An already surveyed, empty
    // mid tile developing rain is a weather change, even with no old buffer.
    private final java.util.HashSet<Long> clearBanks = new java.util.HashSet<>();

    /** Sets whether the cloud source is {@link org.realisticworldgen.client.clouds.CloudSource#live() live}; call before {@link #accept}. */
    public void live(boolean live) {
        if (this.live != live) resetMotion();
        this.live = live;
    }

    private void resetMotion() {
        clearBanks.clear();
        withoutShells = false;
        lastWeather = beforeJump = afterJump = Double.NaN;
    }

    // The timeline can re-anchor across a skipped night while still showing the pre-sleep storms.
    // Allow normal slewing and long gaps between draws when game time advanced with weather.
    private void trackMotion(View view) {
        if (!live) return;
        double step = view.tick() - lastWeather;
        double elapsed = Math.max(0, view.gameTick() - Math.floor(clock));
        if (step < -1 || step > elapsed * AtmosphereTimeline.SLEW_MAX + AtmosphereCloudDrift.MAX_STEP_TICKS) {
            beforeJump = lastWeather;
            afterJump = view.tick();
        }
        lastWeather = view.tick();
    }

    /**
     * Called only for a hidden replacement backend. Wait for the store to upload its first meshes, then
     * finish their invisible entrance fades before the switch. Live replacements still blend with their resident predecessor.
     */
    public boolean finishWarmup() {
        for (Obj obj : objects.values()) {
            if (obj.current.drawn == null) return false;
        }
        for (Obj obj : objects.values()) {
            if (obj.old == null && obj.current.drawnGroups == null) obj.fadingIn = false;
        }
        return true;
    }

    /** CM-3: told the tile key of a rebuild dropped because a fade was still running, so the map-driven tile is rebuilt again. */
    private java.util.function.LongConsumer onDropped;

    public void onDropped(java.util.function.LongConsumer sink) {
        this.onDropped = sink;
    }

    /** Rebuilds a live source dropped because a fade was still running. */
    public long droppedLive() {
        return droppedLive;
    }

    /** Handles of the next slots, for tests. */
    static long peekHandle() {
        return HANDLES.get();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Builds in, objects out
    // ---------------------------------------------------------------------------------------------------------------

    /** Takes one finished build (prepare hook: no pass open, since it may free buffers). */
    public void accept(StyleABuild build, TileStore<B> store, TileStore.Gpu<B> gpu) {
        if (build == null) {
            return;
        }
        accepted++;
        if (live && retain(build)) return;
        boolean forming = false;
        if (live && withoutShells && (build.key() >>> 62) == CloudSource.GROUP_MID) {
            if (build.parts().isEmpty()) clearBanks.add(build.key());
            else forming = clearBanks.remove(build.key());
        }
        Obj tower = null, foot = null;
        boolean[] present = new boolean[StyleAPart.KINDS];
        for (StyleAPart part : build.parts()) {
            if (part == null || part.kind() < 0 || part.kind() >= StyleAPart.KINDS || part.faces() == 0) {
                continue;
            }
            present[part.kind()] = true;
            tally.add(CloudFadeStats.Cause.REBUILT);
            Key key = new Key(build.key(), part.kind());
            Obj obj = objects.get(key);
            // A dirty tile can recur every 60 ticks. Its 60-tick face fade starts only after upload.
            // Allow four ticks of render/upload overlap without truncating the resident fade.
            boolean nextDeck = live && part.kind() == StyleAPart.DECK && obj != null && obj.lod == part.lod()
                    && obj.fadingIn && !obj.fadingOut && obj.old == null && Double.isNaN(obj.returnStart)
                    && obj.current.drawnGroups != null && obj.current.drawn == obj.current.offered
                    && clock >= obj.fadeStart + obj.fadeTicks - 4;
            if (nextDeck && sameMesh(obj.current.drawn, part)) continue;
            // A delayed upload may still own the old buffer at the next capture.
            // Only a single surface is on screen here, so hand it forward once
            // the vertical join is settled instead of dropping a full interval.
            boolean advance = live && obj != null && obj.old != null && obj.fadingIn
                    && clock - obj.current.growthStart >= Growth.VERTICAL_TICKS && obj.returnLevel(clock) >= 1
                    && obj.current.drawn != null && Growth.regularCapture(obj.current.drawn, part);
            if (obj == null) {
                obj = new Obj();
                obj.current = new Slot(HANDLES.getAndIncrement());
                obj.lod = part.lod();
                // A newly visible live tile has no predecessor to blend with. Draw it
                // on the first upload, including when the camera outruns the worker.
                obj.fadingIn = !live || forming;
                obj.fadeTicks = CloudSmoothing.FADE_IN_TICKS;
                obj.lastSwap = clock;
                objects.put(key, obj);
                tally.add(CloudFadeStats.Cause.NEW);
                CloudFadeStats.flips(CloudFadeStats.Cause.NEW, part.faces());
            } else if (obj.fadingOut) {
                // The part is back while it was fading out: turn the fade round from the level it has reached.
                double level = 1 - CloudSmoothing.progress(obj.outStart, clock, CloudSmoothing.FADE_OUT_TICKS);
                obj.fadingOut = false;
                obj.fadingIn = true;
                obj.fadeTicks = CloudSmoothing.FADE_IN_TICKS;
                obj.returnStart = clock - level * obj.fadeTicks;
                obj.fadeStart = clock - obj.outMix * obj.fadeTicks;
                obj.lod = part.lod();
                obj.lastSwap = clock;
                tally.add(CloudFadeStats.Cause.RETURN);
                CloudFadeStats.flips(CloudFadeStats.Cause.RETURN, part.faces());
                // Resume the shape independently of the returning coverage, even
                // when the old buffer had already retired before the interruption.
                obj.shiftGrowth(clock - obj.outStart);
                // Keep the resident hand-over groups when the same mesh comes back.
                if (obj.current.drawn == obj.current.offered && sameMesh(obj.current.drawn, part)) continue;
                if ((obj.current.retained || obj.current.remaining(clock) > 0) && obj.current.drawn != null) {
                    // A newer capture arrived during retirement. Keep the resident
                    // surface until that replacement uploads, as on a normal swap.
                    release(store, gpu, obj.old);
                    obj.old = obj.current;
                    obj.current = new Slot(HANDLES.getAndIncrement());
                    obj.fadeStart = Double.NaN;
                    if (part.kind() == StyleAPart.STORM) tower = obj;
                    if (part.kind() == StyleAPart.STORM_FOOT) foot = obj;
                }
            } else if (!advance && !nextDeck && live && obj.current.drawn != null && part.lod() == obj.lod
                    && (obj.old != null || obj.fadingIn)) {
                // A live source changes cover all the time: a rebuild that lands while the last one is still fading in
                // would swap the half-faded mesh hard. The next rebuild is at most LIVE_NEAR_INTERVAL ticks away.
                droppedLive++;
                tally.add(CloudFadeStats.Cause.DROPPED_LIVE);
                if (onDropped != null) {
                    onDropped.accept(build.key());
                }
                continue;
            } else if (advance || (obj.current.drawn != null && (part.lod() != obj.lod || crossFadesSameLevel(obj, part)))) {
                // A new version to fade to: the mesh on screen fades out as the new one fades in. A hand-over still
                // running is cut short, so at most two versions of an object exist.
                boolean level = part.lod() != obj.lod;
                // A face diff puts every outgoing face under the new transform. Moving cells need both
                // transforms during the fade or their old faces jump back to the previous capture position.
                LiveHandOver.Result handOver = null;
                if (!level && sharesTransform(obj.current.drawn, part) && obj.current.remaining(clock) == 0) {
                    long diffStart = System.nanoTime();
                    handOver = LiveHandOver.diff(obj.current.drawnTile, obj.current.drawnGroups, part.mesh());
                    long took = System.nanoTime() - diffStart;
                    handOverNanos += took;
                    handOverNanosMax = Math.max(handOverNanosMax, took);
                    diffs++;
                }
                if (obj.old != null) {
                    release(store, gpu, obj.old);
                }
                obj.old = obj.current;
                if (nextDeck) obj.old.deckFadeEnd = obj.fadeStart + obj.fadeTicks;
                obj.current = new Slot(HANDLES.getAndIncrement());
                obj.lod = part.lod();
                obj.fadingIn = true;
                obj.fadeStart = Double.NaN;
                obj.fadeTicks = level ? CloudSmoothing.LOD_FADE_TICKS : CloudSmoothing.FADE_IN_TICKS;
                obj.lastSwap = clock;
                if (handOver == null) {
                    if (live) {
                        if (part.kind() == StyleAPart.STORM) tower = obj;
                        if (part.kind() == StyleAPart.STORM_FOOT) foot = obj;
                    }
                    crossFades++;
                    tally.add(level ? CloudFadeStats.Cause.LOD : CloudFadeStats.Cause.LIVE_WHOLE);
                    // the outgoing version fades out and the incoming one fades in: every face of both flips
                    CloudFadeStats.flips(level ? CloudFadeStats.Cause.LOD : CloudFadeStats.Cause.LIVE_WHOLE,
                            (obj.old.offered == null ? 0 : obj.old.offered.faces()) + part.faces());
                } else {
                    handOvers++;
                    tally.handOver(handOver.kept() + handOver.changed(), handOver.changed());
                    handOverFaces += handOver.kept() + handOver.changed();
                    handOverChanged += handOver.changed();
                    CloudFadeStats.flips(CloudFadeStats.Cause.HAND_OVER, handOver.changed());
                    if (handOver.removed() > 0) {
                        obj.current.fadingBounds = fadingBounds(obj.old.drawn, part);
                    }
                    offer(store, obj.current, part, handOver);
                    continue;
                }
            } else {
                if (!sameMesh(obj.current.offered, part)) {
                    obj.lastSwap = clock;
                } else {
                    tally.add(CloudFadeStats.Cause.UNCHANGED);
                    if (obj.current.remaining(clock) > 0) continue;
                }
                obj.lod = part.lod();
            }
            offer(store, obj.current, part);
        }
        if (tower != null) {
            // Before retirement the map still includes any departing shelf.
            boolean standalone = !present[StyleAPart.STORM_FOOT]
                    && !objects.containsKey(new Key(build.key(), StyleAPart.STORM_FOOT));
            matchGrowth(tower, foot, standalone);
        }
        for (int kind = 0; kind < StyleAPart.KINDS; kind++) {
            if (!present[kind]) {
                retire(new Key(build.key(), kind), store, gpu, CloudFadeStats.Cause.EMPTY);
            }
        }
    }

    // Keep a mature pair on its advected grid for one capture when the change
    // fits within a few packed cells. Bound against the actual resident geometry.
    private boolean retain(StyleABuild build) {
        if (!withoutShells || build.parts().size() != 2) return false;
        StyleAPart tower = build.parts().getFirst(), foot = build.parts().getLast();
        if (tower == null || foot == null) return false;
        if (tower.kind() != StyleAPart.STORM || foot.kind() != StyleAPart.STORM_FOOT
                || tower.builtTick() != foot.builtTick()) return false;
        Obj body = objects.get(new Key(build.key(), tower.kind()));
        Obj shelf = objects.get(new Key(build.key(), foot.kind()));
        if (!stable(body, tower) || !stable(shelf, foot)) return false;
        StyleAPart prior = body.current.drawn;
        // Leave rigid drift, dissipation and active formation on their original paths.
        int added = tower.faces() - prior.faces();
        if (body.current.growth != null || added <= 0 || added > .12 * prior.faces()
                || prior.builtTick() != shelf.current.drawn.builtTick()
                || Math.min(prior.maxX() - prior.minX(), prior.maxZ() - prior.minZ()) < 8 * prior.mesh().cellX())
            return false;
        body.current.retained = shelf.current.retained = true;
        return true;
    }

    private static boolean stable(Obj obj, StyleAPart b) {
        if (obj == null || obj.old != null || obj.fadingIn || obj.fadingOut || obj.current.retained
                || obj.current.drawn == null || obj.current.drawn != obj.current.offered
                || obj.current.drawnGroups != null || Double.isFinite(obj.current.heldTick)) return false;
        StyleAPart a = obj.current.drawn;
        double dt = b.builtTick() - a.builtTick();
        double grid = a.mesh().cellX(), layer = a.mesh().cellY();
        double limit = b.kind() == StyleAPart.STORM ? 2 * grid : grid;
        return Growth.regularCapture(a, b) && dt <= CloudSmoothing.LIVE_NEAR_INTERVAL + 1
                && b.mesh().cellX() == grid && b.mesh().cellY() == layer
                && Math.abs(b.pivotX() - (a.pivotX() + dt * a.velX())) <= 1
                && Math.abs(b.pivotZ() - (a.pivotZ() + dt * a.velZ())) <= 1
                && Math.abs(b.velX() - a.velX()) * dt <= 1 && Math.abs(b.velZ() - a.velZ()) * dt <= 1
                && Math.abs((b.minX() - b.pivotX()) - (a.minX() - a.pivotX())) <= limit
                && Math.abs((b.maxX() - b.pivotX()) - (a.maxX() - a.pivotX())) <= limit
                && Math.abs((b.minZ() - b.pivotZ()) - (a.minZ() - a.pivotZ())) <= limit
                && Math.abs((b.maxZ() - b.pivotZ()) - (a.maxZ() - a.pivotZ())) <= limit
                && Math.abs(b.minY() - a.minY()) <= 2 * layer && Math.abs(b.maxY() - a.maxY()) <= 2 * layer;
    }

    // A growing storm can more than double its footprint between captures.
    // Match the two moving silhouettes instead of dissolving an entire new
    // outline against empty sky. Use the tower ratio on its shelf as well.
    private record Growth(double x, double z, double dx, double dz,
                          double base, double rise, double height, boolean paced) {
        static final double VERTICAL_TICKS = 24;

        static boolean regularCapture(StyleAPart a, StyleAPart b) {
            // The worker schedules on ticks, but snapshots include a render
            // fraction. Consecutive 80-tick jobs can be 79.82 ticks apart.
            double span = b.builtTick() - a.builtTick();
            return a.lod() == b.lod() && span >= CloudSmoothing.LIVE_NEAR_INTERVAL - 1
                    && span <= 2 * CloudSmoothing.LIVE_NEAR_INTERVAL;
        }

        // Match the outgoing tower bounds relative to its moving pivot. The foot must use
        // the same horizontal map and base, even when its own footprint differs.
        static Growth tower(StyleAPart a, StyleAPart b) {
            double x = (a.maxX() - a.minX()) / (b.maxX() - b.minX());
            double z = (a.maxZ() - a.minZ()) / (b.maxZ() - b.minZ());
            double base = b.mesh().originY(), oldBase = a.mesh().originY();
            return new Growth(x, z,
                    a.minX() - a.pivotX() - x * (b.minX() - b.pivotX()),
                    a.minZ() - a.pivotZ() - z * (b.minZ() - b.pivotZ()),
                    base, oldBase - base, (a.maxY() - oldBase) / (b.maxY() - base),
                    regularCapture(a, b) && x < 1 && z < 1);
        }

        // Transform the old surface into the same moving envelope as the
        // incoming mesh. Undo the native bounds match, then apply this frame's
        // composed growth, including any residual width from an early upload.
        Growth retiring(Growth initial, double progress) {
            double r = 1 - progress, h = verticalWeight(progress, paced);
            double sx = (1 + r * (x - 1)) / initial.x;
            double sz = (1 + r * (z - 1)) / initial.z;
            return new Growth(sx, sz, r * dx - sx * initial.dx, r * dz - sz * initial.dz,
                    initial.base + initial.rise, h * rise - initial.rise,
                    (1 + h * (height - 1)) / initial.height, false);
        }

        Growth foot(StyleAPart a, StyleAPart b) {
            return new Growth(x, z, dx, dz, base, rise, (base + rise - a.minY()) / (base - b.minY()), paced);
        }

        // An early capture may replace a still-expanding surface. Compose the
        // residual transform once at upload, around the same moving pivot.
        Growth from(Growth prior, double remaining) {
            double sx = 1 + remaining * (prior.x - 1), sz = 1 + remaining * (prior.z - 1);
            double h = verticalWeight(1 - remaining, true);
            return new Growth(x * sx, z * sz, dx * sx + remaining * prior.dx, dz * sz + remaining * prior.dz,
                    base, rise + h * prior.rise, height * (1 + h * (prior.height - 1)), paced);
        }

        static double verticalWeight(double progress, boolean paced) {
            double ticks = paced ? CloudSmoothing.LIVE_NEAR_INTERVAL : CloudSmoothing.FADE_IN_TICKS;
            double u = Math.min(1, progress * ticks / VERTICAL_TICKS);
            return 1 - u * u * (3 - 2 * u);
        }

        boolean valid() {
            return x > 0 && z > 0 && height > 0 && Double.isFinite(x + z + height + Math.abs(dx) + Math.abs(dz));
        }
    }

    private static void matchGrowth(Obj tower, Obj foot, boolean standalone) {
        StyleAPart a = tower.old.drawn, b = tower.current.offered;
        // Limit matching to adjacent live captures.
        double span = b.builtTick() - a.builtTick();
        if (!(span > 0 && span <= 2 * CloudSmoothing.LIVE_NEAR_INTERVAL + 1)) return;
        double x = a.maxX() - a.minX(), z = a.maxZ() - a.minZ();
        double nextX = b.maxX() - b.minX(), nextZ = b.maxZ() - b.minZ();
        double oldSpan = Math.max(x, z), newSpan = Math.max(nextX, nextZ);
        // A mature anvil can cross the 10% threshold by growing sideways
        // alone. Refresh with the normal handover and keep the bases together.
        if (a.lod() == b.lod() && Math.min(x, z) >= 8 * a.mesh().cellX()
                && (tower.old.retained || newSpan <= oldSpan * 1.1 || nextX <= x || nextZ <= z)) {
            double step = a.mesh().originY() - b.mesh().originY();
            // A shallow storm can pack entirely above its base. Keep the two
            // copies on one plane here too, or the dissolve splits the same
            // bright edge and alternates depth against the funnel below.
            if (standalone && !tower.old.retained && Growth.regularCapture(a, b)
                    && Math.abs(step) <= a.mesh().cellY() && Double.isNaN(tower.returnStart)) {
                tower.current.baseStep = step;
            } else if (foot != null && foot.old.drawn.builtTick() == a.builtTick()
                    && foot.current.offered.builtTick() == b.builtTick() && Math.abs(step) <= a.mesh().cellY()) {
                tower.current.baseStep = foot.current.baseStep = step;
                // Only compact, expanding pairs. Keep wide anvils, retained
                // refreshes and level changes on the normal two-draw path.
                if (newSpan > oldSpan && newSpan <= 768 && !tower.old.retained
                        && Growth.regularCapture(a, b) && Growth.regularCapture(foot.old.drawn, foot.current.offered)) {
                    tower.current.handover = foot.current.handover = true;
                }
            }
            return;
        }
        if (tower.old.retained || span > 2 * CloudSmoothing.LIVE_NEAR_INTERVAL) return;
        // Skip minor changes in the silhouette. The old mesh is never magnified.
        if (!(oldSpan > 0 && newSpan > oldSpan * 1.1)) return;
        if (a.lod() != b.lod()) {
            // Only match growth clearly larger than edge rounding across
            // the two packed grids. A detail change alone keeps native size.
            double oldCell = a.mesh().cellX(), newCell = b.mesh().cellX();
            if (oldCell == newCell || newSpan - oldSpan <= 2 * Math.max(oldCell, newCell)) return;
        }
        Growth growth = Growth.tower(a, b);
        if (!growth.valid()) return;
        tower.current.growth = growth;
        if (foot != null && foot.old.drawn.builtTick() == a.builtTick()
                && foot.current.offered.builtTick() == b.builtTick()) {
            Growth shelf = growth.foot(foot.old.drawn, foot.current.offered);
            if (shelf.valid()) foot.current.growth = shelf;
        }
    }

    /**
     * Whether a same-level rebuild hands over. A deck is map-driven (CLOUD-MAP.md 2.3): every rebuild of it is a hand-over
     * in which only the changed faces fade, whenever it lands (a running one is cut short), whether or not the source is
     * live; the whole-tile cross-fade stays for a level change and a seam jump (the diff finds the tiles incompatible).
     * Any other part cross-fades when the last swap is old enough, nothing is fading, and the mesh really changed.
     */
    private boolean crossFadesSameLevel(Obj obj, StyleAPart part) {
        if (part.kind() == StyleAPart.DECK) {
            return !sameMesh(obj.current.offered, part);
        }
        return obj.old == null && !obj.fadingIn && !sameMesh(obj.current.offered, part)
                && (live || clock - obj.lastSwap >= CloudSmoothing.SAME_LEVEL_FADE_MIN_GAP_TICKS);
    }

    /** Tiles share their group's drift. Objects move from a build tick and can stretch around a moving pivot. */
    private static boolean sharesTransform(StyleAPart a, StyleAPart b) {
        if (!a.object()) return true;
        return a.velX() == b.velX() && a.velZ() == b.velZ()
                && (a.builtTick() == b.builtTick() || (a.velX() == 0 && a.velZ() == 0))
                && a.pivotX() == b.pivotX() && a.pivotZ() == b.pivotZ()
                && a.stretch() == b.stretch() && a.widenOnly() == b.widenOnly()
                && (!a.stretch() || a.mesh().originY() == b.mesh().originY());
    }

    /** Whether two parts hold the same mesh bytes at the same place: a rebuild that changed nothing never fades. */
    static boolean sameMesh(StyleAPart a, StyleAPart b) {
        if (a == null || b == null || a.lod() != b.lod() || a.kind() != b.kind() || !sharesTransform(a, b)) {
            return false;
        }
        PackedTile x = a.mesh(), y = b.mesh();
        return x.originX() == y.originX() && x.originY() == y.originY() && x.originZ() == y.originZ()
                && x.cellX() == y.cellX() && x.cellY() == y.cellY() && x.cellZ() == y.cellZ()
                && java.util.Arrays.equals(x.body().bytes(), y.body().bytes())
                && java.util.Arrays.equals(x.rim().bytes(), y.rim().bytes());
    }

    // LiveHandOver moves outgoing faces into the new grid by an integer number
    // of cells. Account for any fractional origin change before bounding both
    // sets. Share only the new mesh; the old upload can still be freed at once.
    private static StyleAPart fadingBounds(StyleAPart old, StyleAPart next) {
        PackedTile a = old.mesh(), b = next.mesh();
        double dx = gridShift(a.originX(), b.originX(), b.cellX());
        double dy = gridShift(a.originY(), b.originY(), b.cellY());
        double dz = gridShift(a.originZ(), b.originZ(), b.cellZ());
        return new StyleAPart(next.kind(), b, next.lod(), next.faces(), next.tile(),
                Math.min(old.minX() + dx, next.minX()), Math.min(old.minY() + dy, next.minY()),
                Math.min(old.minZ() + dz, next.minZ()), Math.max(old.maxX() + dx, next.maxX()),
                Math.max(old.maxY() + dy, next.maxY()), Math.max(old.maxZ() + dz, next.maxZ()),
                next.stretch(), next.widenOnly(), next.pivotX(), next.pivotZ(), next.velX(), next.velZ(), next.builtTick());
    }

    private static double gridShift(double old, double next, double size) {
        return next - old + (CloudMeshHash.originCell(old, size) - CloudMeshHash.originCell(next, size)) * size;
    }

    private static <B> void offer(TileStore<B> store, Slot slot, StyleAPart part) {
        offer(store, slot, part, null);
    }

    private static <B> void offer(TileStore<B> store, Slot slot, StyleAPart part, LiveHandOver.Result handOver) {
        PackedTile m = handOver == null ? part.mesh() : handOver.tile();
        PackedTile keyed = new PackedTile(slot.handle, m.body(), m.rim(), m.originX(), m.originY(), m.originZ(),
                m.cellX(), m.cellY(), m.cellZ());
        slot.growth = slot.initial = null;
        slot.retained = slot.handover = false;
        slot.baseStep = 0;
        slot.growthStart = Double.NaN;
        slot.offeredTile = keyed;
        slot.offered = part;
        slot.offeredGroups = handOver == null ? null : handOver.groups();
        store.offer(keyed);
    }

    /** Frees every object of a job the worker forgot (it left the range). */
    public void expire(long key, TileStore<B> store, TileStore.Gpu<B> gpu) {
        clearBanks.remove(key);
        for (int kind = 0; kind < StyleAPart.KINDS; kind++) {
            retire(new Key(key, kind), store, gpu, null);
        }
    }

    /** Starts the fade-out of an object (empty part, or a job the worker forgot); one that never drew is freed at once. */
    private void retire(Key key, TileStore<B> store, TileStore.Gpu<B> gpu, CloudFadeStats.Cause why) {
        Obj obj = objects.get(key);
        if (obj == null || obj.fadingOut) {
            return;
        }
        if (obj.current.drawn == null) {
            // A queued replacement has not reached the screen. Cancel its upload
            // and fade the resident version instead of dropping both at once.
            release(store, gpu, obj.current);
            if (obj.old == null) {
                objects.remove(key);
                return;
            }
            obj.current = obj.old;
            obj.old = null;
            obj.fadingIn = obj.current.deckFadeEnd > clock;
            if (obj.fadingIn) obj.fadeStart = obj.current.deckFadeEnd - obj.fadeTicks;
            obj.current.deckFadeEnd = Double.NaN;
        }
        double level = obj.fadingIn ? obj.fadeStart != obj.fadeStart ? 0 : CloudSmoothing.progress(obj.fadeStart, clock, obj.fadeTicks) : 1;
        CloudFadeStats.Cause leftCause = why != null ? why : obj.lastRangeFade >= CloudFadeStats.INSIDE_FADE
                ? CloudFadeStats.Cause.LEFT_INSIDE : CloudFadeStats.Cause.LEFT_EDGE;
        CloudFadeStats.flips(leftCause, obj.current.offered == null ? 0 : obj.current.offered.faces());
        tally.add(leftCause);
        boolean swapping = obj.old != null || obj.current.drawnGroups != null;
        obj.outMix = swapping ? level : 1;
        level = Math.min(swapping ? 1 : level, obj.returnLevel(clock));
        obj.returnStart = Double.NaN;
        obj.fadingIn = false;
        obj.fadingOut = true;
        obj.outStart = clock - (1 - level) * CloudSmoothing.FADE_OUT_TICKS;
        // outStart may be backdated on a second retirement during a return.
        obj.shiftGrowth(obj.outStart - clock);
    }

    private void release(TileStore<B> store, TileStore.Gpu<B> gpu, Slot slot) {
        if (slot != null) {
            store.release(gpu, slot.handle);
            released++;
        }
    }

    /** Frees everything (source, level or detail change; render thread, no pass open). */
    public void clear(TileStore<B> store, TileStore.Gpu<B> gpu) {
        for (Obj obj : objects.values()) {
            release(store, gpu, obj.current);
            if (obj.old != null) {
                release(store, gpu, obj.old);
            }
        }
        objects.clear();
        resetMotion();
    }

    /**
     * Forgets everything without touching the GPU, for a teardown that may run inside a render pass: the store frees the
     * meshes {@link TileStore#UNSEEN_TICKS} ticks later, since nothing marks them seen any more.
     */
    public void abandon() {
        objects.clear();
        resetMotion();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The frame
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Advances one frame (prepare hook): promotes uploaded meshes, steps the dissolves and frees finished ones, marks
     * every held mesh seen, and returns this frame's draws, nearest first.
     */
    public List<Draw<B>> frame(View view, TileStore<B> store, TileStore.Gpu<B> gpu) {
        return frame(view, store, gpu, null);
    }

    /**
     * As {@link #frame(View, TileStore, TileStore.Gpu)}, and also appends to {@code rims} (when not null) the draws of every
     * part's translucent rim shell (style B, CR15): the {@link TileStore.Part#RIM} mesh with the same model matrix and fade
     * level as its body, only the direction ranges facing the camera, ordered far to near so classic blending composites
     * back to front. Style A's parts have no rims, so for them this is the same frame.
     */
    public List<Draw<B>> frame(View view, TileStore<B> store, TileStore.Gpu<B> gpu, List<Draw<B>> rims) {
        double fraction = Double.isFinite(view.tick()) ? view.tick() - Math.floor(view.tick()) : 0;
        return frame(view, store, gpu, rims, fraction);
    }

    /** Live backends supply the render partial. Weather can slew through a whole tick partway through a game
     * tick, so its fraction would rewind the dissolve. Keep the weather clock for motion and jump detection. */
    public List<Draw<B>> frame(View view, TileStore<B> store, TileStore.Gpu<B> gpu, List<Draw<B>> rims,
                               double gamePartial) {
        return frame(view, store, gpu, rims, gamePartial, null);
    }

    // Optional renderer metadata only. Keep the original draw list and packed
    // geometry intact. An independent new tile must not be confused with the
    // arriving half of a paired replacement or an interrupted retirement.
    List<Draw<B>> frame(View view, TileStore<B> store, TileStore.Gpu<B> gpu, List<Draw<B>> rims,
                        double gamePartial, java.util.Set<Draw<B>> rises) {
        if (rises != null) rises.clear();
        trackMotion(view);
        clock = view.gameTick() + clamp01(gamePartial);
        List<Draw<B>> out = new ArrayList<>();
        withoutShells = rims == null;
        List<Draw<B>> rimOut = rims == null ? null : new ArrayList<>();
        double[] planes = view.viewProjection() == null ? null : sidePlanes(view.viewProjection());
        double intro = clamp01(view.intro());
        blend = null;
        Blend<B> handover = null;
        int stormDraws = 0;
        var it = objects.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Obj obj = entry.getValue();
            // Keep drawing the old face groups until their deadline, even if the next upload is ready.
            boolean finishDeck = obj.old != null && obj.old.deckFadeEnd > clock;
            if (!finishDeck) promote(store, obj.current);
            if (obj.old != null) {
                promote(store, obj.old);
            }
            if (obj.fadingIn && Double.isNaN(obj.fadeStart) && obj.current.drawn != null) {
                obj.fadeStart = clock;
                if (obj.old != null && obj.old.retained && obj.old.drawn != null && obj.old.drawn.lod() == obj.lod && rimOut == null) {
                    // A retained pair has farther to move. Use the spare part of
                    // its interval only when upload time leaves room for it.
                    double available = CloudSmoothing.LIVE_NEAR_INTERVAL - 8 - Math.max(0, clock - obj.lastSwap);
                    obj.fadeTicks = Math.max(obj.fadeTicks, available);
                }
                if (obj.current.growth != null && rimOut == null) {
                    obj.current.initial = obj.current.growth;
                    double remaining = obj.old == null ? 0 : obj.old.remaining(clock);
                    if (remaining > 0) obj.current.growth = obj.current.growth.from(obj.old.growth, remaining);
                    if (obj.current.growth.paced) obj.current.growthStart = clock;
                }
            }
            if (obj.old != null && obj.current.drawn != null && obj.current.drawnGroups != null) {
                // CL-16: the hand-over version carries the outgoing version's vanishing faces itself.
                release(store, gpu, obj.old);
                obj.old = null;
            }
            double t = 1, ceiling = 1;
            if (obj.fadingOut) {
                ceiling = 1 - CloudSmoothing.progress(obj.outStart, clock, CloudSmoothing.FADE_OUT_TICKS);
                if (ceiling <= 0) {
                    it.remove();
                    release(store, gpu, obj.current);
                    release(store, gpu, obj.old);
                    continue;
                }
                t = obj.outMix;
            } else if (obj.fadingIn) {
                t = Double.isNaN(obj.fadeStart) ? 0 : CloudSmoothing.progress(obj.fadeStart, clock, obj.fadeTicks);
                ceiling = obj.returnLevel(clock);
                if (t >= 1 && ceiling >= 1) {
                    obj.returnStart = Double.NaN;
                    obj.fadingIn = false;
                    obj.current.fadingBounds = null;
                    if (obj.old != null) {
                        release(store, gpu, obj.old);
                        obj.old = null;
                    }
                }
            }
            store.markSeen(obj.current.handle, view.gameTick());
            if (obj.old != null) store.markSeen(obj.old.handle, view.gameTick());
            // Matched live growth has one surface. Until upload keep the resident geometry.
            // Then deform the replacement from the old envelope, never splitting pixels or
            // blending two copies of the physical edge. Retirement freezes t as before.
            // Spend the full live interval on horizontal motion without retaining
            // the old buffer or delaying the next worker result. Vertical motion
            // still finishes after 24 ticks.
            double now = obj.fadingOut ? obj.outStart : clock;
            double left = rimOut == null ? obj.current.remaining(now) : 0;
            double previous = rimOut == null && obj.old != null ? obj.old.remaining(now) : 0;
            Growth growth = rimOut == null && (obj.old != null || left > 0) ? obj.current.growth : null;
            int first = out.size();
            if (finishDeck) {
                double tail = CloudSmoothing.progress(obj.old.deckFadeEnd - obj.fadeTicks, clock, obj.fadeTicks);
                draw(view, store, obj.old, tail, 1, intro, false, planes, out, rimOut, null, tail, 0);
                obj.lastRangeFade = obj.old.lastRangeFade;
            } else if (growth != null) {
                Slot visible = obj.old == null || (t > 0 && obj.current.drawn != null) ? obj.current : obj.old;
                double remaining = visible == obj.current ? left : previous;
                int next = out.size();
                draw(view, store, visible, 1, ceiling, intro, false, planes, out, null,
                        visible == obj.current || remaining > 0 ? visible.growth : null, remaining > 0 ? 1 - remaining : t, 0);
                obj.lastRangeFade = visible.lastRangeFade;
                // Only a fully covered body can be composited here. Intro,
                // range and retirement keep their ordinary one-surface fades.
                double progress = remaining > 0 ? 1 - remaining : t;
                double ticks = growth.paced ? CloudSmoothing.LIVE_NEAR_INTERVAL : CloudSmoothing.FADE_IN_TICKS;
                float weight = (float) (progress * ticks / Growth.VERTICAL_TICKS);
                long key = entry.getKey().key();
                if (view.viewProjection() != null && obj.old != null && visible == obj.current
                        && visible.initial != null && weight > 0 && weight < 1 && ceiling == 1 && intro == 1
                        && out.size() == next + 1 && out.get(next).alpha() == 1 && out.get(next).distance() < 2048
                        && (blend == null || (blend.key == key && blend.fraction == weight))) {
                    if (blend == null) blend = new Blend<>(key, weight);
                    int index = blend.before.size();
                    draw(view, store, obj.old, 1, 1, 1, false, planes, blend.before, null,
                            growth.retiring(visible.initial, progress), 0, 0);
                    if (blend.before.size() > index) {
                        blend.include(view, visible.placedBox);
                        blend.include(view, obj.old.placedBox);
                        blend.after.add(out.get(next));
                    }
                }
            } else {
                double step = rimOut == null && obj.old != null ? obj.current.baseStep : 0;
                draw(view, store, obj.current, t, ceiling, intro, false, planes, out, rimOut, null, t, step * (1 - t));
                if (rises != null && rimOut == null && intro == 1 && ceiling == 1 && obj.fadingIn
                        && !obj.fadingOut && Double.isNaN(obj.returnStart) && obj.old == null
                        && obj.current.drawnGroups == null && out.size() == first + 1) {
                    Draw<B> d = out.get(first);
                    if (d.kind() == StyleAPart.DECK && !d.complement() && d.alpha() > 0 && d.alpha() < 1) rises.add(d);
                }
                obj.lastRangeFade = obj.current.lastRangeFade;
                if (obj.old != null && t < 1) {
                    draw(view, store, obj.old, t, ceiling, intro, true, planes, out, rimOut,
                            previous > 0 ? obj.old.growth : null, 1 - previous, -step * t);
                    if (obj.current.handover && live && rimOut == null && view.viewProjection() != null
                            && intro == 1 && ceiling == 1
                            && !obj.fadingOut && Double.isNaN(obj.returnStart)
                            && obj.current.drawn == obj.current.offered && out.size() == first + 2
                            && !Double.isFinite(obj.old.heldTick) && !Double.isFinite(obj.current.heldTick)
                            && obj.current.placedBox[1] > view.camY() && obj.old.placedBox[1] > view.camY()) {
                        Draw<B> next = out.get(first), prior = out.get(first + 1);
                        long key = entry.getKey().key();
                        if (near(next) && near(prior) && !next.complement() && prior.complement()
                                && next.alpha() == prior.alpha()
                                && (handover == null || (handover.key == key && handover.fraction == (float) t))) {
                            // Ranks stay snapped for the direct fallback. Real alpha can
                            // advance every frame without double steps at rank boundaries.
                            if (handover == null) handover = new Blend<>(key, (float) t, true);
                            handover.include(view, obj.current.placedBox);
                            handover.include(view, obj.old.placedBox);
                            handover.after.add(next);
                            handover.before.add(prior);
                        }
                    }
                }
            }
            int kind = entry.getKey().kind();
            if (kind == StyleAPart.STORM || kind == StyleAPart.STORM_FOOT) {
                // Preserve the complete-pair decision even when a direct draw cannot contribute.
                stormDraws += out.size() - first;
                if (planes != null && rimOut == null && growth == null
                        && (handover == null || handover.key != entry.getKey().key())) {
                    for (int i = out.size() - 1; i >= first; i--) {
                        Draw<B> d = out.get(i);
                        Slot slot = d.handle() == obj.current.handle ? obj.current : obj.old;
                        if (d.band() && outsideStormBand(planes, view.camY(), slot.placedBox, d.model(), d.edgeEnd())) {
                            out.remove(i);
                            culled++;
                        }
                    }
                }
            }
        }
        // Growth always wins. Keep the direct list intact for a missing pipeline
        // or atlas. Never resolve a partial pair or mix two storm depths.
        if (blend == null && handover != null && handover.after.size() == 2 && stormDraws == 4) blend = handover;
        out.sort(Comparator.comparingDouble(Draw::distance));
        drawn += out.size();
        if (rimOut != null) {
            rimOut.sort(Comparator.comparingDouble((Draw<B> d) -> d.distance()).reversed());
            rims.addAll(rimOut);
        }
        return out;
    }

    /**
     * The GPU bytes held by this set's meshes, bodies and rims, at their allocated capacity (current and dissolving slots
     * alike): what style B's memory budget counts (CR15, design 2.3).
     */
    public long heldBytes(TileStore<B> store) {
        long bytes = 0;
        for (Obj obj : objects.values()) {
            bytes += slotBytes(store, obj.current);
            if (obj.old != null) {
                bytes += slotBytes(store, obj.old);
            }
        }
        return bytes;
    }

    // The full anvil box can intersect the screen only beyond the horizontal fade.
    // Test the vertical slab inside that radius against each eye plane. A fragment
    // inside the fade has all three vertices within one more cell diagonal, even
    // with radial depth compression. Keep offset planes and grazing cells.
    private static boolean outsideStormBand(double[] planes, double eye, double[] box, Matrix4f m, float edgeEnd) {
        double low = box[1] - eye, high = box[4] - eye;
        if (low <= 0 && high >= 0 || !(edgeEnd > 1)) return false;
        double radius = edgeEnd + Math.sqrt((double) m.m00() * m.m00() + (double) m.m22() * m.m22()) + 1;
        for (int i = 0; i < planes.length; i += 4) {
            if (planes[i + 3] != 0) continue;
            double a = planes[i], b = planes[i + 1], c = planes[i + 2];
            double y = b >= 0 ? high + 1 : low - 1;
            double best = b * y;
            if (best < 0 && best * best > (a * a + c * c) * radius * radius) return true;
        }
        return false;
    }

    private static boolean near(Draw<?> draw) {
        return draw.upper() == 1 && draw.distance() < 512
                && (draw.edgeEnd() <= 0 || draw.distance() < draw.edgeEnd());
    }

    private static <B> long slotBytes(TileStore<B> store, Slot slot) {
        TileStore.Entry<B> entry = slot == null ? null : store.get(slot.handle);
        if (entry == null) {
            return 0;
        }
        return entry.mesh(TileStore.Part.BODY).capacity() + entry.mesh(TileStore.Part.RIM).capacity();
    }

    /** A slot's drawn mesh follows the store: the latest offer once it is uploaded, else what was drawn before. */
    private static <B> void promote(TileStore<B> store, Slot slot) {
        TileStore.Entry<B> entry = store.get(slot.handle);
        if (entry == null) {
            slot.drawn = null;
            slot.drawnTile = null;
            slot.drawnGroups = null;
            return;
        }
        if (entry.placement() == slot.offeredTile && slot.drawnTile != slot.offeredTile) {
            slot.drawnTile = slot.offeredTile;
            slot.drawn = slot.offered;
            slot.heldTick = Double.NaN;
            slot.drawnGroups = slot.offeredGroups;
            if (slot.drawnGroups == null) slot.fadingBounds = null;
        }
    }

    /**
     * One slot's draw at fade progress {@code t}. The incoming (or only) version keeps a cell when its hash is below
     * {@code t} times the combined fade {@code F} (first-data ramp and range fade); the outgoing version of a cross-fade
     * keeps it when the hash is at or above that same snapped level and below {@code F}, so a cell in both is drawn once.
     */
    private void draw(View view, TileStore<B> store, Slot slot, double t, double ceiling, double intro, boolean complement,
                      double[] planes, List<Draw<B>> out, List<Draw<B>> rims, Growth growth, double progress, double baseOffset) {
        StyleAPart part = slot.drawn;
        PackedTile tile = slot.drawnTile;
        if (part == null || tile == null) {
            return;
        }
        TileStore.Entry<B> entry = store.get(slot.handle);
        if (entry == null) {
            return;
        }
        TileStore.Mesh<B> mesh = entry.mesh(TileStore.Part.BODY);
        TileStore.Mesh<B> rim = entry.mesh(TileStore.Part.RIM);
        boolean body = mesh.buffer() != null && mesh.faces() > 0;
        boolean shell = rims != null && rim.buffer() != null && rim.faces() > 0;
        if (!body && !shell) {
            return;
        }
        double tick = view.tick();
        if (live && part.object() && Double.isFinite(afterJump)) {
            // Pin both sides of a fade independently, including a pre-jump capture uploaded late.
            // Only promoting a new mesh releases the hold, even across a second skip.
            if (Double.isNaN(slot.heldTick) && (beforeJump < afterJump
                    ? part.builtTick() < afterJump : part.builtTick() > tick + 1)) {
                slot.heldTick = beforeJump;
            }
            if (Double.isFinite(slot.heldTick)) tick = slot.heldTick;
        }
        // A fading face can still be visible when its replacement is outside
        // the frustum, range or facing mask. Complement draws emit only LIVE.
        StyleAPart bounds = !complement && t < ceiling && slot.fadingBounds != null ? slot.fadingBounds : part;
        Placement p = place(view, bounds, tile, tick, growth, progress, baseOffset);
        slot.lastRangeFade = p.rangeFade;
        if (slot.growth != null || part.kind() == StyleAPart.STORM || part.kind() == StyleAPart.STORM_FOOT) slot.placedBox = p.box;
        // The slider edge is no longer a per-tile dim: the per-pixel law at the draw's own end shapes it (edgeEnd, band). A
        // tile wholly at or past its range is still not drawn; storm objects keep their level fade.
        if (!part.object() && !(p.rangeFade > 0)) {
            return;
        }
        double fade = intro * (part.object() ? p.rangeFade : 1.0);
        // Clip both bands to the retiring object's ceiling. No pixel can change
        // from the new version back to the old one as the coverage shrinks.
        // Fade levels snap to 1/64, and full strength is exactly 1, so the shader keeps every cell.
        float lo = CloudSmoothing.snap(Math.min(t, ceiling) * fade), hi = CloudSmoothing.snap(ceiling * fade);
        LiveHandOver.Groups groups = slot.drawnGroups;
        // A hand-over version (CL-16) draws its kept faces at full strength from the first frame, so it is on screen even
        // while the level is still 0; a plain mesh needs the level.
        if (complement ? !(hi > 0 && lo < hi) : groups != null ? !(hi > 0) : !(lo > 0)) {
            return;
        }
        double minX = p.box[0] - view.camX(), minY = p.box[1] - view.camY(), minZ = p.box[2] - view.camZ();
        double maxX = p.box[3] - view.camX(), maxY = p.box[4] - view.camY(), maxZ = p.box[5] - view.camZ();
        // The cloud distance fade: a part wholly beyond the fade end horizontally is invisible, so it is not drawn at all.
        if (CloudDistanceFade.beyond(minX, minZ, maxX, maxZ)) {
            return;
        }
        if (planes != null && !inside(planes, minX, minY, minZ, maxX, maxY, maxZ)) {
            culled++;
            return;
        }
        // Puffy Voxel has no paired resolve. One placed box bounds the body and its
        // translucent shell, and both shaders discard outside the same horizontal edge.
        boolean storm = part.kind() == StyleAPart.STORM || part.kind() == StyleAPart.STORM_FOOT;
        if (rims != null && storm && planes != null && p.band
                && outsideStormBand(planes, view.camY(), p.box, p.model, (float) p.edgeEnd)) {
            culled++;
            return;
        }
        int mask = TileTransform.visibleDirections(minX, minY, minZ, maxX, maxY, maxZ);
        // The mottle texture follows the same moving grid as the storm faces.
        int cx = CloudMeshHash.originCell(storm ? tile.originX() - part.pivotX() : tile.originX(), tile.cellX());
        int cy = CloudMeshHash.originCell(tile.originY(), tile.cellY());
        int cz = CloudMeshHash.originCell(storm ? tile.originZ() - part.pivotZ() : tile.originZ(), tile.cellZ());
        if (body) {
            emit(out, slot, mesh, groups == null ? null : groups.body(), p, part, mask, complement, lo, hi, cx, cy, cz);
        }
        if (shell) {
            emit(rims, slot, rim, groups == null ? null : groups.rim(), p, part, mask, complement, lo, hi, cx, cy, cz);
        }
    }

    /** The faces of one group: kept, new, ghost, or kept and new together (everything but the ghosts). */
    private static final int KEPT = 0, NEW = 1, GHOST = 2, LIVE = 3;

    /**
     * Adds the draws of one mesh. A plain mesh is one draw. A hand-over mesh (CL-16) is up to three: its kept faces at the
     * full level {@code hi}, its new faces at {@code lo} and its ghosts as the complement between {@code lo} and {@code hi};
     * once {@code lo} has reached {@code hi} it is one draw of everything but the ghosts. The outgoing slot of an older
     * hand-over draws its own non-ghost faces as the complement.
     */
    private void emit(List<Draw<B>> list, Slot slot, TileStore.Mesh<B> mesh, int[] groups, Placement p, StyleAPart part,
                      int mask, boolean complement, float lo, float hi, int cx, int cy, int cz) {
        int[] start = starts(mesh);
        if (groups == null) {
            add(list, slot, mesh, TileTransform.runs(start, mask), p, part, complement, lo, hi, lo, cx, cy, cz);
        } else if (complement) {
            add(list, slot, mesh, groupRuns(start, groups, LIVE, mask), p, part, true, lo, hi, lo, cx, cy, cz);
        } else if (!(lo < hi)) {
            add(list, slot, mesh, groupRuns(start, groups, LIVE, mask), p, part, false, hi, hi, hi, cx, cy, cz);
        } else {
            add(list, slot, mesh, groupRuns(start, groups, KEPT, mask), p, part, false, hi, hi, hi, cx, cy, cz);
            if (lo > 0) {
                add(list, slot, mesh, groupRuns(start, groups, NEW, mask), p, part, false, lo, hi, lo, cx, cy, cz);
            }
            add(list, slot, mesh, groupRuns(start, groups, GHOST, mask), p, part, true, lo, hi, lo, cx, cy, cz);
        }
    }

    private void add(List<Draw<B>> list, Slot slot, TileStore.Mesh<B> mesh, int[] runs, Placement p, StyleAPart part,
                     boolean complement, float level, float hi, float lo, int cx, int cy, int cz) {
        if (runs.length > 0) {
            list.add(new Draw<>(slot.handle, mesh.buffer(), p.model, level, runs, part.kind(), p.distance, complement, hi,
                    cx, cy, cz, (float) p.edgeEnd, p.band));
        }
    }

    /** The runs of one face group over the visible directions, adjacent ranges merged. */
    static int[] groupRuns(int[] start, int[] groups, int which, int mask) {
        int[] out = new int[12];
        int n = 0;
        for (int d = 0; d < PackedFace.DIRECTIONS; d++) {
            if ((mask >> d & 1) == 0) {
                continue;
            }
            int kept = groups[d], added = groups[PackedFace.DIRECTIONS + d];
            int total = start[d + 1] - start[d];
            int from = which == KEPT || which == LIVE ? 0 : which == NEW ? kept : kept + added;
            int to = which == KEPT ? kept : which == NEW || which == LIVE ? kept + added : total;
            int count = Math.min(to, total) - from;
            if (count <= 0) {
                continue;
            }
            int first = start[d] + from;
            if (n > 0 && out[n - 2] + out[n - 1] == first) {
                out[n - 1] += count;
            } else {
                out[n++] = first;
                out[n++] = count;
            }
        }
        return Arrays.copyOf(out, n);
    }

    private static <B> int[] starts(TileStore.Mesh<B> mesh) {
        int[] start = new int[7];
        for (int d = 0; d <= 6; d++) {
            start[d] = mesh.start(d);
        }
        return start;
    }

    /**
     * Where a part is drawn this frame: its model matrix, its drawn box in world blocks, distance and range fade (still
     * computed: the fade statistics read it), the end of its far edge in blocks and whether its box reaches the edge band.
     */
    record Placement(Matrix4f model, double[] box, double distance, double rangeFade, double edgeEnd, boolean band) {}

    /** The edge end and band flag of a box (world blocks) for a part with this {@code range} (0: the part has none). */
    private static Placement edged(View view, Matrix4f model, double[] box, double distance, double fade, double range) {
        double end = CloudDistanceFade.edgeEnd(range, CloudDistanceFade.fadeEnd());
        boolean band = CloudDistanceFade.reachesBand(box[0] - view.camX(), box[2] - view.camZ(), box[3] - view.camX(),
                box[5] - view.camZ(), end);
        return new Placement(model, box, distance, fade, end, band);
    }

    /** The placement of one part (pure; used by the backend's draws and by the preview). */
    static Placement place(View view, StyleAPart part, PackedTile tile) {
        return place(view, part, tile, view.tick(), null, 1, 0);
    }

    private static Placement place(View view, StyleAPart part, PackedTile tile, double tick,
                                   Growth growth, double progress, double baseOffset) {
        double cell = tile.cellX(), layer = tile.cellY();
        if (part.object()) {
            double dt = tick - part.builtTick();
            if (!Double.isFinite(dt)) {
                dt = 0;
            }
            double offX = part.velX() * dt, offZ = part.velZ() * dt;
            double cx = part.pivotX() + offX, cz = part.pivotZ() + offZ;
            double d = Math.hypot(cx - view.camX(), cz - view.camZ());
            double e = FarStormScale.factor(d);
            double vertical = part.stretch() ? e : 1;
            double horizontal = part.stretch() || part.widenOnly() ? Math.sqrt(e) : 1;
            double sx = horizontal, sz = horizontal, y = tile.originY() + baseOffset;
            if (growth != null) {
                // Interpolate the horizontal bounds over the whole swap. Ease the base and
                // height over the original 24-tick transfer, with a shared join on both sides.
                double remaining = 1 - progress;
                double old = Growth.verticalWeight(progress, growth.paced);
                sx *= 1 + remaining * (growth.x - 1);
                sz *= 1 + remaining * (growth.z - 1);
                cx += horizontal * remaining * growth.dx;
                cz += horizontal * remaining * growth.dz;
                vertical *= 1 + old * (growth.height - 1);
                y = growth.base + old * growth.rise + (tile.originY() - growth.base) * vertical;
            }
            Matrix4f model = growth == null ? TileTransform.model(tile.originX() + offX, y, tile.originZ() + offZ, 0, 0,
                    view.camX(), view.camY(), view.camZ(), tile.cellX(), tile.cellY(), tile.cellZ(), vertical, horizontal,
                    (part.pivotX() - tile.originX()) / cell, (part.pivotZ() - tile.originZ()) / cell)
                    : new Matrix4f().translation((float) (cx - view.camX() + (tile.originX() - part.pivotX()) * sx),
                            (float) (y - view.camY()), (float) (cz - view.camZ() + (tile.originZ() - part.pivotZ()) * sz))
                            .scale((float) (cell * sx), (float) (layer * vertical), (float) (tile.cellZ() * sz));
            double[] box = {
                    cx + (part.minX() - part.pivotX()) * sx,
                    y + (part.minY() - tile.originY()) * vertical,
                    cz + (part.minZ() - part.pivotZ()) * sz,
                    cx + (part.maxX() - part.pivotX()) * sx,
                    y + (part.maxY() - tile.originY()) * vertical,
                    cz + (part.maxZ() - part.pivotZ()) * sz};
            double fade = clamp01((STORM_FADE_END - d) / (STORM_FADE_END - STORM_FADE_START));
            return edged(view, model, box, d, fade, 0);
        }
        SkyTileGrid.TileKey key = part.tile();
        int group = key == null ? 0 : key.group();
        SceneSnapshot.Drift drift = view.drift(group);
        double camCloudX = view.camX() - drift.x(), camCloudZ = view.camZ() - drift.z();
        double d = key == null ? 0 : SkyTileGrid.horizontalDistance(key, camCloudX, camCloudZ);
        double range = part.kind() == StyleAPart.FAIR ? view.fieldRange() : view.deckRange();
        // At short sliders even the full field range can end before a visible cloud's centre tile.
        double nearest = part.kind() == StyleAPart.FAIR ? Math.max(0, d - StyleATileMesher.CUMULUS_REACH) : d;
        double fade = range > 0 ? clamp01((range - nearest) / (RANGE_FADE_FRACTION * range)) : 0;
        double bias = 0;
        if (part.kind() == StyleAPart.FAIR && key != null) {
            bias = ((key.tx() & 1) + 2 * (key.tz() & 1) + 1) * Math.max(MIN_BIAS, d * BIAS_PER_BLOCK);
        }
        Matrix4f model = TileTransform.model(tile.originX(), tile.originY() + bias, tile.originZ(), drift.x(), drift.z(),
                view.camX(), view.camY(), view.camZ(), tile.cellX(), tile.cellY(), tile.cellZ());
        double[] box = {part.minX() + drift.x(), part.minY() + bias, part.minZ() + drift.z(),
                part.maxX() + drift.x(), part.maxY() + bias, part.maxZ() + drift.z()};
        return edged(view, model, box, d, fade, range);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Frustum
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The four side planes (left, right, bottom, top) of a camera-relative view-projection matrix, as {@code a, b, c, d}
     * with the inside where {@code a·x + b·y + c·z + d >= 0}.
     */
    static double[] sidePlanes(Matrix4f m) {
        return new double[] {
                m.m03() + m.m00(), m.m13() + m.m10(), m.m23() + m.m20(), m.m33() + m.m30(),
                m.m03() - m.m00(), m.m13() - m.m10(), m.m23() - m.m20(), m.m33() - m.m30(),
                m.m03() + m.m01(), m.m13() + m.m11(), m.m23() + m.m21(), m.m33() + m.m31(),
                m.m03() - m.m01(), m.m13() - m.m11(), m.m23() - m.m21(), m.m33() - m.m31()};
    }

    /** Whether a camera-relative box is not wholly outside one of the side planes (conservative). */
    static boolean inside(double[] planes, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        for (int p = 0; p < planes.length; p += 4) {
            double a = planes[p], b = planes[p + 1], c = planes[p + 2], d = planes[p + 3];
            double x = a >= 0 ? maxX : minX, y = b >= 0 ? maxY : minY, z = c >= 0 ? maxZ : minZ;
            if (a * x + b * y + c * z + d < 0) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** Objects held. */
    public int size() {
        return objects.size();
    }

    /** CL-17: this set's whole-object fade counts by cause (counted only while the diagnostic is on). */
    public CloudFadeStats.Tally fadeTally() {
        return tally;
    }

    /** CL-17: what the set holds now, walked only when a diagnostic line is due. */
    public CloudFadeStats.Snapshot fadeSnapshot() {
        int in = 0, out = 0, hand = 0, cross = 0;
        for (Obj obj : objects.values()) {
            if (obj.fadingOut) {
                out++;
            } else if (obj.fadingIn || obj.old != null) {
                if (obj.current.drawnGroups != null || obj.current.offeredGroups != null) {
                    hand++;
                } else if (obj.old != null) {
                    cross++;
                } else {
                    in++;
                }
            }
        }
        return new CloudFadeStats.Snapshot(objects.size(), in, out, hand, cross);
    }

    /** Objects in a level-of-detail hand-over now. */
    public int dissolving() {
        int n = 0;
        for (Obj obj : objects.values()) {
            if (obj.old != null) {
                n++;
            }
        }
        return n;
    }

    public long accepted() {
        return accepted;
    }

    public long released() {
        return released;
    }

    /** CL-16: hand-overs started (a live same-level rebuild whose changed faces alone dither). */
    public long handOvers() {
        return handOvers;
    }

    /** CL-16: faces of those hand-overs (kept, new and ghosts) and the changed ones among them (new and ghosts). */
    public long handOverFaces() {
        return handOverFaces;
    }

    public long handOverChanged() {
        return handOverChanged;
    }

    /** CL-16: render-thread cost of the per-accept diff: mean and worst milliseconds over every same-level accept. */
    public double handOverDiffMeanMillis() {
        return diffs == 0 ? 0 : handOverNanos / 1e6 / diffs;
    }

    public double handOverDiffMaxMillis() {
        return handOverNanosMax / 1e6;
    }

    public long crossFades() {
        return crossFades;
    }

    public long culled() {
        return culled;
    }

    /** Draws handed out since construction. */
    public long draws() {
        return drawn;
    }

    private static double clamp01(double v) {
        return v > 0 ? (v < 1 ? v : 1) : 0;
    }
}
