package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.fabric.FieldTransfers;
import org.realisticworldgen.fabric.KilnMenu;
import org.realisticworldgen.fabric.ProspectorMenu;
import org.realisticworldgen.fabric.WoodcutterMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ProspectorDisconnectMixin {
    // The Woodcutter returns unused logs and discards the unclaimed preview.
    // The Kiln returns the cursor only. Its three slots stay in the block entity.
    @Unique
    private static boolean realisticWorldgen$hasWorkshopMenu(ServerPlayer player) {
        var menu = player.containerMenu;
        return menu instanceof ProspectorMenu || menu instanceof WoodcutterMenu || menu instanceof KilnMenu
                || FieldTransfers.active(menu);
    }

    // After disconnect() vanilla saves the inventory first, then drops open tray items on removal.
    @Inject(method = "disconnect", at = @At("HEAD"))
    private void realisticWorldgen$closeSurvey(CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (realisticWorldgen$hasWorkshopMenu(player) && player.isAlive() && !player.hasDisconnected()) {
            player.doCloseContainer();
        }
    }

    // The next invalid-menu tick could otherwise put the cursor and any inputs
    // back into the old inventory after death drops, too late for a normal respawn.
    @Inject(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;dropAllDeathLoot(Lnet/minecraft/server/level/ServerLevel;"
                    + "Lnet/minecraft/world/damagesource/DamageSource;)V"), require = 1, allow = 1)
    private void realisticWorldgen$closeSurveyBeforeDeathLoot(CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (realisticWorldgen$hasWorkshopMenu(player)) FieldTransfers.closeBeforeLoot(player);
    }
}
