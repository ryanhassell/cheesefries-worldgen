package org.realisticworldgen.mixin;

import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.IcebergFeature;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Vanilla's iceberg stands its waterline on {@code ChunkGenerator.getSeaLevel()}, which vanilla means as the first
 *  layer of AIR over its sea: a vanilla sea at level 63 is water to Y62. A planet's sea is water to its sea level
 *  itself (PlanetChunkGenerator's surface fill), one block higher, so a berg stood one block low: its "above water" part
 *  began inside the sea's top layer, and where it smoothed or cut that part back to air it left holes of air in the
 *  top layer of the sea -- 34 faces of water standing against air round MEDIUM's first frozen sea at seed 847 and 72 in
 *  the nine chunks round it, water the game runs the moment anything beside it updates. The berg is stood on the
 *  planet's real waterline instead, and the same squares hold none. */
@Mixin(IcebergFeature.class)
public abstract class PlanetIcebergMixin {
    @Redirect(method="place",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/chunk/ChunkGenerator;getSeaLevel()I"))
    private int realisticWorldgen$waterline(ChunkGenerator generator) {
        return generator instanceof PlanetChunkGenerator planet?planet.icebergWaterline():generator.getSeaLevel();
    }
}
