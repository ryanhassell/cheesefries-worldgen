package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.serialization.Codec;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.realisticworldgen.fabric.LegacyDenBedding;
import org.realisticworldgen.fabric.LegacyFrostPalette;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PalettedContainerFactory.class)
abstract class LegacyFrostPaletteMixin {
    @ModifyExpressionValue(method = "create(Lnet/minecraft/core/Registry;)Lnet/minecraft/world/level/chunk/PalettedContainerFactory;",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/block/state/BlockState;CODEC:Lcom/mojang/serialization/Codec;"),
            require = 1, allow = 1)
    private static Codec<BlockState> worldgen$legacyFrost(Codec<BlockState> codec) {
        return LegacyDenBedding.reading(LegacyFrostPalette.reading(codec), BuiltInRegistries.BLOCK);
    }
}
