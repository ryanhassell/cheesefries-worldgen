package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.fabric.ProspectorMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ProspectorDisconnectMixin {
    // Checkout can finish before the player takes the paid chart. After disconnect()
    // vanilla saves the inventory first, then drops all open tray items on removal.
    @Inject(method = "disconnect", at = @At("HEAD"))
    private void realisticWorldgen$closeSurvey(CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (player.containerMenu instanceof ProspectorMenu && player.isAlive() && !player.hasDisconnected()) {
            player.doCloseContainer();
        }
    }
}
