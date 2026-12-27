package org.realisticworldgen.client.clouds.style.a;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.realisticworldgen.client.clouds.CloudBackend;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudFadeStats;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudOptions;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.client.clouds.LowDeck;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.CloudFrameUniform;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.gpu.CloudPipelines;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.GpuTileBuffers;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.List;
import java.util.function.Supplier;

/**
 * Style A, "Vanilla, evolved", on the GPU (CLOUD-RENDERER.md 2.1 and 2.2, task CR12): the real sky tiles and storm
 * objects in place of the CR9 probe's fixture tile.
 *
 * <p><b>Prepare</b> (no render pass open): reads the {@link Environment} (source, drift, day time, ground, first-data
 * ramp, Cloud Detail), runs a {@link CloudWorker} cycle when one is due (or tops the worker up between cycles), hands up to
 * {@link #RESULTS_PER_FRAME} finished builds to {@link StyleAObjects} (which offers them to the shared {@link TileStore}
 * and frees what ended), and computes this frame's draws: tiles with their drift, storms with their motion and the far
 * exaggeration E(d) in the model matrix, all with their dissolve level.
 *
 * <p><b>Render</b> (inside the cloud pass) draws opaque bodies first and uses the blended {@code MESH_EDGE} for
 * the far band and for storm layers with an extended opacity ramp. Both paths issue one
 * {@code DynamicTransforms} write per part ({@code TextureMat} the model matrix, {@code ColorModulator.a} the fade
 * level), then one instanced draw per run of direction ranges, addressed by vertex-buffer slice (never
 * {@code firstInstance}). Vanilla composites the resulting cloud layer in improved transparency mode.
 *
 * <p>Shading is baked at build from the snapshot's sun, moon and camera, and every tile and storm is rebuilt by the worker
 * at least every 30 s (the near ring every 2 s), inside the design's 60 s rebake bound. A Cloud Detail change re-meshes
 * everything at the new level-of-detail distances. A source change frees every mesh.
 *
 * <p>Render thread only. Nothing here throws out of a hook on a numeric range: inputs are clamped by the pieces it uses.
 */
public final class StyleABackend implements CloudBackend {
    /** Finished builds taken per frame at most (each may offer up to two meshes). */
    public static final int RESULTS_PER_FRAME = 24;

    /** What the backend reads from the game, on the render thread. */
    public interface Environment {
        /** The cloud source, or null when there is none (nothing is drawn). */
        CloudSource source();

        /** A layer group's accumulated drift now: world = cloud space + drift. */
        SceneSnapshot.Drift drift(int group);

        /** The planet day time in ticks, with the partial tick. */
        double dayTime(float partialTicks);

        /** A heightmap snapshot around the camera, for storm feet and the worker's columns. */
        GroundSnapshot ground(double camX, double camZ);

        /** The first-data ramp, 0 to 1 (design 1.9). */
        double intro();

        /** The Cloud Detail option. */
        CloudDetail detail();
    }

    private final Environment environment;
    private final Supplier<String> mapStats = this::mapLine;
    private final StyleATileMesher mesher;
    private final CloudWorker<StyleABuild> worker;
    private final StyleAObjects<GpuBuffer> objects = new StyleAObjects<>();
    private final GpuTileBuffers gpu = new GpuTileBuffers();
    private TileStore<GpuBuffer> lastStore;
    private List<StyleAObjects.Draw<GpuBuffer>> draws = List.of();
    private GroundSnapshot ground = GroundSnapshot.EMPTY;
    private CloudDetail detail;
    private long sourceId;
    private boolean haveSource, closed, warned;
    private long frames, faces;
    private long[] visible;

    public StyleABackend(Environment environment) {
        if (environment == null) {
            throw new IllegalArgumentException("style A needs an environment");
        }
        this.environment = environment;
        this.mesher = new StyleATileMesher(StyleATileMesher.STYLE_A_LIGHT, CloudStyleRouter.cloudMap());
        this.objects.onDropped(mesher::markDirty);
        this.worker = new CloudWorker<>(mesher);
        CloudFadeStats.mapLine(mapStats);
    }

    private StyleAObjects.View lastView;

    @Override public LowDeck lowDeck(boolean merged) { return objects.lowDeck(lastView, merged); }

    @Override
    public void prepare(CloudStyleRouter.Frame frame) {
        prepared = false;
        lastView = null;
        draws = List.of();
        if (closed || frame == null) {
            return;
        }
        TileStore<GpuBuffer> store = frame.store();
        lastStore = store;
        CloudSource source = environment.source();
        if (source == null) {
            objects.clear(store, gpu);
            return;
        }
        objects.live(source.live());
        long id = source.sourceId();
        if (haveSource && id != sourceId) {
            // A new world, dimension or atmosphere source: nothing of the last one may show. The worker resets itself.
            objects.clear(store, gpu);
        }
        haveSource = true;
        sourceId = id;
        CloudDetail d = environment.detail();
        if (d != detail) {
            mesher.detail(detailScale(d), d == CloudDetail.HIGH);
            if (detail != null) {
                worker.invalidate();
            }
            detail = d;
        }
        double fieldRange = fieldRange(frame.range(), d);
        double deckRange = SkyTileGrid.deckRange(fieldRange);
        SceneSnapshot.Drift low = environment.drift(CloudSource.GROUP_LOW);
        SceneSnapshot.Drift mid = environment.drift(CloudSource.GROUP_MID);
        SceneSnapshot.Drift high = environment.drift(CloudSource.GROUP_HIGH);
        float partial = frame.partialTicks();
        // The cloud distance fade: the worker plans (meshes, uploads) no tile whose nearest point is beyond the fade end; the
        // frame view below keeps the full ranges so the per-tile range dissolve does not stack on the per-pixel fade.
        SceneSnapshot.View view = new SceneSnapshot.View(frame.cameraX(), frame.cameraY(), frame.cameraZ(), frame.gameTime(),
                environment.dayTime(partial), CloudDistanceFade.capRange(fieldRange), CloudDistanceFade.capRange(deckRange), low,
                mid, high);
        if (worker.due(frame.gameTime(), frame.cameraX(), frame.cameraZ(), low, mid, high)) {
            ground = environment.ground(frame.cameraX(), frame.cameraZ());
            CloudWorker.Cycle cycle = worker.cycle(source, view, ground);
            visible = cycle.visible();
            for (long gone : cycle.expired()) {
                objects.expire(gone, store, gpu);
            }
        } else {
            worker.topUp(source, view, ground);
        }
        worker.drain(RESULTS_PER_FRAME, result -> objects.accept(result.output(), store, gpu));
        if (worker.failures() > 0 && !warned) {
            warned = true;
            RealisticWorldgen.LOGGER.warn("Style A cloud mesher failed {} time(s); the first failure:", worker.failures(),
                    worker.firstFailure());
        }
        // Storms move from the source tick they were built at, so the frame uses the same clock.
        double sourceTick = source.tick();
        StyleAObjects.View frameView = new StyleAObjects.View(frame.cameraX(), frame.cameraY(), frame.cameraZ(),
                Double.isFinite(sourceTick) ? sourceTick : frame.gameTime() + (double) partial, frame.gameTime(), low, mid,
                high, fieldRange, deckRange, environment.intro(), frame.viewRotationProjection());
        boolean capture = prepareCoverage();
        draws = objects.frame(frameView, store, gpu, null, partial, capture ? coverage.rises : null);
        lastView = frameView;
        if (frames == 0) {
            // Prewarm the optional pair when entering the style, never at storm arrival.
            CloudPipelines.compiled(CloudPipelines.GROWTH_CAPTURE);
            CloudPipelines.compiled(CloudPipelines.GROWTH_BLEND);
        }
        prepareGrowth(frame);
        if (capture) coverage.prepare(this, frame, draws);
        if (CloudFadeStats.enabled()) {
            CloudFadeStats.maybeLog("A (vanilla_evolved)", System.nanoTime(), objects.fadeTally(), objects::fadeSnapshot);
            CloudFadeStats.maybeLogNote("A map", System.nanoTime(), this::mapLine);
        }
        frames++;
    }

    private long rateNanos = System.nanoTime(), rateFlips0, rateFlips1, rateFlips2, rateRebuilds;
    private double rateMapMs;

    /**
     * CM-3: the map's statistics line, as window rates since the previous line (CLOUD-MAP.md 2.9): cell flips per second per
     * layer group (low/mid/high), MAP worker ms per second, render-thread capture ms per frame (max and p99 of the last 1200
     * capturing frames), dirty tile rebuilds per minute, then the totals, the worst refresh lateness and the time a joined or
     * teleported sky took to fill.
     */
    private String mapLine() {
        long now = System.nanoTime();
        double dt = rateNanos == 0 ? 0 : (now - rateNanos) / 1e9;
        long f0 = mesher.mapFlipsOfGroup(0), f1 = mesher.mapFlipsOfGroup(1), f2 = mesher.mapFlipsOfGroup(2);
        long rb = mesher.dirtyRebuilds();
        double ms = mesher.mapMillis();
        double per = dt > 0 ? 1 / dt : 0;
        String line = String.format(java.util.Locale.ROOT,
                "map flips/s low=%.2f mid=%.2f high=%.2f mapMs/s=%.1f captureMs/frame max=%.2f p99=%.2f dirtyRebuilds/min=%.1f | "
                        + "total flips=%d (edge %d, nucleation %d) heightSteps=%d resets=%d mapJobs=%d mapMs=%.1f captures=%d "
                        + "captureMsTotal=%.1f captureMsMax=%.2f (nodes %d, tiles %d) dirtyTiles=%d planned=%d worstLateTicks=%d fillMs=%.0f fillMaxMs=%.0f",
                (f0 - rateFlips0) * per, (f1 - rateFlips1) * per, (f2 - rateFlips2) * per, (ms - rateMapMs) * per,
                worker.captureFrameMillis(1.0), worker.captureFrameMillis(0.99), dt > 0 ? (rb - rateRebuilds) * 60 / dt : 0,
                mesher.mapFlips(), mesher.mapEdgeFlips(), mesher.mapNucleations(), mesher.mapHeightSteps(),
                mesher.mapResets(), mesher.mapJobs(), ms, worker.captures(), worker.captureMillis(),
                worker.captureMaxMillis(), worker.captureMaxNodes(), worker.captureMaxTiles(), mesher.dirtyTileCount(), worker.mapPlanned(), worker.mapWorstLateTicks(),
                worker.mapFillMillis(), worker.mapFillMaxMillis());
        rateNanos = now;
        rateFlips0 = f0;
        rateFlips1 = f1;
        rateFlips2 = f2;
        rateRebuilds = rb;
        rateMapMs = ms;
        return line;
    }

    @Override
    public boolean nearReady() {
        return worker.readyForHandover(visible) && objects.finishWarmup();
    }

    /**
     * Whether every tile the worker plans within {@link CloudWorker#NEAR_RANGE} of the view's camera, in each layer
     * group's cloud space (camera minus that group's drift), has been built: {@code lastBuilt} of its key is not
     * {@link Long#MIN_VALUE}. The reach is the near ring or the worker's tile range, whichever is shorter, so a short Cloud
     * Distance never waits for tiles that are never planned. Pure: the view is the one the worker planned from.
     */
    public static boolean nearRingBuilt(SceneSnapshot.View view, java.util.function.LongUnaryOperator lastBuilt) {
        if (view == null || lastBuilt == null) {
            return false;
        }
        double reach = Math.min(CloudWorker.NEAR_RANGE, Math.max(view.fieldRange(), view.deckRange()));
        if (!(reach > 0)) {
            return true;
        }
        for (int group = 0; group < SkyTileGrid.GROUPS; group++) {
            SceneSnapshot.Drift drift = view.drift(group);
            for (SkyTileGrid.Entry e : SkyTileGrid.coverage(group, view.camX() - drift.x(), view.camZ() - drift.z(),
                    reach, reach, 0)) {
                if (lastBuilt.applyAsLong(SkyTileGrid.id(e.key())) == Long.MIN_VALUE) {
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public void render(RenderPass pass, CloudStyleRouter.Frame frame) {
        if (coverage == null || !coverage.enter(this, pass, frame)) {
            drawBodies(pass, frame);
            return;
        }
        issued = false;
        try {
            drawBodies(pass, frame);
        } catch (RuntimeException ex) {
            // Never retry a partially submitted blend. A failure during the initial
            // binding can fall back immediately. Subsequent frames always use stock.
            coverage.abort(ex);
            if (!issued) drawBodies(pass, frame);
        }
    }

    private boolean issued;

    // Use the same optical rain signal as the active frame, including flight smoothing.
    // Heavy weather eases in a longer opacity ramp without moving the cut-off or the worker range.
    static float stormEdge(CloudFrameValues frame) {
        if (frame == null || !Float.isFinite(frame.hazeScaleHeight)) return 0;
        double rain = (frame.hazeScaleHeight - HazeModel.CLEAR_HEIGHT_BLOCKS)
                / (HazeModel.RAIN_HEIGHT_BLOCKS - HazeModel.CLEAR_HEIGHT_BLOCKS);
        double t = Math.clamp((rain - .55) / .45, 0, 1);
        return (float) (.5 * t * t * (3 - 2 * t));
    }

    static float edgeMix(int kind, float end, float storm) {
        return end > 1 && (kind == StyleAPart.DECK || kind == StyleAPart.STORM || kind == StyleAPart.STORM_FOOT)
                ? storm : 0;
    }

    // The normal path owns no additional scratch buffers or transition targets.
    private SmoothCloudTransitions coverage;
    private boolean coverageConstructionFailed;

    private boolean prepareCoverage() {
        if (!CloudOptions.SMOOTH_TRANSITIONS.get()) {
            if (coverage != null || coverageConstructionFailed) releaseCoverage();
            return false;
        }
        if (coverageConstructionFailed || !CloudStyleRouter.coverageActive(this)) return false;
        if (coverage == null) {
            if (CloudOptions.transitionStatus() != CloudOptions.TransitionStatus.READY) return false;
            coverage = tryCoverage(SmoothCloudTransitions::new);
            coverageConstructionFailed = coverage == null;
        }
        return coverage != null && !coverage.disabled();
    }

    static SmoothCloudTransitions tryCoverage(java.util.function.Supplier<SmoothCloudTransitions> factory) {
        try {
            return factory.get();
        } catch (RuntimeException | LinkageError failure) {
            // Stay on the normal mesh until this backend or preference is reset.
            return null;
        }
    }

    public boolean coverageFailed() {
        return coverageConstructionFailed || coverage != null && coverage.disabled();
    }

    // One transient atlas, with two independent depth buffers side by side.
    // Keep the regular geometry path as fallback for unavailable shaders or
    // targets, any concurrent storms, and all frames outside the short swap.
    private RenderTarget atlas;
    private Matrix4f restore;

    static Vector4f emptyGrowthPixel() {
        // JOML's no-argument constructor sets W to one, which would cover the sky.
        return new Vector4f(0f, 0f, 0f, 0f);
    }
    private boolean unavailable, prepared;
    private int unusedFrames;

    private void closeAtlas() {
        if (atlas != null) atlas.destroyBuffers();
        atlas = null;
        unusedFrames = 0;
        prepared = false;
    }

    private void idleAtlas() {
        if (atlas != null && ++unusedFrames > 600) closeAtlas();
    }

    // Extend only the offscreen edge of a native-resolution axis. Both halves
    // still have the same pixel pitch and the main viewport clips the padding.
    // Start exact, then absorb small window drags without rebuilding every frame.
    private static int capacity(int needed, int previous, int limit) {
        if (previous == 0) return needed;
        if (needed <= previous && previous - needed <= 64) return previous;
        return Math.min(limit, (needed + 31) & ~31);
    }

    static StyleAObjects.Crop fitAtlas(RenderTarget target, StyleAObjects.Crop crop, int maxSize, boolean handover) {
        int w = crop.targetWidth(), h = crop.targetHeight();
        if (w > maxSize / 2 || h > maxSize) return null;
        int tw = capacity(w, target.width / 2, maxSize / 2);
        // Padding changes the pixel pitch of a scaled crop. In particular a
        // previous 480-high growth target must not stretch a 448-high handover.
        int th = crop.height() == h ? capacity(h, target.height, maxSize) : h;
        // The resize margin can otherwise retain up to 512 rows from growth
        // for a native-height handover, clearing and drawing beyond its budget.
        if (handover) th = Math.min(th, StyleAObjects.Blend.HANDOVER_HEIGHT);
        if (target.width != tw * 2 || target.height != th) target.resize(tw * 2, th);
        if (tw == w && th == h) return crop;
        return new StyleAObjects.Crop(crop.x(), crop.y(), crop.width() + tw - w, crop.height() + th - h, tw, th);
    }

    static boolean canResolve(StyleAObjects.Blend<?> blend, StyleAObjects.Crop crop, boolean improved) {
        // The separate OIT cloud target is drawn before the terrain. It has
        // only one depth per pixel and cannot test two surfaces against land.
        return !blend.handover || (!improved && blend.withinBudget(crop));
    }

    private void prepareGrowth(CloudStyleRouter.Frame frame) {
        var blend = objects.blend();
        if (unavailable || blend == null || blend.before.isEmpty() || blend.after.isEmpty()) {
            idleAtlas();
            return;
        }
        var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (main.width < 1 || main.height < 1) return;
        var request = blend.crop(main.width, main.height);
        if (!canResolve(blend, request, Minecraft.getInstance().gameRenderer.useImprovedTransparency())) {
            idleAtlas();
            return;
        }
        var capture = CloudPipelines.compiled(CloudPipelines.GROWTH_CAPTURE);
        if (capture == null || CloudPipelines.compiled(CloudPipelines.GROWTH_BLEND) == null) return;
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer index = indices.getBuffer(), ubo = frame.uniforms().current();
        if (index == null || ubo == null) return;
        try {
            // Own the target before resize allocates the first attachment. If a
            // later texture or view fails, closeAtlas can release the partial set.
            if (atlas == null) atlas = new RenderTarget("Storm growth", GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT) {};
            var crop = fitAtlas(atlas, request,
                    RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize(), blend.handover);
            if (crop == null) {
                idleAtlas();
                return; // Unsupported size only. A smaller window can recover.
            }
            unusedFrames = 0;
            var projection = crop.capture(main.width, main.height, frame.viewRotationProjection());
            restore = crop.restore(main.width, main.height);
            var descriptor = RenderPassDescriptor.builder(() -> "Storm surfaces", RenderPassLayouts.COLOR_DEPTH);
            descriptor.withAttachment(atlas.getColorTextureView(), emptyGrowthPixel());
            descriptor.withAttachment(atlas.getDepthTextureView(), 0f);
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            float storm = stormEdge(CloudStyleRouter.frameValues());
            try (RenderPass pass = encoder.createRenderPass(descriptor.build())) {
                pass.setPipeline(capture);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform(CloudFrameUniform.BLOCK, ubo);
                pass.setIndexBuffer(index, indices.type());
                CloudPipelines.bindNoise(pass);
                for (int side = 0; side < 2; side++) {
                    pass.setViewport(side * crop.targetWidth(), 0, crop.targetWidth(), crop.targetHeight());
                    for (var d : side == 0 ? blend.before : blend.after) {
                        if (d.buffer() == null || d.buffer().isClosed()) return;
                        float mix = edgeMix(d.kind(), d.edgeEnd(), storm);
                        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
                                projection, new Vector4f(1, 1 + mix, d.edgeEnd(), 1),
                                new Vector3f(d.cellX(), d.cellY(), d.cellZ()), d.model()));
                        int[] runs = d.runs();
                        for (int i = 0; i < runs.length; i += 2) {
                            long offset = (long) runs[i] * PackedFace.BYTES, length = (long) runs[i + 1] * PackedFace.BYTES;
                            if (offset + length > d.buffer().size()) return;
                            pass.setVertexBuffer(0, d.buffer().slice(offset, length));
                            pass.drawIndexed(6, runs[i + 1], 0, 0, 0);
                        }
                    }
                }
            }
            prepared = true;
        } catch (RuntimeException e) {
            unavailable = true;
            closeAtlas();
            RealisticWorldgen.LOGGER.debug("Storm blend unavailable, retaining geometry growth", e);
        }
    }

    private void compositeGrowth(RenderPass pass, CompiledRenderPipeline composite, float u) {
        boolean split = objects.blend().handover;
        pass.setPipeline(composite);
        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
                new Matrix4f(), new Vector4f(split ? 0 : 1, 1, 1, u), new Vector3f(), restore));
        pass.setUniform("GrowthColour", atlas.getColorTextureView(), nearest);
        pass.setUniform("GrowthDepth", atlas.getDepthTextureView(), nearest);
        // Emit far then near in one draw with the existing reversed depth test.
        pass.draw(split ? 12 : 6, 1, 0, 0);
    }


    private void bindBody(RenderPass pass, CompiledRenderPipeline pipeline) {
        if (coverage == null) pass.setPipeline(pipeline);
        else coverage.bind(pass, pipeline);
    }

    private void drawBodies(RenderPass pass, CloudStyleRouter.Frame frame) {
        List<StyleAObjects.Draw<GpuBuffer>> list = draws;
        if (list.isEmpty() || frame == null) {
            return;
        }
        CompiledRenderPipeline pipeline = CloudPipelines.compiled(CloudPipelines.MESH_OPAQUE);
        CompiledRenderPipeline edgePipeline = CloudPipelines.compiled(CloudPipelines.MESH_EDGE);
        GpuBuffer frameUbo = frame.uniforms().current();
        if (pipeline == null || edgePipeline == null || frameUbo == null) {
            return;
        }
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer();
        if (indexBuffer == null) {
            return;
        }
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
        pass.setIndexBuffer(indexBuffer, indices.type());
        float storm = stormEdge(CloudStyleRouter.frameValues());
        // Bodies with an extended shoulder need true alpha even inside the normal 0.75 boundary.
        // Keep the opaque group first, then the blended group, each nearest first.
        long sent = 0;
        var composite = prepared ? CloudPipelines.compiled(CloudPipelines.GROWTH_BLEND) : null;
        boolean resolved = false;
        for (int group = 0; group < 2; group++) {
            boolean band = group == 1;
            bindBody(pass, band ? edgePipeline : pipeline);
            CloudPipelines.bindNoise(pass);
            for (StyleAObjects.Draw<GpuBuffer> draw : list) {
                float mix = edgeMix(draw.kind(), draw.edgeEnd(), storm);
                if ((draw.band() || mix > 0) != band) {
                    continue;
                }
                if (composite != null && draw.complement() && objects.blend().before.contains(draw)) continue;
                if (composite != null && objects.blend().after.contains(draw)) {
                    if (!resolved) {
                        if (coverage != null) issued = true;
                        compositeGrowth(pass, composite, objects.blend().fraction);
                        for (var old : objects.blend().before) sent += old.faces();
                        bindBody(pass, band ? edgePipeline : pipeline);
                        RenderSystem.bindDefaultUniforms(pass);
                        pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
                        pass.setIndexBuffer(indexBuffer, indices.type());
                        CloudPipelines.bindNoise(pass);
                        resolved = true;
                    }
                    sent += draw.faces();
                    continue;
                }
                if (coverage != null && coverage.switchMesh(pass, band ? edgePipeline : pipeline, draw)) {
                    RenderSystem.bindDefaultUniforms(pass);
                    pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
                    pass.setIndexBuffer(indexBuffer, indices.type());
                    CloudPipelines.bindNoise(pass);
                }
                GpuBuffer buffer = draw.buffer();
                if (buffer == null || buffer.isClosed()) {
                    continue;
                }
                GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(view,
                        new Vector4f(coverage == null ? draw.upper() : coverage.upper(draw),
                                draw.complement() ? -mix : 1f + mix, draw.edgeEnd(), draw.alpha()),
                        new Vector3f(draw.cellX(), draw.cellY(), draw.cellZ()), draw.model());
                pass.setUniform("DynamicTransforms", transform);
                int[] runs = draw.runs();
                for (int i = 0; i < runs.length; i += 2) {
                    long offset = (long) runs[i] * PackedFace.BYTES, length = (long) runs[i + 1] * PackedFace.BYTES;
                    if (offset + length > buffer.size()) {
                        continue;
                    }
                    pass.setVertexBuffer(0, buffer.slice(offset, length));
                    if (coverage != null) issued = true;
                    pass.drawIndexed(6, runs[i + 1], 0, 0, 0);
                    sent += runs[i + 1];
                }
            }
        }
        if (coverage != null) coverage.finish(pass);
        faces = sent;
    }

    @Override
    public void endFrame() {
        if (coverage != null) coverage.endFrame();
        if ((coverage != null || coverageConstructionFailed) && !CloudOptions.SMOOTH_TRANSITIONS.get()) releaseCoverage();
    }

    /** Disconnect and shutdown are outside an active render pass. */
    public void releaseCoverage() {
        if (coverage != null) coverage.close();
        coverage = null;
        coverageConstructionFailed = false;
    }

    /** The switch closes outside a pass. Retire only this backend's handles, even while game time is paused. */
    @Override
    public void close() {
        closed = true;
        CloudFadeStats.clearMapLine(mapStats);
        // CloudStyleSwitch.fail records drawing failures until update or forget, both
        // outside a pass on the render thread. Release before returning from teardown.
        try {
            closeAtlas();
        } finally {
            try {
                releaseCoverage();
            } finally {
                worker.close();
                if (lastStore != null) objects.clear(lastStore, gpu);
                lastStore = null;
                draws = List.of();
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** The fair field radius for a Cloud Distance and Detail: {@code 64Ã‚Â·chunks}, times 0.75 on Detail Low (design 2.2). */
    public static double fieldRange(int cloudRangeChunks, CloudDetail detail) {
        double r = SkyTileGrid.fieldRange(cloudRangeChunks);
        return detail == CloudDetail.LOW ? 0.75 * r : r;
    }

    /** The level-of-detail distance scale of a Cloud Detail (design 2.2): Low 0.5, Medium 1, High 1.5. */
    public static double detailScale(CloudDetail detail) {
        if (detail == null) {
            return 1;
        }
        return switch (detail) {
            case LOW -> 0.5;
            case MEDIUM -> 1;
            case HIGH -> 1.5;
        };
    }

    /** Draws this frame (for the debug readout). */
    public int drawsThisFrame() {
        return draws.size();
    }

    /** Faces sent by the last draw. */
    public long facesLastFrame() {
        return faces;
    }

    /** Meshes held. */
    public int objects() {
        return objects.size();
    }

    /** Frames prepared. */
    public long frames() {
        return frames;
    }
}
