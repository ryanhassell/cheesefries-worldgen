package org.realisticworldgen.client.clouds.style.a;

import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.CloudOptions;
import org.realisticworldgen.client.clouds.CloudOptions.TransitionStatus;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.CloudFrameUniform;
import org.realisticworldgen.client.clouds.gpu.CloudPipelines;
import org.realisticworldgen.fabric.RealisticWorldgen;
import java.util.Arrays;
import java.util.List;

/** Optional deck and distant storm transitions on the native single-sample Vulkan path. */
public final class SmoothCloudTransitions extends CoverageLease<RenderTarget> {
    private static final boolean TRACE = Boolean.getBoolean("realistic_worldgen.cloudCoverageTrace");
    private static final int MAX_RUNS = 1024;
    final java.util.Set<StyleAObjects.Draw<GpuBuffer>> rises =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final GpuBufferSlice[] slices = new GpuBufferSlice[MAX_RUNS];
    private int sliceCount, runs, faces;
    private boolean reported, stormSwap;
    // DynamicGpuData can retain a previous write for deduplication. Never
    // mutate a transform during the frame in which it has been submitted.
    private final DynamicGpuData.Transform[] transforms = new DynamicGpuData.Transform[MAX_RUNS];
    private final DynamicGpuData.Transform identity = transform();
    private static DynamicGpuData.Transform transform() {
        return new DynamicGpuData.Transform(new Matrix4f(), new Vector4f(1f), new Vector3f(), new Matrix4f());
    }
    private boolean stock, ready, warned, stale;
    private CompiledRenderPipeline mesh, blend;
    private RenderPassDescriptor descriptor;
    private CloudStyleRouter.Frame prepared;
    private GpuTextureView sceneDepth;

    private static boolean fits(int width, int height, int limit) {
        // Single RGBA8+D32 pair, at most 28.125 MiB at QHD. Never upscale depth.
        return width > 0 && height > 0 && width <= limit && height <= limit
                && (long) width * height <= 2560L * 1440L;
    }

    static boolean permitted(int width, int height, int limit, boolean improved, float rainHeight) {
        return !improved && fits(width, height, limit) && Float.isFinite(rainHeight)
                && rainHeight > HazeModel.heightBlocks(0.01);
    }

    static boolean supported(String api, DeviceType type, CloudStatus status, boolean active, boolean custom) {
        return active && status == CloudStatus.FANCY && !custom
                && type == DeviceType.DISCRETE && "Vulkan".equalsIgnoreCase(api);
    }

    private static boolean checked, compatible;
    private static boolean nativeRenderer() {
        if (!checked) {
            var loader = FabricLoader.getInstance();
            compatible = !loader.isModLoaded("iris") && !loader.isModLoaded("vulkanmod")
                    && !loader.isModLoaded("canvas") && !loader.isModLoaded("optifabric")
                    && !loader.isModLoaded("resolutioncontrol") && !loader.isModLoaded("betterclouds");
            checked = true;
        }
        return compatible;
    }

    static TransitionStatus settings(CloudStatus status, boolean styleA, boolean improved) {
        if (status != CloudStatus.FANCY) return TransitionStatus.FANCY;
        if (!styleA) return TransitionStatus.STYLE;
        return improved ? TransitionStatus.TRANSPARENCY : TransitionStatus.READY;
    }

    /** Check what the player can select even when the game is paused or at the title screen.
     *  Being between storms is not a reason to disable this option. */
    public static TransitionStatus availability() {
        var client = Minecraft.getInstance();
        if (client == null || client.options == null) return TransitionStatus.UNAVAILABLE;
        var status = client.options.getCloudStatus();
        var setting = settings(status, CloudOptions.STYLE.get() == CloudStyle.VANILLA_EVOLVED,
                client.options.improvedTransparency().get());
        if (setting != TransitionStatus.READY) return setting;
        var renderer = client.gameRenderer;
        var device = RenderSystem.tryGetDevice();
        if (renderer == null || device == null) return TransitionStatus.UNAVAILABLE;
        var info = device.getDeviceInfo();
        if (!supported(info.backendName(), info.type(), status, true, !nativeRenderer())) return TransitionStatus.BACKEND;
        var main = renderer.mainRenderTarget();
        if (!nativeSize(client, main)) return TransitionStatus.UNAVAILABLE;
        if (!fits(main.width, main.height, info.limits().maxTextureSize())) return TransitionStatus.SIZE;
        if (renderer.useImprovedTransparency()) return TransitionStatus.TRANSPARENCY;
        return CloudStyleRouter.coverageFailed() ? TransitionStatus.UNAVAILABLE : TransitionStatus.READY;
    }

    static boolean valid(GpuTextureView view, int w, int h, GpuFormat format) {
        return view != null && !view.isClosed() && view.texture() != null && !view.texture().isClosed()
                && view.baseMipLevel() == 0 && view.getWidth(0) == w && view.getHeight(0) == h
                && view.texture().getFormat() == format;
    }

    private static boolean nativeSize(Minecraft client, RenderTarget main) {
        return main != null && main.getClass() == MainTarget.class
                && main.width == client.getWindow().getWidth() && main.height == client.getWindow().getHeight()
                && valid(main.getColorTextureView(), main.width, main.height, GpuFormat.RGBA8_UNORM)
                && valid(main.getDepthTextureView(), main.width, main.height, GpuFormat.D32_FLOAT);
    }

    @Override RenderTarget create() {
        return new RenderTarget("Cloud coverage", GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT) {};
    }

    @Override void initialize(RenderTarget target, int width, int height) {
        target.resize(width, height);
        if (!valid(target.getColorTextureView(), width, height, GpuFormat.RGBA8_UNORM)
                || !valid(target.getDepthTextureView(), width, height, GpuFormat.D32_FLOAT)) {
            throw new IllegalStateException("Cloud capture attachments do not match the viewport");
        }
        var builder = RenderPassDescriptor.builder(() -> "Nearest cloud transition", RenderPassLayouts.COLOR_DEPTH);
        builder.withAttachment(target.getColorTextureView(), new Vector4f(0f));
        builder.withAttachment(target.getDepthTextureView(), 0f);
        descriptor = builder.build();
    }

    @Override void dispose(RenderTarget target) {
        descriptor = null;
        clearSlices(0);
        target.destroyBuffers();
    }

    private void clearSlices(int used) {
        if (sliceCount > used) Arrays.fill(slices, used, sliceCount, null);
        sliceCount = used;
    }

    private GpuBufferSlice slice(int index, GpuBuffer buffer, long offset, long length) {
        GpuBufferSlice s = slices[index];
        if (s == null || s.buffer() != buffer || s.offset() != offset || s.length() != length) {
            slices[index] = s = buffer.slice(offset, length);
        }
        if (index >= sliceCount) sliceCount = index + 1;
        return s;
    }

    private void clearFrame() {
        ready = false;
        mesh = blend = null;
        prepared = null;
        sceneDepth = null;
        stormSwap = false;
        rises.clear();
    }

    private void skip() {
        ready = false;
        clearSlices(0);
    }

    private void failure(RuntimeException ex, boolean bound) {
        failLease();
        clearFrame();
        if (!bound) reset();
        if (!warned) {
            warned = true;
            RealisticWorldgen.LOGGER.warn("Optional cloud coverage disabled, retaining standard cloud draws", ex);
        }
    }

    void abort(RuntimeException ex) { failure(ex, true); }

    private static boolean partial(StyleAObjects.Draw<?> d) {
        return d.kind() == StyleAPart.DECK && (d.bandLow() > 0 || d.bandHigh() < 1);
    }

    private static boolean stormKind(StyleAObjects.Draw<?> d) {
        return d.kind() == StyleAPart.STORM || d.kind() == StyleAPart.STORM_FOOT;
    }

    // A resident storm does not sample rank. Keep its ordinary draw and depth.
    private static boolean storm(StyleAObjects.Draw<?> d) {
        return stormKind(d) && (d.bandLow() > 0 || d.bandHigh() < 1);
    }

    // Reuse an already scheduled deck resolve for a single co-located distant swap.
    // Capture BOTH bands: the nearer surface can change across the silhouette.
    // No near atlas, moving pair, partial retirement or competing partial storm.
    static boolean distantSwap(List<? extends StyleAObjects.Draw<?>> draws, int deckRuns) {
        if (deckRuns <= 0) return false;
        int seen = 0, extra = 0, faces = 0;
        double distance = 0;
        float boundary = 0;
        for (int i = 0; i < draws.size(); ++i) {
            var d = draws.get(i);
            if (!stormKind(d)) continue;
            if (!storm(d)) {
                // The pair reaches the blended group. Only preceding residents
                // are guaranteed to have established their depth before both
                // halves. Leave later or interleaved storm draws on fallback.
                if (seen != 0) return false;
                continue;
            }
            if (!d.band() || !(d.distance() >= 512 && d.distance() < d.edgeEnd())
                    || !(d.alpha() > 0 && d.alpha() < 1) || (d.complement() && d.upper() != 1)) return false;
            if (seen != 0 && (distance != d.distance() || boundary != d.alpha())) return false;
            distance = d.distance();
            boundary = d.alpha();
            int bit = (d.kind() == StyleAPart.STORM ? 1 : 4) << (d.complement() ? 1 : 0);
            if ((seen & bit) != 0 || d.runs().length == 0) return false;
            seen |= bit;
            extra += d.runs().length / 2;
            faces += d.faces();
            if (extra > 8 || deckRuns + extra > MAX_RUNS || faces > 16384) return false;
        }
        return seen == 15;
    }

    void prepare(StyleABackend owner, CloudStyleRouter.Frame frame, List<StyleAObjects.Draw<GpuBuffer>> draws) {
        ready = false;
        if (disabled()) return;
        try {
            if (!CloudStyleRouter.coverageActive(owner) || frame.status() != CloudStatus.FANCY) {
                skip(); return;
            }
            var client = Minecraft.getInstance();
            var renderer = client.gameRenderer;
            var main = renderer.mainRenderTarget();
            var device = RenderSystem.tryGetDevice();
            var values = CloudStyleRouter.frameValues();
            if (device == null || values == null || frame.viewRotationProjection() == null || !nativeSize(client, main)) {
                skip(); return;
            }
            var info = device.getDeviceInfo();
            if (!supported(info.backendName(), info.type(), client.options.getCloudStatus(), true, !nativeRenderer())) {
                skip(); return;
            }
            if (!permitted(main.width, main.height, info.limits().maxTextureSize(),
                    client.options.improvedTransparency().get() || renderer.useImprovedTransparency(), values.hazeScaleHeight)) {
                skip(); return;
            }
            boolean validStorm = true;
            runs = faces = 0;
            for (int j = 0; j < draws.size(); ++j) {
                var d = draws.get(j);
                if (storm(d)) validStorm &= d.buffer() != null && !d.buffer().isClosed();
                if (!partial(d)) continue;
                if (d.runs().length == 0 || d.buffer() == null || d.buffer().isClosed()) { skip(); return; }
                runs += d.runs().length / 2;
                faces += d.faces();
            }
            if (runs == 0 || runs > MAX_RUNS) {
                begin(main.getColorTextureView(), main.width, main.height, false);
                skip();
                return;
            }
            // A cold synchronous shader compile must never overlap a driver's march worker.
            if (CloudPipelines.compiling(CloudPipelines.MARCH) || CloudPipelines.compiling(CloudPipelines.MARCH_REFERENCE)
                    || CloudPipelines.coverageFailed()) {
                skip(); return;
            }
            var capture = CloudPipelines.compiled(CloudPipelines.COVERAGE_CAPTURE);
            mesh = CloudPipelines.compiled(CloudPipelines.COVERAGE_MESH);
            blend = CloudPipelines.compiled(CloudPipelines.COVERAGE_BLEND);
            if (!valid(capture) || !valid(mesh) || !valid(blend) || !CloudPipelines.coverageNoiseReady()) {
                skip(); return;
            }
            var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
            var index = indices.getBuffer();
            var ubo = frame.uniforms().current();
            if (index == null || index.isClosed() || ubo == null || ubo.isClosed()) {
                skip(); return;
            }
            if (!begin(main.getColorTextureView(), main.width, main.height, true)) {
                skip(); return;
            }
            var target = target();
            if (!valid(target.getColorTextureView(), main.width, main.height, GpuFormat.RGBA8_UNORM)
                    || !valid(target.getDepthTextureView(), main.width, main.height, GpuFormat.D32_FLOAT)) {
                reset(); skip(); return;
            }
            stormSwap = validStorm && distantSwap(draws, runs);
            float storm = StyleABackend.stormEdge(values);
            int used = 0, current = 0;
            try (RenderPass pass = device.createCommandEncoder().createRenderPass(descriptor)) {
                pass.setPipeline(capture);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform(CloudFrameUniform.BLOCK, ubo);
                pass.setIndexBuffer(index, indices.type());
                CloudPipelines.bindNoise(pass);
                for (int j = 0; j < draws.size(); ++j) {
                    var d = draws.get(j);
                    if (stormSwap && storm(d)) faces += d.faces();
                    else if (!partial(d)) continue;
                    float mix = StyleABackend.edgeMix(d.kind(), d.edgeEnd(), storm);
                    DynamicGpuData.Transform tx = transforms[current];
                    if (tx == null) transforms[current] = tx = transform();
                    ++current;
                    ((Matrix4f) tx.modelView()).set(frame.viewRotationProjection());
                    ((Vector4f) tx.colorModulator()).set(d.upper(), d.complement() ? -mix : 1 + mix, d.edgeEnd(), d.alpha());
                    ((Vector3f) tx.modelOffset()).set(d.cellX(), d.cellY(), d.cellZ());
                    ((Matrix4f) tx.textureMatrix()).set(d.model());
                    pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(tx));
                    int[] ranges = d.runs();
                    for (int i = 0; i < ranges.length; i += 2) {
                        long offset = (long) ranges[i] * PackedFace.BYTES, length = (long) ranges[i + 1] * PackedFace.BYTES;
                        if (offset < 0 || length <= 0 || offset + length > d.buffer().size()) {
                            skip(); return;
                        }
                        pass.setVertexBuffer(0, slice(used++, d.buffer(), offset, length));
                        pass.drawIndexed(6, ranges[i + 1], 0, 0, 0);
                    }
                }
            }
            runs = used;
            clearSlices(used);
            prepared = frame;
            sceneDepth = main.getDepthTextureView();
        } catch (RuntimeException ex) {
            failure(ex, false);
        }
    }

    private static boolean valid(CompiledRenderPipeline pipeline) {
        return pipeline != null && !pipeline.isClosed();
    }

    static boolean compatiblePass(RenderPass pass) {
        return pass != null && pass.layout() == RenderPassLayouts.COLOR_DEPTH
                && pass.activeSubpass() == RenderPassLayouts.COLOR_DEPTH.subpass(0);
    }

    boolean enter(StyleABackend owner, RenderPass pass, CloudStyleRouter.Frame frame) {
        ready = false;
        if (disabled() || prepared == null || prepared != frame) return false;
        try {
            var client = Minecraft.getInstance();
            var main = client.gameRenderer.mainRenderTarget();
            if (!compatiblePass(pass)) {
                skip();
                failLease();
                return false;
            }
            if (!CloudStyleRouter.coverageActive(owner) || client.options.getCloudStatus() != CloudStatus.FANCY
                    || client.options.improvedTransparency().get() || client.gameRenderer.useImprovedTransparency()
                    || !nativeSize(client, main)
                    || !matches(main.getColorTextureView(), main.width, main.height)
                    || main.getDepthTextureView() != sceneDepth || !valid(mesh) || !valid(blend)) {
                skip();
                stale = true; // Retry after the new native size has stabilized.
                return false;
            }
            ready = true;
            return true;
        } catch (RuntimeException ex) {
            failure(ex, true);
            return false;
        }
    }

    // Only condition storms whose complete pair participated in capture.
    boolean switchMesh(RenderPass pass, CompiledRenderPipeline fallback, StyleAObjects.Draw<?> d) {
        if (!ready) return false;
        boolean normal = d.kind() != StyleAPart.DECK && !(stormSwap && storm(d));
        if (stock == normal) return false;
        if (normal) {
            pass.setPipeline(fallback);
            stock = true;
        } else bind(pass, fallback);
        return true;
    }

    void bind(RenderPass pass, CompiledRenderPipeline fallback) {
        stock = false;
        pass.setPipeline(ready ? mesh : fallback);
        if (ready) pass.setUniform("CloudFront", target().getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
    }

    // R is unused on a plain non-complementary draw. Mark only unpaired rises.
    float upper(StyleAObjects.Draw<GpuBuffer> d) {
        return ready && !stock && rises.contains(d) ? -1f : d.upper();
    }

    void finish(RenderPass pass) {
        if (!ready) return;
        pass.setPipeline(blend);
        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(identity));
        pass.setUniform("GrowthColour", target().getColorTextureView(), nearest);
        pass.setUniform("GrowthDepth", target().getDepthTextureView(), nearest);
        pass.draw(6, 1, 0, 0);
        if (TRACE && !reported) {
            reported = true;
            RealisticWorldgen.LOGGER.info("CloudCoverage resolved game={} size={}x{} extraRuns={} extraFaces={} scope=deck stormSwap={} rises={}",
                    prepared.gameTime(), target().width, target().height, runs, faces, stormSwap, rises.size());
        }
    }

    void endFrame() {
        clearFrame();
        endLease();
        if (stale) {
            stale = false;
            reset();
        }
    }

    void close() {
        clearFrame();
        closeLease();
    }
}
