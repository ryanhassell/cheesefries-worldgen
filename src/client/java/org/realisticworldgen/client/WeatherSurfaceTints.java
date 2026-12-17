package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.minecraft.client.color.block.BlockTintSources;
import org.realisticworldgen.fabric.WorldgenContent;

import java.util.List;

/** Independent biome colors for rainwater and the vegetation retained beneath weather cover. */
public final class WeatherSurfaceTints {
    private WeatherSurfaceTints() {}

    public static void register() {
        BlockColorRegistry.register(List.of(BlockTintSources.water()),WorldgenContent.RAIN_PUDDLE);
        BlockColorRegistry.register(List.of(BlockTintSources.doubleTallGrass()),WorldgenContent.SNOWLOGGED_VEGETATION);
        BlockColorRegistry.register(List.of(BlockTintSources.doubleTallGrass(),BlockTintSources.water()),
                WorldgenContent.PUDDLELOGGED_VEGETATION);
    }
}
