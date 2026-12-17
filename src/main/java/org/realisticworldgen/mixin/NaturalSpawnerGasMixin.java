package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.VolcanicGasMobs;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** VOLCANOES-V2 2.16 (VO-7): nothing spawns naturally into the volcanic gas (c >= .05 at the spawn position, at its feet or
 *  its head). Hooks the one check every natural spawn passes, before the mob is even built. Spawns made another way (a
 *  spawn egg, a command, chunk generation) are left alone, and choke like anything else. */
@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerGasMixin {
    @Inject(method="isValidSpawnPostitionForType",at=@At("HEAD"),cancellable=true)
    private static void realisticWorldgen$noSpawnInGas(ServerLevel level,MobCategory category,StructureManager structures,
                                                       ChunkGenerator generator,MobSpawnSettings.SpawnerData data,
                                                       BlockPos.MutableBlockPos pos,double distanceSq,CallbackInfoReturnable<Boolean> cir) {
        if(!(generator instanceof PlanetChunkGenerator planet)) return;
        if(VolcanicGasMobs.refusesSpawn(level,planet.model().volcanicGas(),pos)) cir.setReturnValue(false);
    }
}
