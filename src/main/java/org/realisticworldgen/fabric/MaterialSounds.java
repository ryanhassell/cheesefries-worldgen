package org.realisticworldgen.fabric;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.sounds.BlockSoundSet;

/** Resolve material sounds from the current level. Packs may omit a set or any of its individual events. */
public final class MaterialSounds {
    private MaterialSounds() {}

    public static BlockSoundSet get(LevelReader level, ResourceKey<BlockSoundSet> key) {
        return level.registryAccess().lookupOrThrow(Registries.BLOCK_SOUND_SET)
                .getOptional(key).orElse(BlockSoundSet.EMPTY);
    }
}
