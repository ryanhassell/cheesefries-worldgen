package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureHandle;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.realisticworldgen.client.clouds.PackedFace;

import java.io.IOException;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The cloud renderer's pipelines, vertex format and bind group layouts. None is registered in
 * {@code RenderPipelines}: {@code PipelineCache.get} compiles an unknown pipeline on first use, from
 * {@code assets/realistic_worldgen/shaders/**}, so {@link #precompile} runs them once at a quiet moment and a failure
 * returns null (the fallback signal) instead of throwing. The two marches take the driver seconds, so they compile in
 * the background ({@link BackgroundPipeline}) and {@link #compiling} tells "not yet" from "failed".
 *
 * <p>Render thread only for everything that compiles.
 */
public final class CloudPipelines {
    private CloudPipelines() {}

    private static final Identifier NOISE = id("textures/environment/cloud_noise.png");
    private static TextureHandle noise;

    /** Resolve outside the render pass, including on the first frame after a resource reload. */
    public static void prepareNoise() {
        noise = Minecraft.getInstance().getTextureManager().getTexture(NOISE);
    }

    public static boolean coverageNoiseReady() {
        if (noise == null) return false;
        var view = noise.textureView();
        return view != null && !view.isClosed() && view.texture() != null && !view.texture().isClosed()
                && view.getWidth(0) == 256 && view.getHeight(0) == 256;
    }

    public static void bindNoise(RenderPass pass) {
        pass.setUniform("Sampler0", noise.textureView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
    }

    static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("realistic_worldgen", path);
    }

    /** One face = one instance (step rate 1, like vanilla's CHUNK_DATA_INSTANCED), 8 bytes: see rwg_cloud_mesh.vsh. */
    public static final VertexFormat CLOUD_FACE = VertexFormat.builder(1).addAttribute("Face", GpuFormat.RG32_UINT).build();
    public static final int FACE_BYTES = PackedFace.BYTES;

    public static final BindGroupLayout CLOUD_FRAME = BindGroupLayout.builder()
            .withUniform(CloudFrameUniform.BLOCK, UniformType.UNIFORM_BUFFER).build();
    public static final BindGroupLayout CLOUD_MARCH = BindGroupLayout.builder()
            .withUniform("CloudMarch", UniformType.UNIFORM_BUFFER)
            .withUniform(CloudMarchFieldUniform.BLOCK, UniformType.UNIFORM_BUFFER)
            .withUniform("CloudLayerMap", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("CloudRecords", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("CloudBubbles", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("CloudStorms", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("CloudNoise", UniformType.COMBINED_IMAGE_SAMPLER).build();
    public static final BindGroupLayout CLOUD_COMPOSITE = BindGroupLayout.builder()
            .withUniform("CloudMarch", UniformType.UNIFORM_BUFFER)
            .withUniform("CloudColorSampler", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("CloudHitSampler", UniformType.COMBINED_IMAGE_SAMPLER).build();

    /** std140 of {@code CloudMarch}: mat4 InvViewProj, then CameraPos, FieldOrigin, DriftAndTier (vec4 each). */
    public static final int MARCH_UBO_SIZE = new Std140SizeCalculator().putMat4f().putVec4().putVec4().putVec4().get();
    /** Keep the probe and live march on the same std140 layout. */
    public static final int MARCH_FIELD_UBO_SIZE = CloudMarchFieldUniform.SIZE;

    private static final RenderPipeline.Snippet MESH = RenderPipeline.builder()
            .withBindGroupLayout(BindGroupLayouts.GLOBALS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.FOG)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withBindGroupLayout(CLOUD_FRAME)
            .withVertexShader(id("core/rwg_cloud_mesh"))
            .withFragmentShader(id("core/rwg_cloud_mesh"))
            .withVertexBinding(0, CLOUD_FACE)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .buildSnippet();

    /**
     * Styles A and B, opaque body: depth write, back-face cull, no blend, one RGBA8 target (the main target). Only draws
     * lying wholly inside 0.75 of their edge end use it (CloudDistanceFade.reachesBand false), so every pixel has opacity 1.
     */
    public static final RenderPipeline MESH_OPAQUE = RenderPipeline.builder(MESH)
            .withShaderDefine("RWG_MOTTLE")
            .withLocation(id("pipeline/cloud_mesh_opaque"))
            .withShaderDefine("RWG_OPAQUE")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .withCull(true)
            .build();

    /**
     * Styles A and B, body whose box reaches the far-edge band (CLOUD-EDGE-FADE.md): the MESH snippet without
     * {@code RWG_OPAQUE}, so the fragment stage writes the edge opacity; blended like vanilla's clouds and, like them,
     * depth-written and drawn nearest first, so each pixel keeps the nearest cloud face.
     */
    public static final RenderPipeline MESH_EDGE = RenderPipeline.builder(MESH)
            .withShaderDefine("RWG_MOTTLE")
            .withLocation(id("pipeline/cloud_mesh_edge"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .withCull(true)
            .build();

    // Matched live growth only. Each half of the atlas has independent depth
    // and keeps the nearest straight RGBA sample including physical opacity.
    public static final RenderPipeline GROWTH_CAPTURE = RenderPipeline.builder(MESH)
            .withLocation(id("pipeline/cloud_growth_capture"))
            .withShaderDefine("RWG_MOTTLE").withShaderDefine("RWG_CAPTURE")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .withCull(true).build();

    public static final RenderPipeline GROWTH_BLEND = RenderPipeline.builder()
            .withLocation(id("pipeline/cloud_growth_blend"))
            .withVertexShader(id("core/rwg_cloud_growth")).withFragmentShader(id("core/rwg_cloud_growth"))
            .withCull(false)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayout.builder()
                    .withUniform("GrowthColour", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("GrowthDepth", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            .withDepthStencilState(DepthStencilState.DEFAULT).build();

    // Compiled only on demand, outside the main pass and away from a background march compile.
    public static final RenderPipeline COVERAGE_CAPTURE = RenderPipeline.builder(MESH)
            .withLocation(id("pipeline/cloud_coverage_capture"))
            .withShaderDefine("RWG_MOTTLE").withShaderDefine("RWG_CAPTURE").withShaderDefine("RWG_COVERAGE")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .withCull(true).build();

    // Fully solid faces retain alpha 1. Residual faces, including those in
    // the interior group, need straight alpha before the final resolve.
    public static final RenderPipeline COVERAGE_MESH = RenderPipeline.builder(MESH)
            .withShaderDefine("RWG_MOTTLE").withShaderDefine("RWG_CONDITIONAL")
            .withBindGroupLayout(BindGroupLayout.builder()
                    .withUniform("CloudFront", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withLocation(id("pipeline/cloud_conditional"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .withCull(true).build();

    public static final RenderPipeline COVERAGE_BLEND = RenderPipeline.builder()
            .withLocation(id("pipeline/cloud_coverage_blend"))
            .withVertexShader(id("core/rwg_cloud_growth")).withFragmentShader(id("core/rwg_cloud_coverage"))
            .withCull(false)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayout.builder()
                    .withUniform("GrowthColour", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("GrowthDepth", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            .withDepthStencilState(DepthStencilState.DEFAULT).build();

    /** Rims blend far to near. Only the dedicated cloud target needs their depth. Vanilla's OIT
     * blit reads it even on pixels outside a solid body, where it would otherwise be clear depth. */
    public static final RenderPipeline MESH_RIM = rimPipeline("pipeline/cloud_mesh_rim", false);
    public static final RenderPipeline MESH_RIM_LAYER = rimPipeline("pipeline/cloud_mesh_rim_layer", true);

    private static RenderPipeline rimPipeline(String location, boolean writeDepth) {
        return RenderPipeline.builder(MESH)
                .withLocation(id(location))
                .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, writeDepth))
                .withCull(true)
                .build();
    }

    public static RenderPipeline rim() {
        return Minecraft.getInstance().gameRenderer.useImprovedTransparency() ? MESH_RIM_LAYER : MESH_RIM;
    }

    // The pass layout used when precompiling must match the two offscreen attachments.
    public static final RenderPassLayout MARCH_LAYOUT =
            RenderPassLayout.simple("rwg cloud march", GpuFormat.RGBA16_FLOAT, GpuFormat.R32_FLOAT);

    /** Style C march: full-screen triangle into two offscreen targets, no depth attachment. */
    public static final RenderPipeline MARCH = march("pipeline/cloud_march").build();
    /** The same shader in the reference's own mode, for {@link CloudProbe}. */
    public static final RenderPipeline MARCH_REFERENCE =
            march("pipeline/cloud_march_reference").withShaderDefine("RWG_REFERENCE_MARCH").build();

    private static RenderPipeline.Builder march(String location) {
        return RenderPipeline.builder()
                .withLocation(id(location))
                .withVertexShader("core/screentriangle")
                .withFragmentShader(id("core/rwg_cloud_march"))
                .withBindGroupLayout(CLOUD_FRAME)
                .withBindGroupLayout(CLOUD_MARCH)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withColorTargetState(0, ColorTargetState.DEFAULT)
                .withColorTargetState(1, ColorTargetState.DEFAULT);
    }

    /** Style C composite in vanilla's cloud slot: premultiplied blend, depth test and gl_FragDepth write. */
    public static final RenderPipeline COMPOSITE = RenderPipeline.builder()
            .withLocation(id("pipeline/cloud_composite"))
            .withVertexShader("core/screentriangle")
            .withFragmentShader(id("core/rwg_cloud_composite"))
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(CLOUD_FRAME)
            .withBindGroupLayout(CLOUD_COMPOSITE)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true))
            .build();

    /** The probe's seven pipelines, by name, in a fixed order. */
    public static Map<String, RenderPipeline> all() {
        Map<String, RenderPipeline> all = new LinkedHashMap<>();
        all.put("MESH_OPAQUE", MESH_OPAQUE);
        all.put("MESH_EDGE", MESH_EDGE);
        all.put("MESH_RIM", MESH_RIM);
        all.put("MESH_RIM_LAYER", MESH_RIM_LAYER);
        all.put("MARCH", MARCH);
        all.put("MARCH_REFERENCE", MARCH_REFERENCE);
        all.put("COMPOSITE", COMPOSITE);
        return all;
    }

    /** Pipelines that failed this session. The game's cache keeps only successes, so a failed pipeline would otherwise
     *  be recompiled, blocking, on every frame that asks for it. Cleared by {@link #retryFailed()}. */
    private static final Set<RenderPipeline> FAILED = ConcurrentHashMap.newKeySet();

    // Includes the two optional programs Vanilla Evolved initializes when it first draws.
    private static final List<RenderPipeline> STANDBY = List.of(
            COMPOSITE, MESH_OPAQUE, MESH_EDGE, MESH_RIM, MESH_RIM_LAYER, GROWTH_CAPTURE, GROWTH_BLEND);
    // Include the on-demand variants in the headless shader test without warming them when disabled.
    static final List<RenderPipeline> FOREGROUND = java.util.stream.Stream.concat(STANDBY.stream(),
            java.util.stream.Stream.of(COVERAGE_CAPTURE, COVERAGE_MESH, COVERAGE_BLEND)).toList();

    // Only the first in-world request needs pacing. The title, diagnostic probe and a live
    // shader replacement keep their existing full barrier and last-good pipeline.
    private static final StandbyPreparation COLD = new StandbyPreparation();

    static final class StandbyPreparation {
        private int next;

        boolean step(Consumer<RenderPipeline> resolve) {
            if (!ready()) {
                resolve.accept(STANDBY.get(next));
                next++; // A remembered failure counts as an attempt. The usual fallback handles it.
            }
            return ready();
        }

        boolean ready() { return next == STANDBY.size(); }
        void warmed() { next = STANDBY.size(); }
        void discardPartial() { if (!ready()) next = 0; }
    }

    /** One cache lookup per prepare. Catch-up client ticks must not run several in one frame. */
    public static boolean prepareStandby() {
        return COLD.step(CloudPipelines::compiled);
    }

    public static boolean coverageFailed() {
        return FAILED.contains(COVERAGE_CAPTURE) || FAILED.contains(COVERAGE_MESH) || FAILED.contains(COVERAGE_BLEND);
    }

    // ShaderManager can replace the cache while our private march is still in the driver.
    // Borrow only live handles from the barrier. Minecraft owns and closes them. A retry can
    // also expose a missing sibling without replacing the cache.
    static final class StandbyHandles {
        private final Map<RenderPipeline, CompiledRenderPipeline> seen = new IdentityHashMap<>();

        void remember(RenderPipeline pipeline, CompiledRenderPipeline handle) { seen.put(pipeline, handle); }
        void clear() { seen.clear(); }
        boolean empty() { return seen.isEmpty(); }

        CompiledRenderPipeline live(RenderPipeline pipeline) {
            var handle = seen.get(pipeline);
            return handle == null || handle.isClosed() ? null : handle;
        }

        boolean blocked(RenderPipeline pipeline, boolean march, boolean reference, Set<RenderPipeline> failed) {
            if ((!march && !reference) || failed.contains(pipeline)) return false;
            if (pipeline == MARCH || pipeline == MARCH_REFERENCE) {
                // A second job also runs the full foreground barrier before it can start.
                if (!(pipeline == MARCH ? reference : march)) return false;
                return needsWork(failed);
            }
            return STANDBY.contains(pipeline) && live(pipeline) == null;
        }

        boolean needsWork(Set<RenderPipeline> failed) {
            for (var sibling : STANDBY) {
                if (!failed.contains(sibling) && live(sibling) == null) return true;
            }
            return false;
        }
    }

    private static final StandbyHandles BORROWED = new StandbyHandles();
    private static final Map<RenderPipeline, BackgroundPipeline> BACKGROUND = Map.of(
            MARCH, inBackground("Cloud march", MARCH),
            MARCH_REFERENCE, inBackground("Cloud reference march", MARCH_REFERENCE));

    private static BackgroundPipeline inBackground(String name, RenderPipeline pipeline) {
        return new BackgroundPipeline(name, worker -> {
            // The first Soft frame needs the composite and may immediately draw either mesh fallback.
            // A cold Vulkan compile overlapping their first synchronous cache misses crashed the NVIDIA
            // driver. Resolve those short jobs on the render thread before starting either worker.
            for (var sibling : STANDBY) BORROWED.remember(sibling, compiled(sibling));
            COLD.warmed();
            PipelineBuilder builder = RenderSystem.getPipelineBuilder();
            ShaderFiles files = ShaderFiles.read(Minecraft.getInstance().getResourceManager(), pipeline);
            try {
                return builder.compilePipeline(pipeline, MARCH_LAYOUT.subpass(0), files, worker)
                        .whenComplete((pending, error) -> files.close());
            } catch (RuntimeException e) {
                files.close();
                throw e;
            }
        });
    }

    /** One pipeline's shader files, read up front: a resource reload may close the packs while the compile runs. */
    record ShaderFiles(Map<ShaderType, String> shaders, Map<Identifier, CachedIncludeSource> includes)
            implements ShaderSource {
        static ShaderFiles read(ResourceManager resources, RenderPipeline pipeline) throws IOException {
            Map<ShaderType, String> shaders = new EnumMap<>(ShaderType.class);
            for (Map.Entry<ShaderType, Identifier> shader : pipeline.getShaders().entrySet()) {
                Identifier file = new FileToIdConverter(ShaderManager.SHADER_PATH, shader.getKey().getExtension())
                        .idToFile(shader.getValue());
                shaders.put(shader.getKey(), resources.getResourceOrThrow(file).readAllAsString());
            }
            return new ShaderFiles(shaders, ShaderManager.listAllIncludes(resources));
        }

        @Override
        public String getShader(Identifier id, ShaderType type) {
            return shaders.get(type);
        }

        @Override
        public CachedIncludeSource getInclude(Identifier id) {
            return includes.get(id);
        }

        @Override
        public void close() {
            includes.values().forEach(CachedIncludeSource::close);
        }
    }

    /**
     * The compiled pipeline, or null when it failed to compile, is still {@link #compiling}, or the pipeline cache is not
     * ready yet. Never throws: a failure here drives the style fallback, it must not crash a frame. A failure is
     * remembered, so it costs one blocking compile per session, not one per frame.
     */
    public static CompiledRenderPipeline compiled(RenderPipeline pipeline) {
        if (pipeline == null || FAILED.contains(pipeline)) {
            return null;
        }
        BackgroundPipeline background = BACKGROUND.get(pipeline);
        if (background != null) {
            return blocked(pipeline) ? null : background.get();
        }
        // Even a valid fallback handle may follow a miss in the primary cache.
        // Never query that cache for a sibling while a march is outstanding.
        if (!BORROWED.empty() && STANDBY.contains(pipeline) && working()) return BORROWED.live(pipeline);
        CompiledRenderPipeline compiled;
        try {
            compiled = RenderSystem.getCompiledPipelineNullable(pipeline, RenderPassLayouts.COLOR_DEPTH.subpass(0));
        } catch (RuntimeException e) {
            compiled = null;
        }
        if (compiled == null) {
            FAILED.add(pipeline);
        }
        return compiled;
    }

    private static boolean blocked(RenderPipeline pipeline) {
        return !BORROWED.empty() && BORROWED.blocked(pipeline,
                BACKGROUND.get(MARCH).compiling(), BACKGROUND.get(MARCH_REFERENCE).compiling(), FAILED);
    }

    private static boolean working() {
        return BACKGROUND.get(MARCH).compiling() || BACKGROUND.get(MARCH_REFERENCE).compiling();
    }

    /** A fallback missing its siblings is still preparing. */
    public static boolean standbyBlocked() {
        return !BORROWED.empty() && working() && BORROWED.needsWork(FAILED);
    }

    /** A null from {@link #compiled} is temporary. Ask again next frame without holding a shader failure. */
    public static boolean compiling(RenderPipeline pipeline) {
        if (pipeline == null) return false;
        BackgroundPipeline background = BACKGROUND.get(pipeline);
        return (background != null && background.compiling()) || blocked(pipeline);
    }

    /** Finish jobs at the title screen too. Prewarm after the game's shader cache has been installed. */
    public static void poll(boolean marchWanted) {
        if (!marchWanted && BORROWED.empty()) return;
        BACKGROUND.values().forEach(BackgroundPipeline::poll);
        if (!BORROWED.empty() && !working()) BORROWED.clear();
        if (marchWanted && (COLD.ready() || Minecraft.getInstance().level == null)) compiled(MARCH);
    }

    /** Forgets remembered failures, so the next request compiles again (a style retry). */
    public static void retryFailed() {
        COLD.discardPartial();
        FAILED.clear();
        BACKGROUND.values().forEach(BackgroundPipeline::retry);
    }

    /**
     * Forget failures on resource reload. The game's pipeline cache may still be changing here.
     * A later tick or render picks up the new files. The probe stays lazy.
     */
    public static void reloaded() {
        COLD.discardPartial();
        FAILED.clear();
        BACKGROUND.values().forEach(BackgroundPipeline::reload);
    }

    /** Game exit, before the graphics device goes: waits for a running compile and frees the marches. */
    public static void stop() {
        BACKGROUND.values().forEach(BackgroundPipeline::stop);
        BORROWED.clear();
        noise = null;
    }

    /**
     * Compiles every pipeline (a blocking compile on first use, 50 to 200 ms in all, so never mid-game) and starts the
     * marches in the background. Returns which are ready, by name, in {@link #all()} order.
     */
    public static Map<String, Boolean> precompile() {
        Map<String, Boolean> status = new LinkedHashMap<>();
        for (Map.Entry<String, RenderPipeline> e : all().entrySet()) {
            status.put(e.getKey(), compiled(e.getValue()) != null);
        }
        return status;
    }
}
