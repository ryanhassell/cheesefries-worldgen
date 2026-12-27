package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.context.UseOnContext;
import org.realisticworldgen.fabric.FieldMinerals;
import org.realisticworldgen.fabric.SampleCatalog;
import org.realisticworldgen.fabric.SampleKnowledge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BoneMealItem.class)
abstract class ApatiteExperimentMixin {
    // Both server success branches have spent the fertilizer before their particles.
    // The hand stack can already be empty on the last application.
    @Inject(method = "useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;levelEvent(ILnet/minecraft/core/BlockPos;I)V",
                    shift = At.Shift.AFTER), require = 2, allow = 2)
    private void realisticWorldgen$fertilized(UseOnContext context, CallbackInfoReturnable<InteractionResult> result) {
        if (context.getPlayer() instanceof ServerPlayer player && (Object)this == FieldMinerals.APATITE)
            SampleKnowledge.learn(player, SampleCatalog.key(FieldMinerals.APATITE.getDefaultInstance()));
    }
}
