package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.serialization.MapCodec;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.LegacyDenBedding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemStack.class)
abstract class LegacyRiverStackMixin {
    // Wrap the common saved form, including nested stacks. Leave the network stream codecs alone.
    @ModifyExpressionValue(method = "<clinit>", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lcom/mojang/serialization/MapCodec;recursive(Ljava/lang/String;Ljava/util/function/Function;)Lcom/mojang/serialization/MapCodec;"))
    private static MapCodec<ItemStack> worldgen$legacyRiverStack(MapCodec<ItemStack> codec) {
        return LegacyDenBedding.savedStacks(codec);
    }
}
