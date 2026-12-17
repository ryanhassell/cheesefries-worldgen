package org.realisticworldgen.client;

import net.minecraft.client.renderer.entity.ArrowRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.ArrowRenderState;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.SilverContent;

/** NO-11. Vanilla's arrow renderer and model, with the silver arrow's own 32 x 32 texture (NO-11b: hand-typed on vanilla's layout, see
 *  art/_tools/ores/typed/silver_arrow_entity.txt). */
public final class SilverArrowRenderer extends ArrowRenderer<SilverContent.SilverArrow,ArrowRenderState> {
    public static final Identifier TEXTURE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/entity/projectiles/silver_arrow.png");
    public SilverArrowRenderer(EntityRendererProvider.Context context) {super(context);}
    @Override protected Identifier getTextureLocation(ArrowRenderState state) {return TEXTURE;}
    @Override public ArrowRenderState createRenderState() {return new ArrowRenderState();}
}
