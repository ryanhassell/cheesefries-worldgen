package org.realisticworldgen.mixin;

import net.minecraft.client.Minecraft;
import org.realisticworldgen.client.MountedView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MountedUseMixin {
    // Vanilla retries use every four ticks. Keep the original press until release.
    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void keepLooking(CallbackInfo ci) {
        if (MountedView.captured()) ci.cancel();
    }
}
