package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** Shared translucent submission for effects drawn after water, including dust and storm clouds. */
public final class SurfRenderer {
    private SurfRenderer() {}
    public static final Identifier FOAM=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/environment/surf_foam.png");

    // Banner lighting, culling and alpha with the vanilla entity shader's OIT stages enabled.
    // In particular, do not introduce a texture alpha cutout or an overlay sampler on thin wisps.
    private static final EntityRenderPipelineVariant BANNER = EntityRenderPipelineVariant.BANNER_PATTERN;
    private static final EntityRenderPipelineVariant SHEET = new EntityRenderPipelineVariant(
            "rwg_sheet", BANNER.nonOitColorTargetState(), BANNER.nonOitDepthStencilState(), BANNER.lighting(),
            true, BANNER.hasOverlay(), BANNER.hasAlphaCutout(), BANNER.hasBackFaceCulling(), BANNER.hasGlint(),
            BANNER.isEmissive(), BANNER.applyTextureMatrix(), BANNER.dissolve(), BANNER.additive());

    static RenderPipeline sheetPipeline(OitStage stage) {
        return RenderPipelines.entity(new RenderPipelines.EntityParameters(stage == null ? BANNER : SHEET, stage));
    }

    static RenderType sheet(Identifier texture) {
        return RenderType.create("rwg_sheet", RenderSetup.builder(SurfRenderer::sheetPipeline)
                .withTexture("Sampler0", texture).useLightmap().sortOnUpload().createRenderSetup());
    }

    /** Classic draws after water. Improved Transparency composites the sheets together
     *  with water, keeping only depth-writing cutouts in the solid phase. */
    public static void overWater(SubmitNodeCollector out,PoseStack pose,RenderType type,SubmitNodeCollector.CustomGeometryRenderer draw) {
        if(out instanceof SubmitNodeStorage storage) {
            var order = storage.order(0);
            var phase = order.afterTerrain == order.oitTranslucent && type.forceSolidModelPhase()
                    ? order.solid : order.afterTerrain;
            phase.submit(new CustomFeatureRenderer.Submit(pose.last().copy(),type,draw));
        } else out.submitCustomGeometry(pose,type,draw);
    }

}
