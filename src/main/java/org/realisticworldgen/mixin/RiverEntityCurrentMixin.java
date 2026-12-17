package org.realisticworldgen.mixin;

import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.level.material.Fluid;
import org.realisticworldgen.fabric.RiverEntityCurrent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces vanilla's fixed, normalized WATER push only while an entity occupies authored river source water. */
@Mixin(EntityFluidInteraction.class)
public abstract class RiverEntityCurrentMixin {
    @Inject(method="applyCurrentTo(Lnet/minecraft/tags/TagKey;Lnet/minecraft/world/entity/Entity;D)V",
            at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$calibratedRiverCurrent(TagKey<Fluid> fluid,Entity entity,double strength,
                                                           CallbackInfo callback) {
        if(fluid.equals(net.minecraft.tags.FluidTags.WATER)&&RiverEntityCurrent.apply(entity))callback.cancel();
    }
}
