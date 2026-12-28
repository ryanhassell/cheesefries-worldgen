package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SurfTransparencyTests {
    @Test void forcedSolidMaterialNeverEntersAnOitStage() {
        RenderType type = RenderTypes.bannerPattern(SurfRenderer.FOAM);
        assertTrue(type.forceSolidModelPhase());
        check(type, true, true);
    }

    @Test void windAndMirrorStayTranslucentWithImprovedTransparency() {
        for (var type : List.of(SalarMirror.type(), SurfRenderer.sheet(SurfRenderer.FOAM))) {
            assertFalse(type.forceSolidModelPhase());
            check(type, true, false);
        }
        for (var stage : net.minecraft.client.renderer.oit.OitStage.values()) {
            for (var pipeline : List.of(SurfRenderer.sheetPipeline(stage), StormFunnelRenderer.hazePipeline(stage))) {
                assertTrue(pipeline.getShaderDefines().flags().contains("OIT_" + stage.name()));
                assertFalse(pipeline.getDepthStencilState().writeDepth());
                assertEquals(stage == net.minecraft.client.renderer.oit.OitStage.TRANSMITTANCE ? 2 : 1,
                        pipeline.getColorTargetStates().size());
            }
        }
    }

    @Test void ordinaryTransparencyKeepsTheAfterWaterOrder() {
        check(SalarMirror.type(), false, false);
    }

    @Test void anOitCapableMaterialKeepsItsTranslucentPass() {
        RenderType type = RenderTypes.entityTranslucent(SurfRenderer.FOAM);
        assertFalse(type.forceSolidModelPhase());
        check(type, true, false);
    }

    private static void check(RenderType type, boolean oit, boolean solid) {
        var storage = new SubmitNodeStorage();
        storage.setUseImprovedTransparency(oit);
        SurfRenderer.overWater(storage, new PoseStack(), type, (pose, vertices) -> {});
        var order = storage.order(0);
        assertEquals(oit, order.afterTerrain == order.oitTranslucent);
        assertEquals(solid, order.afterTerrain.isEmpty());
        assertEquals(!solid, order.solid.isEmpty());
        var queued = new ArrayList<RenderType>();
        (solid ? order.solid : order.afterTerrain).sortInto((node, first) ->
                queued.add(((CustomFeatureRenderer.Submit) node).renderType()));
        assertEquals(List.of(type), queued);
    }
}
