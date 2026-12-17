package org.realisticworldgen.mixin;

import net.minecraft.client.renderer.CloudRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** R368. The cloud cells the game is actually drawing, read rather than guessed.
 *
 *  A break in the cloud that light comes down through, and ice cloud a halo stands in, are both things a player can see
 *  in the sky -- so they must be the clouds that are THERE, cell for cell, and not a second weather invented beside
 *  them. The renderer loads its cloud texture once, resource packs and all, into a grid of cells it keeps privately; this
 *  hands that grid to {@link org.realisticworldgen.client.CloudCells} and changes nothing about how any of it is drawn. */
@Mixin(CloudRenderer.class)
public interface CloudTextureAccessor {
    @Accessor("texture")
    CloudRenderer.TextureData realistic_worldgen$texture();
}
