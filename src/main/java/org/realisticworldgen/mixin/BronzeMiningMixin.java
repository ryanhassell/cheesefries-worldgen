package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import org.realisticworldgen.fabric.BronzeMining;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

/** Use the same selected stack as vanilla on both sides. The airborne division follows this slice. */
@Mixin(Player.class)
public abstract class BronzeMiningMixin {
    @ModifyExpressionValue(method="getDestroySpeed(Lnet/minecraft/world/level/block/state/BlockState;)F",require=1,allow=1,
            slice=@Slice(from=@At(value="FIELD",target="Lnet/minecraft/world/entity/ai/attributes/Attributes;SUBMERGED_MINING_SPEED:Lnet/minecraft/core/Holder;"),
                    to=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;onGround()Z")),
            at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;getValue()D"))
    private double realisticWorldgen$bronzeUnderwater(double factor) {
        var selected=((Player)(Object)this).getInventory().getSelectedItem();
        return BronzeMining.submergedFactor(BuiltInRegistries.ITEM.getKey(selected.getItem()),factor);
    }
}
