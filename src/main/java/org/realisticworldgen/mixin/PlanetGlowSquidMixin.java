package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.squid.GlowSquid;
import net.minecraft.world.level.ServerLevelAccessor;
import org.realisticworldgen.fabric.SubterraneanRiver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** R201. Vanilla's glow squid rule demands 33 blocks under sea level; a cave river is always above it. Only ever
 *  widens a refusal, and only inside the Subterranean River biome: see {@link SubterraneanRiver#admitsGlowSquid}. */
@Mixin(GlowSquid.class)
public abstract class PlanetGlowSquidMixin {
    @Inject(method="checkGlowSquidSpawnRules",at=@At("RETURN"),cancellable=true)
    private static void realisticWorldgen$caveRiver(EntityType<? extends LivingEntity> type,ServerLevelAccessor level,EntitySpawnReason reason,
                                                   BlockPos pos,RandomSource random,CallbackInfoReturnable<Boolean> result) {
        if(!result.getReturnValueZ()&&SubterraneanRiver.admitsGlowSquid(level,pos)) result.setReturnValue(true);
    }
}
