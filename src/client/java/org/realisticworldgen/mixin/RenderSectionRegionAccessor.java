package org.realisticworldgen.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** VO-30. The level a chunk-mesh region copies from, so the lava look can read the biome of a block being meshed (the region itself
 *  answers blocks, light and tint, not biomes). Read-only; changes nothing about how a section is built. */
@Mixin(RenderSectionRegion.class)
public interface RenderSectionRegionAccessor {
    @Accessor("level")
    ClientLevel realistic_worldgen$level();
}
