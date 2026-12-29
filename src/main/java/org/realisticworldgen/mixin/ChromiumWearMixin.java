package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.TrimBonuses;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(LivingEntity.class)
public abstract class ChromiumWearMixin {
    // Only the wear charge, after vanilla's damage checks and before Unbreaking.
    @ModifyArg(method = "doHurtEquipment", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;hurtAndBreak(ILnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;)V"),
            index = 0, require = 1, allow = 1)
    private int realisticWorldgen$chromium(int wear, LivingEntity wearer, EquipmentSlot slot) {
        if (!(wearer instanceof ServerPlayer player) || player.hasInfiniteMaterials()) return wear;
        return TrimBonuses.chromiumWear(wear, slot, player::getItemBySlot, player.getRandom()::nextInt);
    }
}
