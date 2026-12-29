package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.ValueInput;
import org.realisticworldgen.fabric.TrimBonuses;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class RubyTrimLoadMixin {
    @Unique private boolean realisticWorldgen$checkedFirstEquipment;

    // Vanilla compares with empty slots on the first tick. Removing all armour after
    // login or respawn but before that comparison produces no equipment event.
    @Inject(method = "doTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;tick()V",
            shift = At.Shift.AFTER), require = 1, allow = 1)
    private void realisticWorldgen$checkFirstEquipment(CallbackInfo ci) {
        if (realisticWorldgen$checkedFirstEquipment) return;
        realisticWorldgen$checkedFirstEquipment = true;
        var player = (ServerPlayer)(Object)this;
        TrimBonuses.refresh(player, player.getHealth());
    }

    // The transient trim capacity was absent when LivingEntity first clamped saved health.
    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"), require = 1, allow = 1)
    private void realisticWorldgen$restoreRubyCapacity(ValueInput input, CallbackInfo ci) {
        var player = (ServerPlayer)(Object)this;
        TrimBonuses.refresh(player, input.getFloatOr("Health", player.getHealth()));
    }
}
