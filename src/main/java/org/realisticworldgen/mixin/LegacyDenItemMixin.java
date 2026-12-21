package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.serialization.Codec;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import org.realisticworldgen.fabric.LegacyDenBedding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Item.class)
abstract class LegacyDenItemMixin {
    // Recover the saved ID before vanilla validates the stack, including items nested inside containers.
    @ModifyExpressionValue(method = "<clinit>", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/DefaultedRegistry;holderByNameCodec()Lcom/mojang/serialization/Codec;"))
    private static Codec<Holder<Item>> worldgen$legacyDenItem(Codec<Holder<Item>> codec) {
        return LegacyDenBedding.reading(codec, BuiltInRegistries.ITEM);
    }
}
