package org.realisticworldgen.client.clouds.style.b;

import com.mojang.blaze3d.systems.RenderSystem;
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
import org.realisticworldgen.client.clouds.style.a.StyleABackend;
import org.realisticworldgen.client.clouds.style.a.StyleABuild;
import org.realisticworldgen.client.clouds.style.a.StyleAObjects;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Style B, "Puffy voxel", on the GPU (CLOUD-RENDERER.md 2.1, 2.3, 2.5 and 2.6, task CR15): sculpted voxel tiles and storms
 * with a translucent rim shell, built by {@link StyleBTileMesher} on the shared {@link CloudWorker} and placed, dissolved
 * and stretched by style A's bookkeeping ({@link StyleAObjects}, which hands out the rim draws beside the bodies).
 *
 * <p><b>Prepare</b> (no render pass open) runs as style A's: a worker cycle when due (or a top-up), up to
 * {@link StyleABackend#RESULTS_PER_FRAME} finished builds into the shared {@link TileStore}, then this frame's draws. It also
 * feeds {@link StyleBBudget}: the rain at the camera at each cycle (the 6 km rain cull caps the field and deck ranges the
 * worker plans and the objects fade over, its cap ramped a step a tick so the edge never pops), the bytes of every mesh it
 * holds, and the tiles in range never built yet. Memory pressure first sends outer rings of voxel deck parts to style A's
 * mesher ({@link StyleBTileMesher#pressure}); only then may the budget step Detail down, and every tile and storm is rebuilt
 * at the coarser Detail; when it gives up,
 * {@link #fallbackReason()} tells the router (CR20) to use style A.
 *
 * <p><b>Both transparency modes</b> ({@link #render}, in the cloud pass): bodies with {@code MESH_OPAQUE} (draws wholly inside 0.75 of their edge end) and {@code MESH_EDGE} (draws reaching the far-edge band, blended)
 * (depth write, nearest first), then rims with {@link CloudPipelines#rim()} (blended, depth-tested, far to near), each
 * part with its own {@code DynamicTransforms} ({@code TextureMat} the model matrix, {@code ColorModulator.a} the fade level)
 * and only the direction ranges that can face the camera, addressed by vertex-buffer slice (never {@code firstInstance}).
 *
 * <p>Vanilla blits this layer at each OIT stage when improved transparency is enabled.
 *
 * <p>The silver lining is the shader's ({@code rwg_cloud_mesh.vsh}, from each face's 4-bit thinness and the live light
 * direction), so turning the camera never rebuilds a tile. Render thread only. Nothing here throws out of a hook on a
 * numeric range.
 */
public final class StyleBBackend implements CloudBackend {
    private final StyleABackend.Environment environment;
    private final StyleBTileMesher mesher;
    private final CloudWorker<StyleABuild> worker;
    private final StyleAObjects<GpuBuffer> objects = new StyleAObjects<>();
    private final GpuTileBuffers gpu = new GpuTileBuffers();
    private TileStore<GpuBuffer> lastStore;
    private final StyleBBudget budget = new StyleBBudget();
    /** Keys of the tiles and storms built at least once since the last reset, and those in range at the last cycle. */
    private final Set<Long> built = new HashSet<>();
    private long[] visible = new long[0];
    private int holes;
    private List<StyleAObjects.Draw<GpuBuffer>> draws = List.of(), rims = List.of();
    private GroundSnapshot ground = GroundSnapshot.EMPTY;
    private CloudDetail requestedDetail, detail;
    private long sourceId, heldBytes;
    private boolean haveSource, closed, warned, warnedFallback;
    private long frames, faces, rimFaces;

    public StyleBBackend(StyleABackend.Environment environment) {
        this(environment, CloudWorker.sharedExecutor());
    }

    /** A backend whose worker runs on {@code executor} (tests pass a manual one). */
    StyleBBackend(StyleABackend.Environment environment, Executor executor) {
        if (environment == null) {
            throw new IllegalArgumentException("style B needs an environment");
        }
        this.environment = environment;
        this.mesher = new StyleBTileMesher(org.realisticworldgen.client.clouds.CloudStyleRouter.cloudMap());
        // A live fade can reject a finished tile after the worker consumed its dirty mark.
        // Return it to the normal map cadence. Storms have their own refresh schedule.
        this.objects.onDropped(key -> {
            if (!CloudWorker.isStormKey(key)) mesher.markDirty(key);
        });
        this.worker = new CloudWorker<>(mesher, executor);
    }

    private StyleAObjects.View lastView;

    @Override public LowDeck lowDeck(boolean merged) { return objects.lowDeck(lastView, merged); }

    @Override
    public boolean nearReady() {
        return worker.readyForHandover(visible) && objects.finishWarmup();
    }

    @Override
    public void prepare(CloudStyleRouter.Frame frame) {
        lastView = null;
        draws = List.of();
        rims = List.of();
        if (closed || frame == null) {
            return;
        }
        TileStore<GpuBuffer> store = frame.store();
        lastStore = store;
        CloudSource source = environment.source();
        if (source == null) {
            forgetMeshes(store);
            return;
        }
        objects.live(source.live());
        long id = source.sourceId();
        if (haveSource && id != sourceId) {
            // A new world, dimension or atmosphere source: nothing of the last one may show. The worker resets itself.
            forgetMeshes(store);
            budget.restart(frame.gameTime());
        }
        haveSource = true;
        sourceId = id;
        // Retain the input to the budget, so its own pressure and step-down still apply.
        requestedDetail = CloudStyleRouter.meshDetail(this, requestedDetail, environment.detail());
        CloudDetail d = budget.effective(requestedDetail);
        if (d != detail) {
            mesher.detail(d);
            if (detail != null) {
                worker.invalidate();
            }
            detail = d;
        }
        SceneSnapshot.Drift low = environment.drift(CloudSource.GROUP_LOW);
        SceneSnapshot.Drift mid = environment.drift(CloudSource.GROUP_MID);
        SceneSnapshot.Drift high = environment.drift(CloudSource.GROUP_HIGH);
        boolean due = worker.due(frame.gameTime(), frame.cameraX(), frame.cameraZ(), low, mid, high);
        if (due) {
            // The rain at the camera, once a cycle, switches the 6 km cull (design 2.3).
            budget.rain(source.rainIntensity(frame.cameraX(), frame.cameraZ()));
        }
        double field = SkyTileGrid.fieldRange(frame.range());
        double deck = SkyTileGrid.deckRange(field);
        // The cull's cap moves a step a tick toward its target, so its edge sweeps in or out without a pop (design 1.9).
        budget.ramp(frame.gameTime(), Math.max(field, deck));
        double fieldRange = budget.cullRange(field);
        double deckRange = budget.cullRange(deck);
        float partial = frame.partialTicks();
        // The worker includes low tile owners of overhanging cumulus. The frame below keeps the full
        // ranges so the per-pixel edge is applied only once.
        SceneSnapshot.View view = new SceneSnapshot.View(frame.cameraX(), frame.cameraY(), frame.cameraZ(), frame.gameTime(),
                environment.dayTime(partial), CloudDistanceFade.capRange(fieldRange), CloudDistanceFade.capRange(deckRange), low,
                mid, high);
        if (due) {
            ground = environment.ground(frame.cameraX(), frame.cameraZ());
            CloudWorker.Cycle cycle = worker.cycle(source, view, ground);
            for (long gone : cycle.expired()) {
                objects.expire(gone, store, gpu);
                built.remove(gone);
            }
            visible = cycle.visible();
        } else {
            worker.topUp(source, view, ground);
        }
        worker.drain(StyleABackend.RESULTS_PER_FRAME, result -> {
            built.add(result.job().key());
            objects.accept(result.output(), store, gpu);
        });
        if (due) {
            holes = holes(visible, built);
        }
        if (worker.failures() > 0 && !warned) {
            warned = true;
            RealisticWorldgen.LOGGER.warn("Style B cloud mesher failed {} time(s); the first failure:", worker.failures(),
                    worker.firstFailure());
        }
        double sourceTick = source.tick();
        StyleAObjects.View frameView = new StyleAObjects.View(frame.cameraX(), frame.cameraY(), frame.cameraZ(),
                Double.isFinite(sourceTick) ? sourceTick : frame.gameTime() + (double) partial, frame.gameTime(), low, mid,
                high, fieldRange, deckRange, environment.intro(), frame.viewRotationProjection());
        List<StyleAObjects.Draw<GpuBuffer>> shells = new ArrayList<>();
        draws = objects.frame(frameView, store, gpu, shells, partial);
        lastView = frameView;
        if (CloudFadeStats.enabled()) {
            CloudFadeStats.maybeLog("B (puffy_voxel)", System.nanoTime(), objects.fadeTally(), objects::fadeSnapshot);
        }
        rims = shells;
        heldBytes = objects.heldBytes(store);
        budget.update(frame.gameTime(), heldBytes, holes);
        // Memory pressure: outer deck rings go to style A's mesher as their tiles rebuild, before any Detail step.
        mesher.pressure(budget.pressure());
        if (budget.fallbackReason() != null && !warnedFallback) {
            warnedFallback = true;
            RealisticWorldgen.LOGGER.warn("Cloud style B over budget: {}", budget.fallbackReason());
        }
        frames++;
    }

    /** Objects in range at the last cycle that have never been built. */
    static int holes(long[] visible, Set<Long> built) {
        int n = 0;
        for (long key : visible) {
            if (!built.contains(key)) {
                n++;
            }
        }
        return n;
    }

    private void forgetMeshes(TileStore<GpuBuffer> store) {
        objects.clear(store, gpu);
        built.clear();
        visible = new long[0];
        holes = 0;
    }

    @Override
    public void render(RenderPass pass, CloudStyleRouter.Frame frame) {
        faces = drawBodies(pass, frame);
        rimFaces = draw(pass, frame, CloudPipelines.compiled(CloudPipelines.rim()), rims, null);
    }

    /**
     * The bodies (CLOUD-EDGE-FADE.md): the opaque group first (draws wholly inside 0.75 of their edge end, MESH_OPAQUE), then
     * the blended edge group (draws reaching the band, MESH_EDGE), each nearest first. Returns the faces sent.
     */
    private long drawBodies(RenderPass pass, CloudStyleRouter.Frame frame) {
        return draw(pass, frame, CloudPipelines.compiled(CloudPipelines.MESH_OPAQUE), draws, Boolean.FALSE)
                + draw(pass, frame, CloudPipelines.compiled(CloudPipelines.MESH_EDGE), draws, Boolean.TRUE);
    }

    /** Draws one list with one pipeline (only the draws whose band flag equals {@code band}; null: all); returns the faces sent. */
    private static long draw(RenderPass pass, CloudStyleRouter.Frame frame, CompiledRenderPipeline pipeline,
                             List<StyleAObjects.Draw<GpuBuffer>> list, Boolean band) {
        if (list.isEmpty() || frame == null || pipeline == null) {
            return 0;
        }
        GpuBuffer frameUbo = frame.uniforms().current();
        if (frameUbo == null) {
            return 0;
        }
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer();
        if (indexBuffer == null) {
            return 0;
        }
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        RenderSystem.bindDefaultUniforms(pass);
        pass.setPipeline(pipeline);
        CloudPipelines.bindNoise(pass);
        pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
        pass.setIndexBuffer(indexBuffer, indices.type());
        long sent = 0;
        for (StyleAObjects.Draw<GpuBuffer> d : list) {
            GpuBuffer buffer = d.buffer();
            if (buffer == null || buffer.isClosed() || (band != null && d.band() != band)) {
                continue;
            }
            GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(view,
                    new Vector4f(d.upper(), d.complement() ? 0f : 1f, d.edgeEnd(), d.alpha()),
                    new Vector3f(d.cellX(), d.cellY(), d.cellZ()), d.model());
            pass.setUniform("DynamicTransforms", transform);
            int[] runs = d.runs();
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
        return sent;
    }

    @Override
    public void endFrame() {
        // The frame uniform ring is the router's; style B keeps no ring of its own.
    }

    /** The switch closes outside a pass. Retire only this backend's handles, even while game time is paused. */
    @Override
    public void close() {
        closed = true;
        worker.close();
        if (lastStore != null) objects.clear(lastStore, gpu);
        lastStore = null;
        built.clear();
        draws = List.of();
        rims = List.of();
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** Why style B should give way to style A (CR20 shows it in the option label and a toast), or null. */
    public String fallbackReason() {
        return budget.fallbackReason();
    }

    /** The Detail style B builds at now (one step under the chosen one after a step-down). */
    public CloudDetail effectiveDetail() {
        return detail;
    }

    /** Whether the 6 km rain cull is on. */
    public boolean rainCull() {
        return budget.rainCull();
    }

    /** The memory pressure: how many outer rings of voxel deck parts style A's mesher builds instead. */
    public int pressure() {
        return budget.pressure();
    }

    /** The rain cull's current cap in blocks (infinite when nothing is culled; it ramps, never switches). */
    public double cullCap() {
        return budget.cullCap();
    }

    /** Bytes of the meshes held at the last prepare. */
    public long heldBytes() {
        return heldBytes;
    }

    /** Tiles and storms in range never built, at the last cycle. */
    public int holes() {
        return holes;
    }

    /** Body and rim draws this frame. */
    public int drawsThisFrame() {
        return draws.size() + rims.size();
    }

    /** Body and rim faces sent by the last draw. */
    public long facesLastFrame() {
        return faces + rimFaces;
    }

    /** This frame's body draws, nearest first (for tests and the debug readout). */
    List<StyleAObjects.Draw<GpuBuffer>> bodyDraws() {
        return draws;
    }

    /** This frame's rim draws, farthest first. */
    List<StyleAObjects.Draw<GpuBuffer>> rimDraws() {
        return rims;
    }

    /** The keys of the tiles and storms in range at the last cycle (what the worker planned with). */
    long[] visibleKeys() {
        return visible.clone();
    }

    /** The worker's builder (tests read its counters). */
    StyleBTileMesher mesher() {
        return mesher;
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
