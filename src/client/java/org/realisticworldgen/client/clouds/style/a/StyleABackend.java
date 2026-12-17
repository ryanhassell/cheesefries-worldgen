package org.realisticworldgen.client.clouds.style.a;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.oit.OitRenderPassProvider;
import net.minecraft.client.renderer.oit.OitStage;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.realisticworldgen.client.clouds.CloudBackend;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudFadeStats;
import org.realisticworldgen.client.clouds.CloudSmoothing;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.LowDeck;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.CloudFrameUniform;
import org.realisticworldgen.client.clouds.gpu.CloudPipelines;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.GpuTileBuffers;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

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
 * <p><b>Render</b> (classic transparency, inside the main pass) draws the bodies, those wholly inside 0.75 of their edge end with {@code MESH_OPAQUE} and those reaching the far-edge band with the blended {@code MESH_EDGE} (CLOUD-EDGE-FADE.md): one
 * {@code DynamicTransforms} write per part ({@code TextureMat} the model matrix, {@code ColorModulator.a} the fade
 * level), then one instanced draw per run of direction ranges, addressed by vertex-buffer slice (never
 * {@code firstInstance}). Under improved transparency the same bodies go into an own pass on the main colour and depth at
 * the {@code DEPTH_BOUNDS} stage, as the probe does, so every later stage's translucents test against them. Style A has no
 * rims, so the other OIT stages draw nothing.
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
    private final StyleATileMesher mesher;
    private final CloudWorker<StyleABuild> worker;
    private final StyleAObjects<GpuBuffer> objects = new StyleAObjects<>();
    private final GpuTileBuffers gpu = new GpuTileBuffers();
    private List<StyleAObjects.Draw<GpuBuffer>> draws = List.of();
    private GroundSnapshot ground = GroundSnapshot.EMPTY;
    private CloudDetail detail;
    private long sourceId;
    private boolean haveSource, closed, warned;
    private long frames, faces;
    /** The view of the last worker cycle and whether its source had data, for {@link #nearReady}. */
    private SceneSnapshot.View cycleView;
    private boolean cycleReady;
    /** The frame the near ring was first complete since the last cycle change, or -1. */
    private long nearSince = -1, lastGameTime;

    public StyleABackend(Environment environment) {
        if (environment == null) {
            throw new IllegalArgumentException("style A needs an environment");
        }
        this.environment = environment;
        this.mesher = new StyleATileMesher(StyleATileMesher.STYLE_A_LIGHT, CloudStyleRouter.cloudMap());
        this.objects.onDropped(mesher::markDirty);
        CloudFadeStats.mapLine(this::mapLine);
        this.worker = new CloudWorker<>(mesher);
    }

    private StyleAObjects.View lastView;

    @Override public LowDeck lowDeck(boolean merged) { return objects.lowDeck(lastView, merged); }

    @Override
    public void prepare(CloudStyleRouter.Frame frame) {
        lastView = null;
        draws = List.of();
        if (closed || frame == null) {
            return;
        }
        TileStore<GpuBuffer> store = frame.store();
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
        if (worker.due(frame.gameTime(), frame.cameraX(), frame.cameraZ())) {
            ground = environment.ground(frame.cameraX(), frame.cameraZ());
            cycleView = SceneSnapshot.sanitize(view);
            cycleReady = source.ready();
            CloudWorker.Cycle cycle = worker.cycle(source, view, ground);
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
        draws = objects.frame(frameView, store, gpu);
        lastView = frameView;
        if (CloudFadeStats.enabled()) {
            CloudFadeStats.maybeLog("A (vanilla_evolved)", System.nanoTime(), objects.fadeTally(), objects::fadeSnapshot);
            CloudFadeStats.maybeLogNote("A map", System.nanoTime(), this::mapLine);
        }
        frames++;
        lastGameTime = frame.gameTime();
        if (nearBuilt()) {
            if (nearSince < 0) {
                nearSince = frame.gameTime();
            }
        } else {
            nearSince = -1;
        }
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

    /**
     * Every tile within 2.2 km of the last cycle's camera is built and, for {@link CloudSmoothing#FADE_IN_TICKS} ticks
     * since, has been fading in: the style switch may hand over to this backend (design 3.4). With no data from the
     * source there is nothing to wait for.
     */
    @Override
    public boolean nearReady() {
        if (closed || cycleView == null) {
            return false;
        }
        if (!cycleReady) {
            return true;
        }
        return nearSince >= 0 && lastGameTime - nearSince >= (long) CloudSmoothing.FADE_IN_TICKS;
    }

    private boolean nearBuilt() {
        return cycleView != null && cycleReady && nearRingBuilt(cycleView, worker::lastBuilt);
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
        drawBodies(pass, frame);
    }

    @Override
    public void renderOit(OitStage stage, GpuTextureView mainDepth, OitRenderPassProvider.Parameters params,
                          CloudStyleRouter.Frame frame) {
        if (stage != OitStage.DEPTH_BOUNDS || draws.isEmpty()) {
            return;
        }
        // The main pass is closed by now: the opaque bodies go into an own pass on the main colour and depth, before
        // the later stages and the OIT composite, which then test their translucents against them (spike U6).
        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        try (RenderPass pass = encoder.createRenderPass(() -> "rwg clouds style A (opaque, OIT frame)",
                main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty())) {
            drawBodies(pass, frame);
        }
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
        // CLOUD-EDGE-FADE.md: the opaque group first (draws wholly inside 0.75 of their edge end), then the blended edge
        // group (draws reaching the band), each nearest first (the list is sorted by distance).
        long sent = 0;
        for (int group = 0; group < 2; group++) {
            boolean band = group == 1;
            pass.setPipeline(band ? edgePipeline : pipeline);
            CloudPipelines.bindNoise(pass);
            for (StyleAObjects.Draw<GpuBuffer> draw : list) {
                if (draw.band() != band) {
                    continue;
                }
                GpuBuffer buffer = draw.buffer();
                if (buffer == null || buffer.isClosed()) {
                    continue;
                }
                GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(view,
                        new Vector4f(draw.upper(), draw.complement() ? 0f : 1f, draw.edgeEnd(), draw.alpha()),
                        new Vector3f(draw.cellX(), draw.cellY(), draw.cellZ()), draw.model());
                pass.setUniform("DynamicTransforms", transform);
                int[] runs = draw.runs();
                for (int i = 0; i < runs.length; i += 2) {
                    long offset = (long) runs[i] * PackedFace.BYTES, length = (long) runs[i + 1] * PackedFace.BYTES;
                    if (offset + length > buffer.size()) {
                        continue;
                    }
                    pass.setVertexBuffer(0, buffer.slice(offset, length));
                    pass.drawIndexed(6, runs[i + 1], 0, 0, 0);
                    sent += runs[i + 1];
                }
            }
        }
        faces = sent;
    }

    @Override
    public void endFrame() {
        // The frame uniform ring is the router's; style A keeps no ring of its own.
    }

    /**
     * Stops the worker and forgets every mesh without touching the GPU (this may run inside a render pass): the shared
     * store frees the meshes once they go unseen.
     */
    @Override
    public void close() {
        closed = true;
        worker.close();
        objects.abandon();
        draws = List.of();
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** The fair field radius for a Cloud Distance and Detail: {@code 64·chunks}, times 0.75 on Detail Low (design 2.2). */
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
