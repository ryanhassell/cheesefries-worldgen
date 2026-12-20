package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.fabric.RiverEntityCurrent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Replace only the water impulse. The 26.4.1 loop also sums currents from other fluids in the same tick. */
@Mixin(EntityFluidInteraction.class)
public abstract class RiverEntityCurrentMixin {
    @WrapOperation(method="applyCurrentsTo(Lnet/minecraft/world/entity/Entity;)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/world/level/material/Fluid;getFlowScale(Lnet/minecraft/world/level/Level;)D"))
    private double realisticWorldgen$calibratedRiverCurrent(Fluid fluid,Level level,Operation<Double> original,Entity entity) {
        if(fluid==Fluids.WATER&&RiverEntityCurrent.apply(entity))return 0.0;
        return original.call(fluid,level);
    }
}
