package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderingRegistry;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.fabric.MercuryContent;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** Opaque silver atlas materials for native still and flowing mercury geometry. */
public final class MercuryFluidRender {
    public static final int TINT = 0xffffffff;
    public static final Identifier STILL=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"block/mercury_still");
    public static final Identifier FLOW=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"block/mercury_flow");

    private MercuryFluidRender() {}

    public static void register() {
        var model=new FluidModel.Unbaked(new Material(STILL),new Material(FLOW),new Material(STILL),
                BlockTintSources.constant(TINT));
        FluidRenderingRegistry.register(MercuryContent.MERCURY,MercuryContent.FLOWING_MERCURY,model);
        FluidRenderingRegistry.setBlockTransparency(MercuryContent.MERCURY_BLOCK,false);
    }
}
