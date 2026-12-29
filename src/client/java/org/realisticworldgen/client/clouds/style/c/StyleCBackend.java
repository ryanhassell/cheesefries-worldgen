package org.realisticworldgen.client.clouds.style.c;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;
import org.realisticworldgen.client.ParticleSettings;
import org.realisticworldgen.client.StormFunnelRenderer;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.client.clouds.CloudBackend;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.CloudFrameUniform;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.gpu.CloudMarchFieldUniform;
import org.realisticworldgen.client.clouds.gpu.CloudMarchUniform;
import org.realisticworldgen.client.clouds.gpu.CloudPipelines;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * Style C, "Soft volumetric", on the GPU (CLOUD-RENDERER.md 2.4, 2.5, 2.6 and 1.9; task CR18): the ray-march of
 * {@code rwg_cloud_march.fsh} in {@code prepare}, composited into the scene by {@code rwg_cloud_composite.fsh}.
 *
 * <p><b>Prepare</b> (no render pass open):
 * <ol>
 *   <li><b>Plan</b> ({@link #plan}, no GPU): every {@link StyleCScene#PACK_TICKS} ticks, or when the camera moved
 *       {@link #REPACK_BLOCKS} from the last window, the source is captured on this thread in time slices of about 1 ms
 *       per frame ({@link StyleCScene.SlicedCapture}; a half capture is never used, one more request may wait) and the
 *       finished capture is packed on the shared cloud worker ({@link StyleCScene#pack}); a
 *       finished pack replaces the last one. Every frame the storms are moved, stretched and packed afresh
 *       ({@link StyleCScene#packStorms}), and the march's frame, camera and uniforms are built
 *       ({@link StyleCScene#frame}, {@link StyleCScene#marchValues}, {@link CloudMarchFieldUniform#fill} with the
 *       65,536-block camera frame offset, so {@code AnchorPos + CameraLocal} is {@code CameraPos} in one frame and the
 *       record grid moves with the low group's drift since its pack).</li>
 *   <li><b>Upload</b>: a new pack's layer map and record grid ({@code writeToTexture}), this frame's storm and bubble
 *       textures, the noise atlas once, and the two uniform blocks.</li>
 *   <li><b>March</b>: one full-screen pass of {@code MARCH} into an RGBA16F colour target and an R32F hit-distance target
 *       at half or quarter resolution ({@link StyleCBudget#tier}). Every {@link StyleCBudget#SAMPLE_EVERY_FRAMES} frames
 *       GPU timestamps bracket the atlas-based march. Their medians drive {@link StyleCBudget} from half to quarter
 *       resolution and finally to {@link #fallbackReason()}.</li>
 * </ol>
 *
 * <p>Both modes composite into the vanilla cloud pass with premultiplied alpha and
 * {@code gl_FragDepth} from the hit distance. Vanilla supplies the OIT blit when enabled.
 *
 * <p>Render thread only. Nothing here throws out of a hook on a numeric range; a GPU failure propagates to the router,
 * which drops the backend and falls back (design 2.5).
 */
public final class StyleCBackend implements CloudBackend {
    /** A new window is packed when the camera has moved this far from the last one (well inside the windows' margins). */
    public static final double REPACK_BLOCKS = 512;
    /** The noise atlas's seed (any constant: the atlas is only a texture of value noise). */
    public static final long NOISE_SEED = 0x50F7C10DL;
    /** Timestamp slots: pairs written on sample frames and read back this many samples later. */
    private static final int TIMESTAMP_SLOTS = 4;

    /** One frame's plan: everything the GPU part uploads and draws, built without the GPU. */
    record Plan(StyleCScene.Pack pack, SoftMarchReference.Frame frame, SoftMarchReference.Camera camera,
                CloudMarchUniform.Values march, CloudMarchFieldUniform.Values field, StyleCBudget.Tier tier,
                StyleCScene.Storms storms) {}

    private final StyleABackend.Environment environment;
    private final Executor executor;
    private final Supplier<CloudFrameValues> frameValues;
    private final StyleCBudget budget;
    /** Compare immutable data on the worker. Equality is useful only if the preceding upload actually ran. */
    record Upload(boolean deck, boolean records) {
        static Upload compare(boolean resident, short[] oldPage, short[] page, float[] oldGrid, float[] grid) {
            return new Upload(!resident || !java.util.Arrays.equals(oldPage, page),
                    !resident || !java.util.Arrays.equals(oldGrid, grid));
        }
    }

    private record Completed(StyleCScene.Pack pack, short[] page, StyleCTiers generation, Upload upload) {}
    private Upload upload;

    // A cancelled queued job drops its capture immediately. Keep the queue slot until the worker
    // drains it, even across repeated camera cuts. Never interrupt the shared worker.
    private static final class PackJob extends FutureTask<Completed> {
        volatile boolean drained;

        PackJob(Callable<Completed> work) {
            super(work);
        }

        @Override public void run() {
            try {
                super.run();
            } finally {
                drained = true;
            }
        }
    }

    private PackJob pending;
    private FutureTask<byte[]> noise;
    private final float[] bubbleData = SoftFieldPack.newBubbleTexture();
    private final float[] stormData = SoftStormPack.newStormTexture();
    private StyleCScene.Pack pack;
    private StyleCScene.Pack previous, uploaded;
    private short[] deckData;
    private int deckPage;
    private double handoverTick, lastBlendTick, captureEnd, activeRadius, previousRadius;
    private Object captureWindow;
    private boolean restartedWindow;
    private boolean stormTexturesInitialized;
    private boolean packUploaded, noiseUploaded;
    private long packTick = Long.MIN_VALUE;
    private final StyleCCaptureScheduler<CaptureContext> captures = new StyleCCaptureScheduler<>();
    /** The render-thread time one frame gives the capture; tests set {@link Long#MAX_VALUE} (one frame, as before). */
    long captureSliceNanos = Boolean.getBoolean(SYNC_CAPTURE_PROPERTY) ? Long.MAX_VALUE : CAPTURE_SLICE_NANOS;
    private long captureLogNanos = Long.MIN_VALUE;
    private long captureMaxNanos;
    private int captureSlices;
    /** The game tick the running capture started at, the frame clock the adaptive budget reads, and the stats it logs. */
    private long capStartTick;
    private long lastFrameNanos = Long.MIN_VALUE, frameEmaNanos = 16_000_000L, lastCaptureNanos = DEFAULT_CAPTURE_NANOS;
    private double lastSourceTick = Double.NaN;
    private double heldStormTick = Double.NaN;
    private double captureTicksMax, packAgeLast = Double.NaN, packAgeMax, skewMaxBlocks, budgetMaxNanos;
    private double packCamX, packCamZ;
    private GroundSnapshot ground = GroundSnapshot.EMPTY;
    private long sourceId;
    private boolean haveSource, closed, warnedFallback, loggedStart;
    private long frames, packs;
    private final java.util.concurrent.atomic.AtomicLong packFailures = new java.util.concurrent.atomic.AtomicLong();
    /**
     * CR18 fix round 1: the per-object voxel tiers' books ({@link StyleCTiers}): the records' is only touched by the pack
     * job on the worker (one at a time; a new source starts a new book, the job in flight keeps the old), the storms' on
     * the render thread every frame.
     */
    private StyleCTiers recordTiers = new StyleCTiers();
    private StyleCTiers stormTiers = new StyleCTiers();
    private Plan plan;
    private boolean marched;

    private GpuTexture layerMap, records, bubbles, storms, noiseTex, marchColor, marchHit;
    private GpuTextureView layerMapView, recordsView, bubblesView, stormsView, noiseView, marchColorView, marchHitView;
    private MappableRingBuffer marchUbo, fieldUbo;
    private GpuQueryPool timestamps;
    private boolean timestampsBroken;
    private int sampleIndex;
    private final StyleCBudget.Tier[] slotTier = new StyleCBudget.Tier[TIMESTAMP_SLOTS];
    private final long[] slotDrawMs = new long[TIMESTAMP_SLOTS];

    public StyleCBackend(StyleABackend.Environment environment) {
        this(environment, CloudWorker.sharedExecutor(), CloudStyleRouter::frameValues, weakDevice());
    }

    /** A backend on a given executor, frame values and device class (tests pass manual ones). */
    StyleCBackend(StyleABackend.Environment environment, Executor executor, Supplier<CloudFrameValues> frameValues,
                  boolean weakDevice) {
        if (environment == null || executor == null || frameValues == null) {
            throw new IllegalArgumentException("style C needs an environment, an executor and the frame values");
        }
        this.environment = environment;
        this.executor = executor;
        this.frameValues = frameValues;
        this.budget = new StyleCBudget(weakDevice);
    }

    /** Whether the graphics device is integrated or a CPU device (design 2.4: quarter resolution from the start). */
    static boolean weakDevice() {
        try {
            DeviceType type = RenderSystem.getDevice().getDeviceInfo().type();
            return type != null && ("INTEGRATED".equals(type.name()) || "CPU".equals(type.name()));
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------- prepare ---

    @Override
    public void prepare(CloudStyleRouter.Frame frame) {
        marched = false;
        plan = null;
        if (closed || frame == null) {
            return;
        }
        plan = plan(frame);
        if (plan != null) {
            gpu(frame, plan);
        }
        // No plan, pipeline or noise yet. Keep a missing pass out of the visible sampling clock.
        if (!marched && !timestampsBroken) budget.skippedDraw(frames, System.nanoTime() / 1_000_000L);
        if (org.realisticworldgen.client.clouds.CloudFadeStats.enabled()) {
            org.realisticworldgen.client.clouds.CloudFadeStats.maybeLogNote("C (soft_volumetric)", System.nanoTime(),
                    "no per-object fades (one ray-marched volume re-captured as it is)");
        }
        frames++;
    }

    /** This frame's plan, without the GPU; null when there is nothing to draw (no source, no data, no pack yet). */
    Plan plan(CloudStyleRouter.Frame frame) {
        CloudSource source = environment.source();
        if (source == null) {
            forget();
            return null;
        }
        long id = source.sourceId();
        double sourceTick = source.tick();
        double step = sourceTick - lastSourceTick;
        if (haveSource && (id != sourceId || step < -1)) {
            forget();
        } else if (haveSource && step > org.realisticworldgen.client.AtmosphereCloudDrift.MAX_STEP_TICKS) {
            // A pause or skipped night invalidates pending captures. Keep the displayed
            // field if it still fits, without advancing its storms through the gap.
            if (pack == null) forget();
            else {
                if (Double.isNaN(heldStormTick)) heldStormTick = lastSourceTick;
                invalidateCapture();
            }
        }
        haveSource = true;
        sourceId = id;
        // Never start packing a blank field while waiting for the first weather window.
        if (!source.ready()) return null;
        budget.detail(environment.detail());
        requestNoise();
        double camX = frame.cameraX();
        double camY = frame.cameraY();
        double camZ = frame.cameraZ();
        double renderTick = frame.gameTime() + (double) frame.partialTicks();
        // Server time can repeat a predicted level tick at a smaller partial.
        // Preserve the age of this handover. A real source reset already dropped previous.
        if (previous != null && renderTick < lastBlendTick) handoverTick -= lastBlendTick - renderTick;
        lastBlendTick = renderTick;
        CloudFrameValues values = frameValues.get();
        // High detail casts crepuscular rays out to 14 km, even on a miss. Retain the whole window in that tier.
        double distance = values == null || budget.tier().airLight() ? 0 : values.fadeEnd;
        SceneSnapshot.Drift low = environment.drift(CloudSource.GROUP_LOW);
        if (!Double.isNaN(heldStormTick) && !covers(pack, activeRadius, camX, camZ, low)) forget();
        double visible = values == null ? 0 : Math.max(0, values.fadeEnd);
        // On a teleport, abandon a stale partial read immediately. A round trip may still have a perfectly
        // usable displayed sky, in which case only the pending capture needs replacing.
        if (packTick != Long.MIN_VALUE && Math.hypot(camX - packCamX, camZ - packCamZ) > captureRadius(captureEnd)) {
            if (!covers(pack, activeRadius, camX, camZ, low)) {
                forget();
            } else if (captures.busy()) {
                captures.clear();
                packTick = Long.MIN_VALUE;
            }
        }
        // A packet landing mid-read can split a sky across a row. Allow one restart per pull. At very low FPS
        // a full high-detail capture can outlast every packet, so never discard its retry for the same source.
        if (captures.busy() && !restartedWindow && source.windowIdentity() != captureWindow) {
            captures.clear();
            packTick = Long.MIN_VALUE;
            restartedWindow = true;
        }
        // A movement-triggered refresh may finish before the current transition. Keep both pages until it settles.
        advanceBlend(camX, camZ, low, visible, renderTick);
        boolean transitioning = previous != null && renderTick >= handoverTick
                && renderTick - handoverTick < StyleCDeckBlend.BLEND_TICKS
                && Math.hypot(camX - pack.cameraX, camZ - pack.cameraZ) < activeRadius - REPACK_BLOCKS;
        Completed result = null;
        if (pending != null && pending.drained && (!transitioning || pending.isCancelled())) {
            if (pending.state() == Future.State.FAILED) {
                throw new IllegalStateException("Style C pack failed", pending.exceptionNow());
            }
            if (!pending.isCancelled()) result = pending.resultNow();
            pending = null;
        }
        if (result != null && result.generation() == recordTiers && result.pack().sourceId == sourceId) {
            // On a quick return the completed capture may contain the camera but cut through the horizon.
            // Keep a fully covered local deck while refreshing, without withholding a usable first sky.
            double remaining = captureRadius(captureEnd) - offset(result.pack(), camX, camZ, low);
            if (!(remaining >= 0) || (remaining < visible && covers(pack, activeRadius - visible, camX, camZ, low))) {
                packTick = Long.MIN_VALUE;
            } else {
                previous = result.upload().deck() ? pack : null;
                previousRadius = activeRadius;
                handover(result, renderTick, sourceTick);
                advanceBlend(camX, camZ, low, visible, renderTick);
            }
        }
        lastSourceTick = sourceTick;
        if (pending == null && packDue(frame.gameTime(), camX, camZ)) {
            captures.request();
        }
        // Range is a live setting. A slider reversal during a sliced read can make a wider window unnecessary
        // before the worker returns. A timed refresh can still be queued independently.
        boolean needsWiderCapture = captureEnd > 0 && (distance <= 0 || distance > captureEnd + REPACK_BLOCKS);
        if (!captures.busy() && pending == null && (captures.takeQueued() || needsWiderCapture)) {
            startCapture(source, frame, values);
        }
        advanceCapture(frame.gameTime());
        if (pack == null) {
            return null;
        }
        if (values == null) {
            return null;
        }
        float partial = frame.partialTicks();
        double tick = Double.isFinite(heldStormTick) ? heldStormTick
                : Double.isFinite(sourceTick) ? sourceTick : frame.gameTime() + (double) partial;
        double offX = StyleCScene.frameOffset(camX);
        double offZ = StyleCScene.frameOffset(camZ);
        GroundSnapshot g = ground;
        StyleCScene.Storms st = StyleCScene.packStorms(pack.cells, pack.tick, tick, camX, camY, camZ, offX, offZ,
                pack.groundY, g::groundY, bubbleData, stormData, stormTiers);
        // Reuse the visible axes already sampled by the funnel renderer. No second weather evaluation.
        if (st.written() > 0 && source instanceof AtmosphereCloudSource && !Double.isFinite(heldStormTick)
                && ParticleSettings.tornadoFunnelEnabled()) {
            SoftStormPack.walls(stormData, st.written(), StormFunnelRenderer.feedItems(), partial, offX, offZ,
                    ParticleSettings.tornadoLook() == 4);
        }
        StyleCBudget.Tier tier = budget.tier();
        StyleCScene.Quality quality = new StyleCScene.Quality(tier.stepCap(), tier.rain(), tier.airLight(),
                SoftMarchReference.NOISE_ATLAS);
        SceneSnapshot.Drift mid = environment.drift(CloudSource.GROUP_MID);
        SoftMarchReference.Frame fr = StyleCScene.frame(values, environment.dayTime(partial), pack.rain, pack, st, quality,
                StyleCScene.densityScale(environment.intro()), StyleCScene.deckNoiseShift(mid.x(), camX),
                StyleCScene.deckNoiseShift(mid.z(), camZ), low.x(), low.z());
        double age = renderTick - handoverTick;
        if (age < 0 || age >= StyleCDeckBlend.BLEND_TICKS) previous = null;
        StyleCDeckBlend.apply(fr, deckPage, pack, previous, age);
        float[] inv = new float[16];
        Matrix4f m = frame.viewRotationProjection() == null ? new Matrix4f() : new Matrix4f(frame.viewRotationProjection());
        m.invert().get(inv);
        double[] invD = new double[16];
        for (int i = 0; i < 16; i++) {
            invD[i] = inv[i];
        }
        fr.cumulusTierMap = StyleCScene.cumulusTierMap(pack, fr, camX, camY, camZ);
        SoftMarchReference.Camera cam = StyleCScene.camera(camX, camY, camZ, invD, pack, fr);
        CloudMarchUniform.Values march = StyleCScene.marchValues(inv, camX, camY, camZ, pack, fr);
        CloudMarchFieldUniform.Values field = new CloudMarchFieldUniform.Values();
        CloudMarchFieldUniform.fill(field, fr, pack.records, cam, offX, offZ);
        CloudMarchFieldUniform.setStormRows(field, st.written());
        return new Plan(pack, fr, cam, march, field, tier, st);
    }

    private static boolean covers(StyleCScene.Pack p, double radius, double x, double z, SceneSnapshot.Drift low) {
        return p != null && offset(p, x, z, low) <= radius;
    }

    private static double offset(StyleCScene.Pack p, double x, double z, SceneSnapshot.Drift low) {
        return Math.max(Math.abs(x - p.cameraX - (low.x() - p.driftX)),
                Math.abs(z - p.cameraZ - (low.z() - p.driftZ)));
    }

    // A restricted capture rounds its bounds outwards. Of the one texel reserved by
    // captureRadius, half suffices for linear filtering. Use the remaining half to
    // finish the existing smoothstep before any uncaptured column enters the view.
    // A full atlas can be offset by a whole texel, so keep that margin as well.
    private void advanceBlend(double x, double z, SceneSnapshot.Drift low, double visible, double now) {
        if (previous == null || now < handoverTick) return;
        double band = SoftFieldPack.BLOCKS_PER_TEXEL * .5;
        double end = Math.min(previousRadius + band, SoftMarchScene.WINDOW_HALF_BLOCKS - 3 * band);
        double left = end - (offset(previous, x, z, low) + visible);
        if (!(left > 0)) {
            previous = null;
        } else if (left < band) {
            // Moving back into range must not reverse a partially completed blend.
            handoverTick = Math.min(handoverTick, now - (1 - left / band) * StyleCDeckBlend.BLEND_TICKS);
        }
    }

    private void handover(Completed result, double renderTick, double sourceTick) {
        heldStormTick = Double.NaN;
        activeRadius = captureRadius(captureEnd);
        handoverTick = renderTick;
        upload = result.upload();
        if (upload.deck()) deckPage ^= 1;
        deckData = result.page();
        pack = result.pack();
        packUploaded = false;
        packs++;
        packAgeLast = Double.isFinite(sourceTick) ? Math.max(0, sourceTick - pack.tick) : Double.NaN;
        if (Double.isFinite(packAgeLast)) packAgeMax = Math.max(packAgeMax, packAgeLast);
    }

    private static double captureRadius(double fadeEnd) {
        double radius = fadeEnd > 0 ? fadeEnd + StyleCScene.SlicedCapture.CAPTURE_MARGIN : Double.POSITIVE_INFINITY;
        return Math.min(SoftMarchScene.WINDOW_HALF_BLOCKS, radius) - SoftFieldPack.BLOCKS_PER_TEXEL;
    }

    /** Whether a new window is due: none yet, {@link StyleCScene#PACK_TICKS} ticks passed, or the camera moved far. */
    private boolean packDue(long tick, double camX, double camZ) {
        if (packTick == Long.MIN_VALUE || tick < packTick || tick - packTick >= StyleCScene.PACK_TICKS) {
            return true;
        }
        // Keep elapsed refreshes queued. Recheck travel when the pack returns, since the camera
        // can cross the threshold and come back while this same window is still being sampled.
        if (captures.busy()) return false;
        return pack == null || !(Math.hypot(camX - packCamX, camZ - packCamZ) <= REPACK_BLOCKS);
    }

    /** The render-thread time one frame gives the capture ({@link StyleCScene.SlicedCapture}), in nanoseconds. */
    static final long CAPTURE_SLICE_NANOS = 1_000_000L;
    private static final long CAPTURE_LOG_NANOS = 30_000_000_000L;
    /** A system property that makes the capture run in one frame again (the pre-CL-13 behaviour), for the A/B real frames. */
    public static final String SYNC_CAPTURE_PROPERTY = "realistic_worldgen.cloudSyncCapture";
    /** The most the adaptive budget gives one frame: a slow-frame player pays at most this much on top of the frame. */
    static final long CAPTURE_CAP_NANOS = 4_000_000L;
    /** The capture work assumed before one has been measured (the real client measured about 100 to 145 ms). */
    static final long DEFAULT_CAPTURE_NANOS = 120_000_000L;
    private static final double TICK_NANOS = 50_000_000.0;

    /**
     * The render-thread time a frame gives the running capture: the work left spread over the frames left before the
     * capture is {@link StyleCScene#PACK_TICKS} ticks old, never below {@code minNanos} (so it always progresses) and never
     * above {@code capNanos} (so a slow-frame player pays a bounded amount). At 60 fps this lands near 2 ms (the capture
     * ends in about 20 ticks), at 5 fps it is the cap (the 1 ms of before took 20 seconds).
     *
     * @param workLeftNanos the estimated work still to do
     * @param ticksLeft     ticks until the target age (0 or less: it is already late)
     * @param frameNanos    the recent frame time
     */
    static long adaptiveBudget(long workLeftNanos, double ticksLeft, long frameNanos, long minNanos, long capNanos) {
        double frames = Math.max(1.0, Math.max(0.0, ticksLeft) * TICK_NANOS / Math.max(1L, frameNanos));
        long want = (long) Math.ceil(Math.max(0L, workLeftNanos) / frames);
        return Math.max(minNanos, Math.min(capNanos, want));
    }

    /** The most a drifting layer window can be skewed by a capture lasting {@code ticks}: the fastest wind carries this far. */
    static double maxSkewBlocks(double ticks) {
        return Math.max(0, ticks) * org.realisticworldgen.client.clouds.source.AtmosphereCloudSource.MAX_WIND_MS / 20.0;
    }

    /** What a capture's pack needs that was fixed when the capture started. */
    private record CaptureContext(double lowDriftX, double lowDriftZ, double field, StyleCTiers tiers, long wanted) {
    }

    /**
     * Starts a time-sliced capture (CL-13). Nothing is captured here: the camera, ground and drift are frozen now, and
     * {@link #advanceCapture} reads the source a millisecond per frame until the whole window is done.
     */
    private void startCapture(CloudSource source, CloudStyleRouter.Frame frame, CloudFrameValues values) {
        double camX = frame.cameraX();
        double camZ = frame.cameraZ();
        ground = environment.ground(camX, camZ);
        // The window and the records are aligned to the low group's cloud space at this drift (the frames shift both by
        // the drift since).
        SceneSnapshot.Drift low = environment.drift(CloudSource.GROUP_LOW);
        StyleCScene.SlicedCapture cap = new StyleCScene.SlicedCapture(source, camX, frame.cameraY(), camZ, ground,
                low.x(), low.z());
        captureWindow = source.windowIdentity();
        captureEnd = values == null || budget.tier().airLight() ? 0 : values.fadeEnd;
        if (captureEnd > 0) cap.restrict(values);
        // Cumulus records are filtered by centre. Keep the same travel and slider margin as the captured layers
        // so nearby clouds can extend into view and a short range increase can reuse the pack while paused.
        double field = SkyTileGrid.fieldRange(frame.range());
        if (values != null && values.fadeEnd > 0) field = Math.max(field, captureRadius(captureEnd));
        captures.start(cap, new CaptureContext(low.x(), low.z(), field, recordTiers, sourceId));
        packTick = frame.gameTime();
        capStartTick = frame.gameTime();
        packCamX = camX;
        packCamZ = camZ;
    }

    /** Gives the running capture its slice; a complete one goes to the shared worker to be packed. */
    private void advanceCapture(long gameTime) {
        long frameNow = System.nanoTime();
        if (lastFrameNanos != Long.MIN_VALUE) {
            long dt = Math.min(frameNow - lastFrameNanos, 1_000_000_000L);
            frameEmaNanos = Math.max(1L, (long) (frameEmaNanos * 0.9 + dt * 0.1));
        }
        lastFrameNanos = frameNow;
        if (!captures.busy()) {
            return;
        }
        long budget = captureSliceNanos;
        if (budget == CAPTURE_SLICE_NANOS) {
            // not overridden by a test or the A/B property: the adaptive budget (CL-13 fixer, review item 2)
            StyleCScene.SlicedCapture running = captures.activeCapture();
            long texels = running.texelsTotal();
            long texelsDone = running.texelsDone();
            long spent = running.totalNanos();
            long total = texelsDone > 1024 ? (long) ((double) spent * texels / texelsDone) : lastCaptureNanos;
            long left = Math.max(0L, total - spent);
            budget = adaptiveBudget(left, StyleCScene.PACK_TICKS - (gameTime - capStartTick), frameEmaNanos,
                    CAPTURE_SLICE_NANOS, CAPTURE_CAP_NANOS);
            budgetMaxNanos = Math.max(budgetMaxNanos, budget);
        }
        SceneSnapshot.Drift lowNow = environment.drift(CloudSource.GROUP_LOW);
        StyleCCaptureScheduler.Done<CaptureContext> done = captures.advance(budget, lowNow.x(), lowNow.z());
        if (done == null) {
            return;
        }
        captureMaxNanos = Math.max(captureMaxNanos, done.maxSliceNanos());
        captureSlices = done.slices();
        lastCaptureNanos = Math.max(1_000_000L, done.totalNanos());
        double captureTicks = Math.max(0, gameTime - capStartTick);
        captureTicksMax = Math.max(captureTicksMax, captureTicks);
        // Drift now compensated by the sliced capture.
        double skew = Math.hypot(lowNow.x() - done.context().lowDriftX(), lowNow.z() - done.context().lowDriftZ());
        if (Double.isFinite(skew)) {
            skewMaxBlocks = Math.max(skewMaxBlocks, skew);
        }
        long now = System.nanoTime();
        if (captureLogNanos == Long.MIN_VALUE || now - captureLogNanos >= CAPTURE_LOG_NANOS) {
            captureLogNanos = now;
            java.util.Locale l = java.util.Locale.ROOT;
            RealisticWorldgen.LOGGER.info("Cloud style C capture: render-thread max {} ms per slice (budget up to {} ms), {} slices per capture,"
                            + " capture lasted max {} ticks (drift bound {} blocks, compensated max {} blocks), pack age at handover last {} max {} ticks",
                    String.format(l, "%.2f", captureMaxNanos / 1.0e6), String.format(l, "%.2f", budgetMaxNanos / 1.0e6), captureSlices,
                    String.format(l, "%.0f", captureTicksMax), String.format(l, "%.0f", maxSkewBlocks(captureTicksMax)),
                    String.format(l, "%.1f", skewMaxBlocks), String.format(l, "%.1f", packAgeLast), String.format(l, "%.1f", packAgeMax));
            captureMaxNanos = 0;
            captureTicksMax = 0;
            skewMaxBlocks = 0;
            packAgeMax = 0;
            budgetMaxNanos = 0;
        }
        restartedWindow = false;
        captureWindow = null;
        dispatchPack(done.capture(), done.context());
    }

    private void dispatchPack(StyleCScene.Capture cap, CaptureContext ctx) {
        double tick = cap.tick;
        StyleCScene.Pack prior = pack;
        short[] priorPage = deckData;
        boolean resident = packUploaded;
        try {
            pending = new PackJob(() -> {
                try {
                    StyleCScene.Pack p = StyleCScene.pack(cap, ctx.lowDriftX(), ctx.lowDriftZ(), tick, ctx.field(),
                            ctx.tiers(), prior);
                    if (p.sourceId == ctx.wanted()) {
                        short[] page = StyleCDeckBlend.encode(p.layers);
                        boolean aligned = prior != null && ((!Double.isFinite(prior.deckLow) && !Double.isFinite(p.deckLow))
                                || (prior.layerOriginX - prior.driftX == p.layerOriginX - p.driftX
                                && prior.layerOriginZ - prior.driftZ == p.layerOriginZ - p.driftZ));
                        Upload transfer = Upload.compare(resident, aligned ? priorPage : null, page,
                                prior == null ? null : prior.records.data, p.records.data);
                        return new Completed(p, page, ctx.tiers(), transfer);
                    }
                } catch (RuntimeException e) {
                    packFailures.incrementAndGet();
                    RealisticWorldgen.LOGGER.warn("Style C cloud pack failed", e);
                }
                return null;
            });
            executor.execute(pending);
        } catch (RejectedExecutionException e) {
            pending = null;
            // The shared worker's queue is full: try again next frame.
            packTick = Long.MIN_VALUE;
        }
    }

    private void requestNoise() {
        if (noise == null && !noiseUploaded) {
            try {
                noise = new FutureTask<>(() -> SoftNoiseAtlas.generate(NOISE_SEED));
                executor.execute(noise);
            } catch (RejectedExecutionException e) {
                noise = null;
            }
        }
    }

    /** Drops the pack and everything derived from it (a new source); the GPU objects stay and are rewritten. */
    private void forget() {
        ground = GroundSnapshot.EMPTY;
        pack = null;
        previous = uploaded = null;
        deckData = null;
        heldStormTick = lastSourceTick = Double.NaN;
        packUploaded = false;
        invalidateCapture();
    }

    private void invalidateCapture() {
        captureWindow = null;
        restartedWindow = false;
        // A job already in flight retains its old generation and cannot be adopted.
        recordTiers = new StyleCTiers();
        stormTiers = new StyleCTiers();
        if (pending != null) {
            pending.cancel(false);
            if (closed || pending.drained) pending = null;
        }
        captures.clear();
        packTick = Long.MIN_VALUE;
    }

    // ------------------------------------------------------------------------------------------------- GPU ---

    private void gpu(CloudStyleRouter.Frame frame, Plan p) {
        GpuBuffer frameUbo = frame.uniforms().current();
        CompiledRenderPipeline pipeline = CloudPipelines.compiled(CloudPipelines.MARCH);
        if (frameUbo == null || pipeline == null) {
            return;
        }
        GpuDevice device = RenderSystem.getDevice();
        CommandEncoder encoder = device.createCommandEncoder();
        ensureFieldTextures(device);
        if (noise != null && noise.state() == Future.State.FAILED) {
            throw new IllegalStateException("Style C noise generation failed", noise.exceptionNow());
        }
        if (noise != null && noise.state() == Future.State.SUCCESS) {
            upload(encoder, noiseTex, noise.resultNow(), SoftNoiseAtlas.WIDTH, SoftNoiseAtlas.HEIGHT);
            noise = null;
            noiseUploaded = true;
        }
        if (!noiseUploaded) {
            return;
        }
        if (!packUploaded) {
            if (upload.deck()) uploadDeck(encoder, layerMap, deckData, deckPage);
            if (upload.records()) upload(encoder, records, p.pack().records.data, p.pack().records.width(), p.pack().records.side);
            packUploaded = true;
            if (uploaded != previous) previous = null;
            uploaded = pack;
        }
        // No old page exists if the GPU or noise wasn't ready when the earlier pack arrived.
        if (previous == null) p.field().v[CloudMarchFieldUniform.OFFSET_DECK_PULL / 4 + 2] = 1;
        int rows = p.storms().written();
        if (!stormTexturesInitialized || rows > 0) {
            int height = stormTexturesInitialized ? rows : SoftFieldPack.BUBBLE_SLOTS;
            upload(encoder, bubbles, bubbleData, SoftFieldPack.BUBBLE_ROW_TEXELS, height);
            upload(encoder, storms, stormData, SoftStormPack.ROW_TEXELS, height);
            stormTexturesInitialized = true;
        }
        ensureTargets(device, p.tier().resolution());
        if (marchUbo == null) {
            marchUbo = new MappableRingBuffer(() -> "rwg clouds style C march", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
                    CloudPipelines.MARCH_UBO_SIZE);
        }
        if (fieldUbo == null) {
            fieldUbo = new MappableRingBuffer(() -> "rwg clouds style C march field",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, CloudPipelines.MARCH_FIELD_UBO_SIZE);
        }
        try (GpuBufferSlice.MappedView view = marchUbo.currentBuffer().map(false, true)) {
            CloudMarchUniform.write(view.data().order(ByteOrder.nativeOrder()), p.march());
        }
        try (GpuBufferSlice.MappedView view = fieldUbo.currentBuffer().map(false, true)) {
            CloudMarchFieldUniform.write(view.data().order(ByteOrder.nativeOrder()), p.field());
        }
        Minecraft client = Minecraft.getInstance();
        boolean hidden = client.getWindow().isIconified() || client.gui.overlay() instanceof LoadingOverlay
                || client.gui.screen() instanceof LevelLoadingScreen;
        boolean timed = !timestampsBroken && budget.timeDraw(frames, System.nanoTime() / 1_000_000L, hidden);
        int slot = sampleIndex % TIMESTAMP_SLOTS;
        if (timed) {
            readTimestamp(slot);
            writeTimestamp(encoder, slot * 2);
        }
        GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        GpuSampler repeat = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
        var descriptor = RenderPassDescriptor.builder(() -> "rwg clouds style C march", CloudPipelines.MARCH_LAYOUT);
        descriptor.withAttachment(marchColorView, new Vector4f());
        descriptor.withAttachment(marchHitView, new Vector4f());
        try (RenderPass pass = encoder.createRenderPass(descriptor.build())) {
            pass.setPipeline(pipeline);
            pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
            pass.setUniform(CloudMarchUniform.BLOCK, marchUbo.currentBuffer());
            pass.setUniform(CloudMarchFieldUniform.BLOCK, fieldUbo.currentBuffer());
            pass.setUniform("CloudLayerMap", layerMapView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setUniform("CloudNoise", noiseView, repeat);
            pass.setUniform("CloudRecords", recordsView, nearest);
            pass.setUniform("CloudBubbles", bubblesView, nearest);
            pass.setUniform("CloudStorms", stormsView, nearest);
            pass.draw(3, 1, 0, 0);
        }
        if (timed) {
            writeTimestamp(encoder, slot * 2 + 1);
            // Reading the previous result may already have changed the budget. This draw still used its original plan.
            slotTier[slot] = timestampsBroken ? null : p.tier();
            slotDrawMs[slot] = budget.drawTimeMs();
            sampleIndex++;
        }
        marched = true;
        if (!loggedStart) {
            loggedStart = true;
            RealisticWorldgen.LOGGER.info("Cloud style C marching at {} resolution, {} steps, atlas noise{}",
                    p.tier().resolution(), p.tier().stepCap(),
                    p.tier().airLight() ? ", air light" : "");
        }
        if (budget.fallbackReason() != null && !warnedFallback) {
            warnedFallback = true;
            RealisticWorldgen.LOGGER.warn("Cloud style C over its 4 ms budget at quarter resolution: {}",
                    budget.fallbackReason());
        }
    }

    private static String fmt(double ms) {
        return Double.isNaN(ms) ? "not measured" : String.format(java.util.Locale.ROOT, "%.2f", ms);
    }

    private void writeTimestamp(CommandEncoder encoder, int index) {
        if (timestampsBroken) {
            return;
        }
        try {
            if (timestamps == null) {
                timestamps = RenderSystem.getDevice().createTimestampQueryPool(TIMESTAMP_SLOTS * 2);
            }
            encoder.writeTimestamp(timestamps, index);
        } catch (RuntimeException e) {
            timestampsBroken = true;
            budget.timestampsUnsupported();
            RealisticWorldgen.LOGGER.info("Cloud style C: GPU timestamps unavailable ({}); the march is not timed", e.toString());
        }
    }

    /** Reads the slot written {@value #TIMESTAMP_SLOTS} samples ago and feeds the budget. */
    private void readTimestamp(int slot) {
        StyleCBudget.Tier measured = slotTier[slot];
        if (timestamps == null || timestampsBroken || measured == null) {
            return;
        }
        try {
            OptionalLong start = timestamps.getValue(slot * 2);
            OptionalLong end = timestamps.getValue(slot * 2 + 1);
            if (start.isPresent() && end.isPresent() && end.getAsLong() >= start.getAsLong()) {
                double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
                double ms = (end.getAsLong() - start.getAsLong()) * (period > 0 ? period : 1) / 1e6;
                if (budget.readback(measured, ms, slotDrawMs[slot]) && budget.fallbackReason() == null) {
                    RealisticWorldgen.LOGGER.info("Cloud style C: march median {} ms over budget at {}, now {}",
                            fmt(budget.lastMedianMs()), measured.resolution(), budget.tier().resolution());
                }
            } else {
                budget.unavailable(measured, slotDrawMs[slot]);
            }
            slotTier[slot] = null;
        } catch (RuntimeException e) {
            timestampsBroken = true;
            budget.timestampsUnsupported();
        }
    }

    private void ensureFieldTextures(GpuDevice device) {
        if (layerMap != null) {
            return;
        }
        int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;
        layerMap = device.createTexture(() -> "rwg clouds style C layer map", usage, GpuFormat.RGBA16_FLOAT,
                SoftFieldPack.LAYER_WIDTH, 2 * SoftFieldPack.LAYER_HEIGHT, 1, 1);
        layerMapView = device.createTextureView(layerMap);
        records = device.createTexture(() -> "rwg clouds style C records", usage, GpuFormat.RGBA32_FLOAT,
                SoftCloudRecords.GAME_SIDE * SoftCloudRecords.TEXELS, SoftCloudRecords.GAME_SIDE, 1, 1);
        recordsView = device.createTextureView(records);
        bubbles = device.createTexture(() -> "rwg clouds style C bubbles", usage, GpuFormat.RGBA32_FLOAT,
                SoftFieldPack.BUBBLE_ROW_TEXELS, SoftFieldPack.BUBBLE_SLOTS, 1, 1);
        bubblesView = device.createTextureView(bubbles);
        storms = device.createTexture(() -> "rwg clouds style C storms", usage, GpuFormat.RGBA32_FLOAT,
                SoftStormPack.ROW_TEXELS, SoftFieldPack.BUBBLE_SLOTS, 1, 1);
        stormsView = device.createTextureView(storms);
        noiseTex = device.createTexture(() -> "rwg clouds style C noise", usage, GpuFormat.R8_UNORM,
                SoftNoiseAtlas.WIDTH, SoftNoiseAtlas.HEIGHT, 1, 1);
        noiseView = device.createTextureView(noiseTex);
    }

    private void ensureTargets(GpuDevice device, StyleCBudget.Resolution resolution) {
        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        int w = Math.max(1, main.width / resolution.divisor);
        int h = Math.max(1, main.height / resolution.divisor);
        if (marchColor != null && marchColor.getWidth(0) == w && marchColor.getHeight(0) == h) {
            return;
        }
        closeTargets();
        int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
        marchColor = device.createTexture(() -> "rwg clouds style C colour", usage, GpuFormat.RGBA16_FLOAT, w, h, 1, 1);
        marchHit = device.createTexture(() -> "rwg clouds style C hit", usage, GpuFormat.R32_FLOAT, w, h, 1, 1);
        marchColorView = device.createTextureView(marchColor);
        marchHitView = device.createTextureView(marchHit);
    }

    private static void uploadDeck(CommandEncoder encoder, GpuTexture texture, short[] data, int page) {
        ByteBuffer buf = MemoryUtil.memAlloc(data.length * 2).order(ByteOrder.nativeOrder());
        try {
            buf.asShortBuffer().put(data);
            encoder.writeToTexture(texture, buf, 0, 0, 0, page * SoftFieldPack.LAYER_HEIGHT,
                    SoftFieldPack.LAYER_WIDTH, SoftFieldPack.LAYER_HEIGHT);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    private static void upload(CommandEncoder encoder, GpuTexture texture, float[] data, int w, int h) {
        ByteBuffer buf = MemoryUtil.memAlloc(w * h * 16).order(ByteOrder.nativeOrder());
        try {
            buf.asFloatBuffer().put(data, 0, w * h * 4);
            encoder.writeToTexture(texture, buf, 0, 0, 0, 0, w, h);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    private static void upload(CommandEncoder encoder, GpuTexture texture, byte[] data, int w, int h) {
        ByteBuffer buf = MemoryUtil.memAlloc(data.length);
        try {
            buf.put(data).flip();
            encoder.writeToTexture(texture, buf, 0, 0, 0, 0, w, h);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    // ------------------------------------------------------------------------------------------- composite ---

    @Override
    public void render(RenderPass pass, CloudStyleRouter.Frame frame) {
        composite(pass, frame);
    }

    private void composite(RenderPass pass, CloudStyleRouter.Frame frame) {
        if (!marched || frame == null || marchColorView == null || marchUbo == null) {
            return;
        }
        CompiledRenderPipeline pipeline = CloudPipelines.compiled(CloudPipelines.COMPOSITE);
        GpuBuffer frameUbo = frame.uniforms().current();
        if (pipeline == null || frameUbo == null) {
            return;
        }
        GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        RenderSystem.bindDefaultUniforms(pass);
        pass.setPipeline(pipeline);
        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy()));
        pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
        pass.setUniform(CloudMarchUniform.BLOCK, marchUbo.currentBuffer());
        pass.setUniform("CloudColorSampler", marchColorView, nearest);
        pass.setUniform("CloudHitSampler", marchHitView, nearest);
        pass.draw(3, 1, 0, 0);
    }

    @Override
    public void endFrame() {
        if (marchUbo != null) {
            marchUbo.rotate();
        }
        if (fieldUbo != null) {
            fieldUbo.rotate();
        }
    }

    // ----------------------------------------------------------------------------------------- the router ---

    /** Ready to take over in a style switch once the first weather window is on the GPU. */
    @Override
    public boolean nearReady() {
        CloudSource source = environment.source();
        return source != null && source.ready() && pack != null && source.sourceId() == pack.sourceId && packUploaded;
    }

    @Override
    public String fallbackReason() {
        return budget.fallbackReason();
    }

    /** Frees every GPU object (the router closes backends in prepare, where no pass is open). */
    @Override
    public void close() {
        closed = true;
        forget();
        if (noise != null) {
            noise.cancel(false);
            noise = null;
        }
        marched = false;
        plan = null;
        closeTargets();
        for (GpuTextureView v : new GpuTextureView[]{layerMapView, recordsView, bubblesView, stormsView, noiseView}) {
            if (v != null) {
                v.close();
            }
        }
        for (GpuTexture t : new GpuTexture[]{layerMap, records, bubbles, storms, noiseTex}) {
            if (t != null) {
                t.close();
            }
        }
        layerMap = records = bubbles = storms = noiseTex = null;
        layerMapView = recordsView = bubblesView = stormsView = noiseView = null;
        if (marchUbo != null) {
            marchUbo.close();
            marchUbo = null;
        }
        if (fieldUbo != null) {
            fieldUbo.close();
            fieldUbo = null;
        }
        if (timestamps != null) {
            timestamps.close();
            timestamps = null;
        }
        noiseUploaded = false;
        packUploaded = false;
    }

    private void closeTargets() {
        if (marchColorView != null) {
            marchColorView.close();
        }
        if (marchHitView != null) {
            marchHitView.close();
        }
        if (marchColor != null) {
            marchColor.close();
        }
        if (marchHit != null) {
            marchHit.close();
        }
        marchColor = marchHit = null;
        marchColorView = marchHitView = null;
    }

    // -------------------------------------------------------------------------------------- tests and debug ---

    /** The budget (tests drive it; the debug readout shows its tier). */
    StyleCBudget budget() {
        return budget;
    }

    /** One line for the fixture at screenshot time: is there a finished pack, how old is it, is a capture running. */
    String packStatus() {
        StyleCScene.Pack p = pack;
        return "pack " + (p == null ? "null" : "present") + " uploaded " + packUploaded + " age "
                + (p == null || !Double.isFinite(lastSourceTick) ? "-" : String.format(java.util.Locale.ROOT, "%.1f", lastSourceTick - p.tick))
                + " ticks, source tick " + String.format(java.util.Locale.ROOT, "%.2f", lastSourceTick) + ", capture running "
                + captures.busy() + ", packs handed over " + packs + ", sync capture " + (captureSliceNanos == Long.MAX_VALUE);
    }

    /** The plan of the last prepare, or null. */
    Plan lastPlan() {
        return plan;
    }

    /** This frame's storm texture (the bubbles' companion), as uploaded. */
    float[] stormTexture() {
        return stormData;
    }

    /** The pack the frames draw from, or null. */
    StyleCScene.Pack pack() {
        return pack;
    }

    /** Packs taken, pack jobs that failed, frames prepared. */
    long packs() {
        return packs;
    }

    long packFailures() {
        return packFailures.get();
    }

    public long frames() {
        return frames;
    }
}
