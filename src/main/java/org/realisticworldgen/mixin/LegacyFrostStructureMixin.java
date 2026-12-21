package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.realisticworldgen.fabric.CaddisBlock;
import org.realisticworldgen.fabric.LegacyDenBedding;
import org.realisticworldgen.fabric.LegacyFrostPalette;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(StructureTemplate.class)
abstract class LegacyFrostStructureMixin {
    // Templates use NbtUtils directly, bypassing the chunk palette codec.
    @ModifyArg(method = "loadPalette", index = 1, require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/NbtUtils;readBlockState(Lnet/minecraft/core/HolderGetter;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private CompoundTag worldgen$legacyFrostEntry(HolderGetter<Block> lookup, CompoundTag entry) {
        return LegacyDenBedding.structureEntry(lookup, LegacyFrostPalette.structureEntry(lookup, entry));
    }

    // A paste into an already loaded chunk bypasses the load cleanup. Convert only
    // the chosen state, after processors, so alternative palettes stay independent.
    @ModifyExpressionValue(method = "placeInWorld", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;rotate(Lnet/minecraft/world/level/block/Rotation;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState worldgen$uncoverCases(BlockState state, @Local @Nullable FluidState destination) {
        return state.getBlock() instanceof CaddisBlock ? CaddisBlock.templateState(state, destination) : state;
    }
}
