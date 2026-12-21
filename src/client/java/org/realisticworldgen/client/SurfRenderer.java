package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** Shared translucent submission for effects drawn after water, including dust and storm clouds. */
public final class SurfRenderer {
    private SurfRenderer() {}
    public static final Identifier FOAM=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/environment/surf_foam.png");

    /** Hands a sheet of custom geometry to the phase drawn AFTER the translucent terrain, so it lies over vanilla's
     *  water rather than under it. Falls back to the ordinary call if the collector is not the level's own storage. */
    public static void overWater(SubmitNodeCollector out,PoseStack pose,RenderType type,SubmitNodeCollector.CustomGeometryRenderer draw) {
        if(out instanceof SubmitNodeStorage storage)
            storage.order(0).afterTerrain.submit(new CustomFeatureRenderer.Submit(pose.last().copy(),type,draw));
        else out.submitCustomGeometry(pose,type,draw);
    }

}
