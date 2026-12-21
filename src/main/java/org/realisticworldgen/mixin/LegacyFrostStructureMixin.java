package org.realisticworldgen.mixin;

import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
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
}
