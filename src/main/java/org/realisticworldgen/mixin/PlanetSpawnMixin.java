package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.MiscOverworldFeatures;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import org.realisticworldgen.fabric.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla searches only a small radius around its own climate sampler; finite continents may be farther away. */
@Mixin(MinecraftServer.class)
public abstract class PlanetSpawnMixin {
    @Inject(method="setInitialSpawn",at=@At("HEAD"),cancellable=true)
    private static void realisticWorldgen$initialSpawn(ServerLevel level,ServerLevelData data,boolean bonusChest,boolean debug,
                                                       LevelLoadListener listener,CallbackInfo ci) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        listener.start(LevelLoadListener.Stage.PREPARE_GLOBAL_SPAWN,0);
        // R472: the stronghold rings first, which the spawn chunk would wait on in any case, so the loading screen's spawn
        // search is the search's own time; then the search.
        var structures=level.getChunkSource().getGeneratorState();
        structures.ensureStructuresGenerated();
        for(var set:structures.possibleStructureSets())
            if(set.value().placement() instanceof net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement rings)
                structures.getRingPositionsFor(rings);
        var progress=LoadingProgress.spawnSearch();
        // The world always opens on the spawn the game found: nothing here waits for a player. Where a player could
        // move it -- single player, a real client, not an automated fixture -- the choice is OFFERED, and the client
        // puts a real screen up once the player is standing in the world. See SpawnChoiceService for why not sooner.
        BlockPos spawn=PlanetSpawn.find(level,generator.model());
        String fixture=System.getenv("REALISTIC_WORLDGEN_FIXTURE");
        boolean offerChoice=progress!=null&&!level.getServer().isDedicatedServer()
                &&(fixture==null||fixture.equals("spawnpick"));
        if(offerChoice) {
            progress.beginSpawnChoice(PlanetSpawn.recommendations(generator.model()));
            SpawnChoiceService.offer(level,generator.model(),data,progress);
        }
        LoadingProgress.spawnFound(progress,spawn);
        data.setSpawn(LevelData.RespawnData.of(level.dimension(),spawn,0,0));
        listener.updateFocus(level.dimension(),net.minecraft.world.level.ChunkPos.containing(spawn));
        if(bonusChest) level.registryAccess().lookup(Registries.FEATURE)
                .flatMap(registry->registry.get(MiscOverworldFeatures.BONUS_CHEST))
                .ifPresent(feature->feature.value().place(level,generator,level.getRandom(),spawn));
        RealisticWorldgen.LOGGER.info("Verified dry planet spawn at {}",spawn);
        ci.cancel();
    }
}
