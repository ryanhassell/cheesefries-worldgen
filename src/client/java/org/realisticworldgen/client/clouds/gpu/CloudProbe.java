package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitRenderPassProvider;
import net.minecraft.client.renderer.oit.OitStage;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.style.c.SoftCloudRecords;
import org.realisticworldgen.client.clouds.style.c.SoftFieldPack;
import org.realisticworldgen.client.clouds.style.c.SoftMarchReference;
import org.realisticworldgen.client.clouds.style.c.SoftStormPack;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

/**
 * The single in-game test that settles the spike (CLOUD-RENDERER.md 2.7), switched by {@code /planetclouds probe on|off}.
 * Every frame it draws, from one face buffer uploaded once through the {@link TileStore}:
 *
 * <ol>
 *   <li>three style-A cubes at 100 m, 1.5 km and 20 km (the last at Y 1,000) with {@code MESH_OPAQUE};</li>
 *   <li>one style-B rim cube with {@code MESH_RIM} (classic transparency) or {@code MESH_RIM_OIT} (improved);</li>
 *   <li>a test sphere marched at 300 m by {@code MARCH} into two half-resolution targets in {@code prepare}, drawn by
 *       {@code COMPOSITE} with a written depth. The sphere is one cumulus record marched in reference mode
 *       ({@link CloudProbeMarch}, which a test renders through the style C mirror).</li>
 * </ol>
 *
 * <p>It logs once, 200 frames after it starts: the backend name and device type, the compile status of all seven
 * pipelines, the face-buffer upload count (must be 1) and the march time from GPU timestamps. Render thread only. A
 * failure switches the probe off with one log line; it never takes the frame down.
 */
public final class CloudProbe {
    /** The probe's tile key in the shared store; real tiles never use it. */
    public static final long PROBE_KEY = Long.MIN_VALUE;
    /** Frames after the first upload at which the probe reports. */
    public static final int REPORT_FRAME = 200;
    private static final int NOISE_W = 1024, NOISE_H = 512;
    private static final int TIMESTAMP_SLOTS = 4;

    private final CloudProbeScene scene;
    private Map<String, Boolean> compileStatus;
    private boolean started, reported;
    private int frames;
    private int textureUploads;
    private GpuTexture layerMap, noise, marchColor, marchHit, records, bubbles, storms;
    private GpuTextureView layerMapView, noiseView, marchColorView, marchHitView, recordsView, bubblesView, stormsView;
    private MappableRingBuffer marchUbo, marchFieldUbo;
    private boolean marched;
    /** The sphere's record grid and the march frame (CloudProbeMarch), fixed when the probe starts. */
    private SoftCloudRecords.Grid probeRecords;
    private SoftMarchReference.Frame probeFrame;
    private GpuQueryPool timestamps;
    private boolean timestampsUnsupported;
    private double marchMs = Double.NaN;

    public CloudProbe(CloudProbeScene scene) {
        this.scene = scene;
    }

    public CloudProbeScene scene() {
        return scene;
    }

    /**
     * The prepare hook (no render pass open): first-frame setup, then this frame's march. {@code store} has already
     * been drained this frame by the router.
     */
    public void prepare(TileStore<GpuBuffer> store, CloudGpuFrame frame, double cameraX, double cameraY, double cameraZ,
                        Matrix4f viewRotationProjection) {
        if (!started) {
            started = true;
            compileStatus = CloudPipelines.precompile();
            store.offer(new PackedTile(PROBE_KEY, new PackedTile.Faces(scene.faces(), allRange(scene.faceCount())), null,
                    scene.anchorX(), scene.anchorY(), scene.anchorZ(), 1, 1, 1));
            uploadTextures();
        }
        march(frame, cameraX, cameraY, cameraZ, viewRotationProjection);
        frames++;
        if (!reported && frames >= REPORT_FRAME) {
            reported = true;
            report(store);
        }
    }

    private static int[] allRange(int faces) {
        // The probe's buffer is a concatenation of objects, each direction-sorted on its own; to the store it is one
        // range, and the probe draws each object's own ranges.
        return new int[] {0, faces, faces, faces, faces, faces, faces};
    }

    /** Classic transparency, inside the main pass: bodies, rims, then the sphere composite. */
    public void render(RenderPass pass, TileStore<GpuBuffer> store, CloudGpuFrame frame, double cameraX, double cameraY, double cameraZ) {
        GpuBuffer faces = faceBuffer(store);
        GpuBuffer frameUbo = frame.current();
        if (faces == null || frameUbo == null) {
            return;
        }
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        RenderSystem.bindDefaultUniforms(pass);
        drawObjects(pass, CloudPipelines.compiled(CloudPipelines.MESH_OPAQUE), false, faces, frameUbo, view, cameraX, cameraY, cameraZ);
        drawObjects(pass, CloudPipelines.compiled(CloudPipelines.MESH_RIM), true, faces, frameUbo, view, cameraX, cameraY, cameraZ);
        composite(pass, frameUbo);
    }

    /**
     * Improved transparency, once per OIT stage. At DEPTH_BOUNDS the opaque cubes and the sphere composite go straight
     * into the main colour and depth (a pass of our own: the main pass is closed by now), so every later stage's
     * translucents test against them. The rim cube then follows vanilla's cloud sequence into the cloud-depth target.
     */
    public void renderOit(OitStage stage, GpuTextureView mainDepth, OitRenderPassProvider.Parameters params,
                          TileStore<GpuBuffer> store, CloudGpuFrame frame, double cameraX, double cameraY, double cameraZ) {
        GpuBuffer faces = faceBuffer(store);
        GpuBuffer frameUbo = frame.current();
        if (faces == null || frameUbo == null) {
            return;
        }
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        if (stage == OitStage.DEPTH_BOUNDS) {
            RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            try (RenderPass pass = encoder.createRenderPass(() -> "rwg cloud probe (opaque, OIT frame)", main.getColorTextureView(),
                    Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty())) {
                RenderSystem.bindDefaultUniforms(pass);
                drawObjects(pass, CloudPipelines.compiled(CloudPipelines.MESH_OPAQUE), false, faces, frameUbo, view, cameraX, cameraY, cameraZ);
                composite(pass, frameUbo);
            }
        }
        CompiledRenderPipeline rim = CloudPipelines.compiled(CloudPipelines.MESH_RIM_OIT.getPipeline(stage));
        if (rim == null) {
            return;
        }
        GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        try (RenderPass pass = OitRenderPassProvider.createRenderPass(stage, () -> "rwg cloud probe rims", params)) {
            if (stage == OitStage.DEPTH_BOUNDS) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.BLIT_DEPTH_DURING_DEPTH_BOUNDS));
                pass.setUniform("InSampler", mainDepth, nearest);
                pass.draw(3, 1, 0, 0);
            }
            RenderSystem.bindDefaultUniforms(pass);
            drawObjects(pass, rim, true, faces, frameUbo, view, cameraX, cameraY, cameraZ);
        }
    }

    private GpuBuffer faceBuffer(TileStore<GpuBuffer> store) {
        TileStore.Entry<GpuBuffer> entry = store.get(PROBE_KEY);
        if (entry == null) {
            return null;
        }
        TileStore.Mesh<GpuBuffer> body = entry.mesh(TileStore.Part.BODY);
        return body.faces() == scene.faceCount() ? body.buffer() : null;
    }

    /** Draws the body objects (rim false) or the rim objects (rim true), each with its own model matrix and only the
     *  direction ranges that can face the camera. */
    private void drawObjects(RenderPass pass, CompiledRenderPipeline pipeline, boolean rim, GpuBuffer faces, GpuBuffer frameUbo,
                             Matrix4f view, double cameraX, double cameraY, double cameraZ) {
        if (pipeline == null) {
            return;
        }
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer();
        if (indexBuffer == null) {
            return;
        }
        pass.setPipeline(pipeline);
        if (!rim) CloudPipelines.bindNoise(pass);
        pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
        pass.setIndexBuffer(indexBuffer, indices.type());
        for (CloudProbeScene.ProbeObject object : scene.objects()) {
            if (object.rim() != rim) {
                continue;
            }
            Matrix4f model = TileTransform.model(object.originX(), object.originY(), object.originZ(), 0, 0,
                    cameraX, cameraY, cameraZ, object.cellX(), object.cellY(), object.cellZ());
            double[] b = object.bounds();
            int mask = TileTransform.visibleDirections(b[0] - cameraX, b[1] - cameraY, b[2] - cameraZ,
                    b[3] - cameraX, b[4] - cameraY, b[5] - cameraZ);
            int[] runs = TileTransform.runs(object.start(), mask);
            if (runs.length == 0) {
                continue;
            }
            GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(view,
                    new Vector4f(1, 1, 1, 1), new Vector3f(), model);
            pass.setUniform("DynamicTransforms", transform);
            for (int i = 0; i < runs.length; i += 2) {
                // A slice offset, never firstInstance: a non-zero firstInstance is refused on devices without
                // nonZeroFirstInstance, so objects sharing one buffer are addressed by slice.
                pass.setVertexBuffer(0, faces.slice((long) runs[i] * PackedFace.BYTES, (long) runs[i + 1] * PackedFace.BYTES));
                pass.drawIndexed(6, runs[i + 1], 0, 0, 0);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Style C: the sphere
    // ---------------------------------------------------------------------------------------------------------------

    private void uploadTextures() {
        GpuDevice device = RenderSystem.getDevice();
        CommandEncoder encoder = device.createCommandEncoder();
        int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;
        int n = CloudProbeScene.LAYER_TEXELS;
        layerMap = device.createTexture(() -> "rwg cloud probe layer map", usage, GpuFormat.RGBA16_FLOAT, n, n, 1, 1);
        layerMapView = device.createTextureView(layerMap);
        noise = device.createTexture(() -> "rwg cloud probe noise", usage, GpuFormat.R8_UNORM, NOISE_W, NOISE_H, 1, 1);
        noiseView = device.createTextureView(noise);
        byte[] map = scene.layerMap();
        ByteBuffer data = MemoryUtil.memAlloc(map.length);
        try {
            data.put(map).flip();
            encoder.writeToTexture(layerMap, data, 0, 0, 0, 0, n, n);
        } finally {
            MemoryUtil.memFree(data);
        }
        // The march runs in noise mode 0 (the reference's noise) and never reads the atlas; a constant one keeps it bound.
        ByteBuffer flat = MemoryUtil.memAlloc(NOISE_W * NOISE_H);
        try {
            for (int i = 0; i < NOISE_W * NOISE_H; i++) {
                flat.put((byte) 0xFF);
            }
            flat.flip();
            encoder.writeToTexture(noise, flat, 0, 0, 0, 0, NOISE_W, NOISE_H);
        } finally {
            MemoryUtil.memFree(flat);
        }
        // CR18: the sphere is one cumulus record (CloudProbeMarch), which the reference-mode march draws; no storms.
        SoftCloudRecords.Grid grid = CloudProbeMarch.records(scene);
        probeRecords = grid;
        probeFrame = CloudProbeMarch.frame(scene);
        records = device.createTexture(() -> "rwg cloud probe records", usage, GpuFormat.RGBA32_FLOAT, grid.width(), grid.side, 1, 1);
        recordsView = device.createTextureView(records);
        bubbles = device.createTexture(() -> "rwg cloud probe bubbles", usage, GpuFormat.RGBA32_FLOAT, SoftFieldPack.BUBBLE_ROW_TEXELS, SoftFieldPack.BUBBLE_SLOTS, 1, 1);
        bubblesView = device.createTextureView(bubbles);
        storms = device.createTexture(() -> "rwg cloud probe storms", usage, GpuFormat.RGBA32_FLOAT, SoftStormPack.ROW_TEXELS, SoftFieldPack.BUBBLE_SLOTS, 1, 1);
        stormsView = device.createTextureView(storms);
        ByteBuffer rec = MemoryUtil.memAlloc(grid.data.length * 4).order(ByteOrder.nativeOrder());
        try {
            rec.asFloatBuffer().put(grid.data);
            encoder.writeToTexture(records, rec, 0, 0, 0, 0, grid.width(), grid.side);
        } finally {
            MemoryUtil.memFree(rec);
        }
        clearFloatTexture(encoder, bubbles, SoftFieldPack.BUBBLE_ROW_TEXELS, SoftFieldPack.BUBBLE_SLOTS);
        clearFloatTexture(encoder, storms, SoftStormPack.ROW_TEXELS, SoftFieldPack.BUBBLE_SLOTS);
        textureUploads += 5;
    }

    /** Writes zeros into a float texture (the probe's bubble and storm textures: it has no storm). */
    private static void clearFloatTexture(CommandEncoder encoder, GpuTexture texture, int w, int h) {
        ByteBuffer zeros = MemoryUtil.memCalloc(w * h * 16);
        try {
            encoder.writeToTexture(texture, zeros, 0, 0, 0, 0, w, h);
        } finally {
            MemoryUtil.memFree(zeros);
        }
    }

    private void ensureMarchTargets() {
        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        int w = Math.max(1, main.width / 2), h = Math.max(1, main.height / 2);
        if (marchColor != null && marchColor.getWidth(0) == w && marchColor.getHeight(0) == h) {
            return;
        }
        closeMarchTargets();
        GpuDevice device = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
        marchColor = device.createTexture(() -> "rwg cloud march colour", usage, GpuFormat.RGBA16_FLOAT, w, h, 1, 1);
        marchHit = device.createTexture(() -> "rwg cloud march hit", usage, GpuFormat.R32_FLOAT, w, h, 1, 1);
        marchColorView = device.createTextureView(marchColor);
        marchHitView = device.createTextureView(marchHit);
    }

    private void closeMarchTargets() {
        if (marchColorView != null) marchColorView.close();
        if (marchHitView != null) marchHitView.close();
        if (marchColor != null) marchColor.close();
        if (marchHit != null) marchHit.close();
        marchColor = marchHit = null;
        marchColorView = marchHitView = null;
        marched = false;
    }

    private void march(CloudGpuFrame frame, double cameraX, double cameraY, double cameraZ, Matrix4f viewRotationProjection) {
        marched = false;
        CompiledRenderPipeline pipeline = CloudPipelines.compiled(CloudPipelines.MARCH);
        GpuBuffer frameUbo = frame.current();
        if (pipeline == null || frameUbo == null || layerMapView == null || probeRecords == null) {
            return;
        }
        ensureMarchTargets();
        if (marchUbo == null) {
            marchUbo = new MappableRingBuffer(() -> "rwg cloud probe march", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
                    CloudPipelines.MARCH_UBO_SIZE);
        }
        // CR18: through CloudProbeMarch, as a test renders it: camera, layer window, record grid and anchor share one
        // 65,536-block offset (so float precision holds anywhere on the planet), reference mode at density 1
        // (DriftAndTier = (0, 0, 0, 1)), the sphere record and a slab around it.
        float[] inverse = new float[16];
        new Matrix4f(viewRotationProjection).invert().get(inverse);
        double[] inverseD = new double[16];
        for (int i = 0; i < 16; i++) {
            inverseD[i] = inverse[i];
        }
        SoftMarchReference.Camera cam = CloudProbeMarch.camera(cameraX, cameraY, cameraZ, inverseD);
        try (GpuBufferSlice.MappedView view = marchUbo.currentBuffer().map(false, true)) {
            CloudMarchUniform.write(view.data().order(ByteOrder.nativeOrder()), CloudProbeMarch.marchValues(inverse, cam));
        }
        if (marchFieldUbo == null) {
            marchFieldUbo = new MappableRingBuffer(() -> "rwg cloud probe march field",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, CloudPipelines.MARCH_FIELD_UBO_SIZE);
        }
        try (GpuBufferSlice.MappedView view = marchFieldUbo.currentBuffer().map(false, true)) {
            CloudMarchFieldUniform.write(view.data().order(ByteOrder.nativeOrder()),
                    CloudProbeMarch.fieldValues(probeFrame, probeRecords, cam));
        }
        GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        GpuSampler repeat = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        int slot = frames % TIMESTAMP_SLOTS;
        readTimestamp(slot);
        writeTimestamp(encoder, slot * 2);
        var descriptor = RenderPassDescriptor.builder(() -> "rwg cloud probe march")
                .withColorAttachment(marchColorView, Optional.of(new Vector4f(0, 0, 0, 0)))
                .withColorAttachment(marchHitView, Optional.of(new Vector4f(0, 0, 0, 0)))
                .build();
        try (RenderPass pass = encoder.createRenderPass(descriptor)) {
            pass.setPipeline(pipeline);
            pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
            pass.setUniform("CloudMarch", marchUbo.currentBuffer());
            pass.setUniform(CloudMarchFieldUniform.BLOCK, marchFieldUbo.currentBuffer());
            pass.setUniform("CloudLayerMap", layerMapView, nearest);
            pass.setUniform("CloudNoise", noiseView, repeat);
            pass.setUniform("CloudRecords", recordsView, nearest);
            pass.setUniform("CloudBubbles", bubblesView, nearest);
            pass.setUniform("CloudStorms", stormsView, nearest);
            pass.draw(3, 1, 0, 0);
        }
        writeTimestamp(encoder, slot * 2 + 1);
        marched = true;
    }

    private void writeTimestamp(CommandEncoder encoder, int index) {
        if (timestampsUnsupported) {
            return;
        }
        try {
            if (timestamps == null) {
                timestamps = RenderSystem.getDevice().createTimestampQueryPool(TIMESTAMP_SLOTS * 2);
            }
            encoder.writeTimestamp(timestamps, index);
        } catch (RuntimeException e) {
            timestampsUnsupported = true;
            RealisticWorldgen.LOGGER.info("Cloud probe: GPU timestamps unavailable ({})", e.toString());
        }
    }

    /** Reads the slot written {@value #TIMESTAMP_SLOTS} frames ago, if the GPU has finished it. */
    private void readTimestamp(int slot) {
        if (timestamps == null || timestampsUnsupported || frames < TIMESTAMP_SLOTS) {
            return;
        }
        try {
            OptionalLong start = timestamps.getValue(slot * 2), end = timestamps.getValue(slot * 2 + 1);
            if (start.isPresent() && end.isPresent() && end.getAsLong() >= start.getAsLong()) {
                double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
                marchMs = (end.getAsLong() - start.getAsLong()) * (period > 0 ? period : 1) / 1e6;
            }
        } catch (RuntimeException e) {
            timestampsUnsupported = true;
        }
    }

    private void composite(RenderPass pass, GpuBuffer frameUbo) {
        CompiledRenderPipeline pipeline = CloudPipelines.compiled(CloudPipelines.COMPOSITE);
        if (pipeline == null || !marched || marchColorView == null || marchUbo == null) {
            return;
        }
        GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        pass.setPipeline(pipeline);
        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy()));
        pass.setUniform(CloudFrameUniform.BLOCK, frameUbo);
        pass.setUniform("CloudMarch", marchUbo.currentBuffer());
        pass.setUniform("CloudColorSampler", marchColorView, nearest);
        pass.setUniform("CloudHitSampler", marchHitView, nearest);
        pass.draw(3, 1, 0, 0);
    }

    /** The endFrame hook: rotate the march ring as the frame ring rotates. */
    public void endFrame() {
        if (marchUbo != null) {
            marchUbo.rotate();
        }
        if (marchFieldUbo != null) {
            marchFieldUbo.rotate();
        }
    }

    private void report(TileStore<GpuBuffer> store) {
        DeviceInfo info = RenderSystem.getDevice().getDeviceInfo();
        TileStore.Entry<GpuBuffer> entry = store.get(PROBE_KEY);
        int uploads = entry == null ? 0 : entry.version();
        String march = timestampsUnsupported ? "unsupported" : Double.isNaN(marchMs) ? "not yet available" : String.format("%.3f ms", marchMs);
        RealisticWorldgen.LOGGER.info(
                "Cloud probe after {} frames: backend {} ({}), device type {}, pipelines {}, face-buffer uploads {} (must be 1), "
                        + "texture uploads {}, faces {}, march {}",
                frames, info.backendName(), info.name(), info.type(), compileStatus, uploads, textureUploads,
                scene.faceCount(), march);
    }

    /** One line for the chat: where the objects are, so the player can frame them. */
    public String describe() {
        StringBuilder s = new StringBuilder();
        for (CloudProbeScene.ProbeObject o : scene.objects()) {
            s.append(String.format("%s at (%.0f, %.0f, %.0f); ", o.name(), o.centreX(), o.centreY(), o.centreZ()));
        }
        s.append(String.format("C sphere 300 m at (%.0f, %.0f, %.0f)", scene.sphereX(), scene.sphereY(), scene.sphereZ()));
        return s.toString();
    }

    public boolean reported() {
        return reported;
    }

    /** Frees every GPU object the probe made (the store's buffer is freed by the store). */
    public void close() {
        closeMarchTargets();
        if (layerMapView != null) layerMapView.close();
        if (noiseView != null) noiseView.close();
        if (layerMap != null) layerMap.close();
        if (noise != null) noise.close();
        if (recordsView != null) recordsView.close();
        if (bubblesView != null) bubblesView.close();
        if (stormsView != null) stormsView.close();
        if (records != null) records.close();
        if (bubbles != null) bubbles.close();
        if (storms != null) storms.close();
        records = bubbles = storms = null;
        recordsView = bubblesView = stormsView = null;
        if (marchFieldUbo != null) {
            marchFieldUbo.close();
            marchFieldUbo = null;
        }
        layerMap = noise = null;
        layerMapView = noiseView = null;
        if (marchUbo != null) {
            marchUbo.close();
            marchUbo = null;
        }
        if (timestamps != null) {
            timestamps.close();
            timestamps = null;
        }
    }
}
