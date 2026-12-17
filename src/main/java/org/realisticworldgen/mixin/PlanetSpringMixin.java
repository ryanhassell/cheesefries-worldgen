package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.SpringFeature;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla has no public per-spring placement callback. Surface water belongs to the drainage graph.
 *  26.3 (R267): a feature is its own configuration, so the spring's fluid is read off the feature itself. */
@Mixin(SpringFeature.class)
public abstract class PlanetSpringMixin {
    @Inject(method="place",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$connectedSpring(WorldGenLevel level,ChunkGenerator chunkGenerator,RandomSource random,BlockPos origin,
                                                   CallbackInfoReturnable<Boolean> result) {
        if(!(chunkGenerator instanceof PlanetChunkGenerator generator)
                ||!((SpringFeature)(Object)this).state().is(net.minecraft.tags.FluidTags.WATER)) return;
        if(!generator.model().acceptsWaterSpring(origin.getX(),origin.getY(),origin.getZ())) result.setReturnValue(false);
    }
}
