package org.realisticworldgen.mixin;

import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.LeadSinker;
import org.realisticworldgen.fabric.LeadSinkerTargets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** NO-12b. ONE head injection on {@code FishingHook.retrieve(ItemStack)}: when the line is reeled in with a fish on it
 *  ({@code nibble > 0}, vanilla's own test for a catch) it tells {@link LeadSinker#caught}, which uses the player's lead nugget
 *  up one time in ten. It reads and cancels nothing. The bites coming sooner is not here: that is {@link FishingBaitMixin}'s
 *  accessors, ticked from {@link LeadSinker#tick}. */
@Mixin(FishingHook.class)
public abstract class LeadSinkerMixin {
    @Shadow private int nibble;

    @Inject(method=LeadSinkerTargets.RETRIEVE,at=@At("HEAD"))
    private void realisticWorldgen$sinkerCatch(ItemStack rod,CallbackInfoReturnable<Integer> cir) {
        if(nibble>0) LeadSinker.caught((FishingHook)(Object)this);
    }
}
