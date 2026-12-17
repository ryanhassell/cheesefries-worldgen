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
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.client.clouds.PackedFace;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The cloud renderer's pipelines, vertex format and bind group layouts (CLOUD-RENDERER.md 2.1 to 2.4), exactly as the
 * spike compiled and checked them offline ({@code rwg-harness/spike}: every shader variant through the game's
 * {@code GlslCompiler} and SPIRV-Cross, every reflected uniform named by a layout). None is registered in
 * {@code RenderPipelines}: {@code PipelineCache.get} compiles an unknown pipeline on first use, from
 * {@code assets/realistic_worldgen/shaders/**}, so {@link #precompile} runs them once at a quiet moment and a failure
 * returns null (the fallback signal) instead of throwing.
 *
 * <p>Render thread only for {@link #compiled} and {@link #precompile}.
 */
public final class CloudPipelines {
    private CloudPipelines() {}

    private static final Identifier NOISE = id("textures/environment/cloud_noise.png");
    private static AbstractTexture noise;

    /** Resolve outside the render pass, including on the first frame after a resource reload. */
    public static void prepareNoise() {
        noise = Minecraft.getInstance().getTextureManager().getTexture(NOISE);
    }

    public static void bindNoise(RenderPass pass) {
        pass.setUniform("Sampler0", noise.getTextureView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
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
    /** std140 of {@code CloudMarchField} (CR17, CR18 Bands and Tiers): eleven vec4, see {@link CloudMarchFieldUniform}. */
    public static final int MARCH_FIELD_UBO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4()
            .putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().get();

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

    /** Style B rim shell under classic transparency: blended, depth-tested, no depth write, drawn after the bodies. */
    public static final RenderPipeline MESH_RIM = RenderPipeline.builder(MESH)
            .withLocation(id("pipeline/cloud_mesh_rim"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withCull(true)
            .build();

    /** Style B rim shell under improved transparency (wavelet OIT): the same three stages vanilla's OIT_CLOUDS uses. */
    public static final OitPipelineSet MESH_RIM_OIT = OitPipelineSet.builder("rwg_cloud_mesh_rim", RenderPipeline.builder()
                    .withVertexShader(id("core/rwg_cloud_mesh"))
                    .withFragmentShader(id("core/rwg_cloud_mesh"))
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .withVertexBinding(0, CLOUD_FACE)
                    .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                    .withBindGroupLayout(BindGroupLayouts.FOG)
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                    .withBindGroupLayout(CLOUD_FRAME))
            .withDepthBoundsModifier(depthBounds -> depthBounds.withDepthStencilState(DepthStencilState.DEFAULT))
            .build();

    /** Style C march: full-screen triangle into two offscreen targets, no depth attachment. */
    public static final RenderPipeline MARCH = RenderPipeline.builder()
            .withLocation(id("pipeline/cloud_march"))
            .withVertexShader("core/screenquad")
            .withFragmentShader(id("core/rwg_cloud_march"))
            .withBindGroupLayout(CLOUD_FRAME)
            .withBindGroupLayout(CLOUD_MARCH)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(0, new ColorTargetState(java.util.Optional.empty(), GpuFormat.RGBA16_FLOAT, ColorTargetState.WRITE_ALL))
            .withColorTargetState(1, new ColorTargetState(java.util.Optional.empty(), GpuFormat.R32_FLOAT, ColorTargetState.WRITE_ALL))
            .build();

    /** Style C composite in vanilla's cloud slot: premultiplied blend, depth test and gl_FragDepth write. */
    public static final RenderPipeline COMPOSITE = RenderPipeline.builder()
            .withLocation(id("pipeline/cloud_composite"))
            .withVertexShader("core/screenquad")
            .withFragmentShader(id("core/rwg_cloud_composite"))
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(CLOUD_FRAME)
            .withBindGroupLayout(CLOUD_COMPOSITE)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true))
            .build();

    /** The eight pipelines (the design's seven of 2.0 and MESH_EDGE), by name, in a fixed order. */
    public static Map<String, RenderPipeline> all() {
        Map<String, RenderPipeline> all = new LinkedHashMap<>();
        all.put("MESH_OPAQUE", MESH_OPAQUE);
        all.put("MESH_EDGE", MESH_EDGE);
        all.put("MESH_RIM", MESH_RIM);
        for (OitStage stage : OitStage.values()) {
            all.put("MESH_RIM_OIT." + stage, MESH_RIM_OIT.getPipeline(stage));
        }
        all.put("MARCH", MARCH);
        all.put("COMPOSITE", COMPOSITE);
        return all;
    }

    /** Pipelines that failed this session. The game's cache keeps only successes, so a failed pipeline would otherwise
     *  be recompiled, blocking, on every frame that asks for it. Cleared by {@link #retryFailed()}. */
    private static final Set<RenderPipeline> FAILED = ConcurrentHashMap.newKeySet();

    /**
     * The compiled pipeline, or null when it failed to compile (or the pipeline cache is not ready yet). Never throws:
     * a failure here drives the style fallback, it must not crash a frame. A failure is remembered, so it costs one
     * blocking compile per session, not one per frame.
     */
    public static CompiledRenderPipeline compiled(RenderPipeline pipeline) {
        if (pipeline == null || FAILED.contains(pipeline)) {
            return null;
        }
        CompiledRenderPipeline compiled;
        try {
            compiled = RenderSystem.getCompiledPipelineNullable(pipeline);
        } catch (RuntimeException e) {
            compiled = null;
        }
        if (compiled == null) {
            FAILED.add(pipeline);
        }
        return compiled;
    }

    /** Forgets remembered failures, so the next request compiles again (a style retry, a resource reload). */
    public static void retryFailed() {
        FAILED.clear();
    }

    /**
     * Compiles every pipeline now (a blocking compile on first use, 50 to 200 ms in all, so call it on world join or a
     * style change, never mid-game) and returns each one's success, by name, in {@link #all()} order.
     */
    public static Map<String, Boolean> precompile() {
        Map<String, Boolean> status = new LinkedHashMap<>();
        for (Map.Entry<String, RenderPipeline> e : all().entrySet()) {
            status.put(e.getKey(), compiled(e.getValue()) != null);
        }
        return status;
    }
}
