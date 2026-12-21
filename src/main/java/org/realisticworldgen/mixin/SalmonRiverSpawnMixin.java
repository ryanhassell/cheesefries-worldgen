package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.fish.WaterAnimal;
import net.minecraft.world.level.LevelAccessor;
import org.realisticworldgen.fabric.SalmonRun;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** NaturalSpawner still chooses the biome entry, group, timing and cap. Its surface-water
 *  predicate uses ocean sea level even on a high river. Only recover that missed habitat. */
@Mixin(WaterAnimal.class)
public abstract class SalmonRiverSpawnMixin {
    @Inject(method="checkSurfaceWaterAnimalSpawnRules",at=@At("RETURN"),cancellable=true)
    private static void realisticWorldgen$riverSalmon(EntityType<? extends WaterAnimal> type,LevelAccessor level,
            EntitySpawnReason reason,BlockPos pos,RandomSource random,CallbackInfoReturnable<Boolean> result) {
        if(type==EntityTypes.SALMON&&reason==EntitySpawnReason.NATURAL&&!result.getReturnValueZ()
                &&SalmonRun.highRiver(level,pos)) result.setReturnValue(true);
    }
}
