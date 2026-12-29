package org.realisticworldgen.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import org.realisticworldgen.fabric.PlatinumPlating;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class PlatinumLavaMixin {
    // LavaFluid schedules both ignition and damage. Resist neither on a wearer or any other entity.
    @Inject(method = {"lavaIgnite()V", "lavaHurt()V"}, at = @At("HEAD"), cancellable = true, require = 2, allow = 2)
    private void realisticWorldgen$protectDrop(CallbackInfo ci) {
        if ((Object)this instanceof ItemEntity drop && PlatinumPlating.plated(drop.getItem())) ci.cancel();
    }
}
