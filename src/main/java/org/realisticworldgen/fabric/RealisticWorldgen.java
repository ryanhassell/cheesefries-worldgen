package org.realisticworldgen.fabric;

import java.util.function.Predicate;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.registry.FabricRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.world.level.storage.LevelResource;
import org.realisticworldgen.fabric.ageing.GarnetPolish;
import org.realisticworldgen.planet.PlanetStore;

public final class RealisticWorldgen implements ModInitializer {
    /** Persistent registry, packet, and save namespace shared by the separate Fabric mods. */
    public static final String ID = "realistic_worldgen";
    public static final Logger LOGGER = LoggerFactory.getLogger(ID);
    /** Opt-in only: production servers must not pay for per-world model diagnostics. */
    public static final boolean VERBOSE = Boolean.getBoolean(ID+".verbose");

    /** The first terrain workers all need the same station table. Start it after its landforms
     *  are ready, off the level-load thread even if warm-up already finished. The normal lazy
     *  getter remains authoritative, including for an early chunk or a failed preparation. */
    static java.util.concurrent.CompletableFuture<Void> prepareRiverTypes(
            java.util.concurrent.CompletableFuture<Void> landforms,Runnable classify) {
        return landforms.thenRunAsync(classify,java.util.concurrent.ForkJoinPool.commonPool());
    }

    /** Called once after mod registration, while aliases can still be added. */
    public static void registerLegacyAliases(FabricRegistry blocks, FabricRegistry items) {
        legacyAliasesFor(blocks, BuiltInRegistries.BLOCK::containsKey);
        legacyItemAliases(items, BuiltInRegistries.ITEM::containsKey);
    }

    static void legacyAliasesFor(FabricRegistry aliases, Predicate<Identifier> present) {
        legacyAlias(aliases, present, "blackstone_copper_ore", "minecraft:deepslate_copper_ore");
        legacyAlias(aliases, present, "icicle", "minecraft:icicle");
        // A flat vanilla plant that survives on summit rock. Keep both old palettes and stacks readable.
        legacyAlias(aliases, present, "tepui_rosette", "minecraft:moss_carpet");
        // MB-169 retired the creative fronds. Current palm crowns use the same leaf properties and support dates.
        legacyAlias(aliases, present, "date_palm_fronds", "minecraft:jungle_leaves");
    }

    static void legacyItemAliases(FabricRegistry items, Predicate<Identifier> present) {
        legacyAliasesFor(items, present);
        // Weather frost has no item. Preserve retired stacks as vanilla snow layers.
        legacyAlias(items, present, "hoar_frost", "minecraft:snow");
    }

    private static void legacyAlias(FabricRegistry aliases, Predicate<Identifier> present, String oldPath, String target) {
        var oldId = Identifier.fromNamespaceAndPath(ID, oldPath);
        var replacement = Identifier.parse(target);
        if (!present.test(oldId) && present.test(replacement)) aliases.addAlias(oldId, replacement);
    }

    @Override public void onInitialize() {
        WorldgenContent.register();
        Calamine.register();
        Workshop.register();
        OpalExperiment.registerFluorite();
        OpalExperiment.registerRuby();
        OpalExperiment.registerJade();
        // MU-1. Vanilla's stage and wax maps are opened by Fabric's mixin, so the ladders' transitions are the initializer's, never WorldgenContent's.
        org.realisticworldgen.fabric.ageing.AgeingRegistry.registerTransitions();
        // NO-19: the five-slot blast furnace menu, opened by BlastFurnaceBlockEntityMixin. Here and not in WorldgenContent.register(),
        // whose test bootstraps unfreeze only the block, item, fluid and particle registries; the menu registry stays frozen there.
        FluxBlastFurnaceMenu.register();

        LeadLinedChestMenu.register();
        // NO-16. Plain food gives less saturation: vanilla's foods through the component event, the mod's own at their
        // `.food(` sites. Table 6.1, one place for the factors.
        FoodRules.register();
        MercuryContent.register();
        CavePurposeContent.register();
        GildedContent.register();
        DiamondGravelBlock.register();
        GoldPanContent.register();
        CartographyContent.register();
        ProspectorContent.register();
        MineralDiscoveries.register();
        SampleKnowledge.register();
        TrimBonuses.register();
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            GarnetPolish.unlock(handler.player);
            Calamine.unlock(handler.player);
        });
        SeasonalCanopyAttachment.register();
        WeatherLoggedCoverAccess.register();
        WeatherSurfaceCoatingAccess.register();
        AtmosphereContent.register();
        AmberContent.register();
        // R378. The one act a client cannot read off an animal's own state -- a run salmon beating her redd, on
        // vanilla's salmon (R335) -- said by the server on the tick it happens.
        AirActs.register();
        // R266, R372. The Dappled Forest's loop, attached to vanilla's own biome: a biome modification reaches vanilla's
        // tables, so it belongs here beside the spawner lists rather than in the registration above.
        AtmosphereContent.registerBiomeVoices();
        // Fabric does not guarantee mod initialization order. Add-ons need the base registries first.
        var loader=net.fabricmc.loader.api.FabricLoader.getInstance();
        loader.invokeEntrypoints("cheesefries:after_worldgen",ModInitializer.class,ModInitializer::onInitialize);
        SupplementalSpawns.configure(loader.isModLoaded("cheesefries_mobs"),loader.getConfigDir());
        // R303, R401. The wood's list of its hollows and sap wells, kept as chunks load, so an animal asks for the
        // nearest one without a world search -- which is the sugar glider's seam's own condition.
        org.realisticworldgen.fabric.wood.WoodIndex.register();
        // R303. What the generator actually cut while the spawn was prepared: the census counts the rule's ceiling, and
        // this is the game's own number, and whether the index the animals search found them in the loaded chunks.
        // R472: the loading screen's record of a planet world's creation ends when the world is ready.
        LoadingProgress.register();
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            var overworld=server.overworld();
            var spawn=overworld.getRespawnData().pos();
            LOGGER.info("Tree hollows: {}; {} indexed within 256 of spawn",TreeHollowDecoration.tally(),
                    org.realisticworldgen.fabric.wood.WoodIndex.count(overworld,spawn,256,org.realisticworldgen.fabric.wood.WoodIndex.Kind.HOLLOW));
        });
        // R310. The salmon run. Everything it does is behind the day-of-the-year gate, so out of season this hook is
        // one modulo every ten ticks for the whole server. The fish's own behaviour is a goal added to VANILLA's
        // salmon by PlanetSalmonMixin, not a mob of ours (R335).
        SalmonRun.register();
        // R473. Frogspawn on the still margins in spring: the one piece of a river's edge that is an event rather than
        // a fixture, laid while the world runs so vanilla's own block hatches it into tadpoles. Out of spring this is a
        // clock read every thirty seconds.
        RiverMarginLife.register();
        BreathingCavePackets.register();
        CaveDripPackets.register();
        BlueGrottoPackets.register();
        RiverCurrentPackets.register();
        LocalWeatherPackets.register();
        PlanetBlockPrecipitation.register();
        // ATMOSPHERE-DESIGN T25: the new atmosphere's shadow run (its own worker thread, saved data, no consumers yet).
        AtmosphereService.register();
        AtmosphereGate.register();
        // Phase 3 (P3-3): the hydrology router's service, saved data, commands, rwgFlashFloods toggle and save acknowledgement.
        PrecipitationRouterService.register();
        // Phase 2 (P2-9): real vanilla bolts from the atmosphere's flashes, atmosphere-mode levels only.
        AtmosphereLightningService.register();
        // Phase 2 (P2-2): window and point packets, sent only to levels whose effective authority is the atmosphere.
        AtmospherePackets.register();
        // SV-23: refuse a client whose build (state list, wire protocol) differs, before chunk palettes can be decoded wrongly.
        BuildHandshake.register();
        WeatherGameplayService.register();
        SurfaceRiverFlowService.register();
        RiverFlowField.register();
        RiverDecorEmitters.register();
        SurfaceSnowMigrationLifecycle.register();
        SurfaceFullSnowLifecycle.register();
        SurfaceSnowService.register();
        SurfaceSnowProjectionService.register();
        SeasonalIceService.register();
        SurfaceWeatherThawService.register();
        org.realisticworldgen.fabric.season.Seasons.register();
        SeasonalCanopyPlayerEdits.register();
        // Protective only: this cannot publish flood water. It prevents an owned dormant marker from disappearing before
        // its PLAYER_EDIT tombstone has crossed the SavedData codec barrier.
        SurfaceFloodPlayerRemovalService.register();
        SurfaceWetnessLiveService.register();
        RainPuddleService.register(WorldgenContent.RAIN_PUDDLE);
        IceSheetService.register(WorldgenContent.ICE_SHEET);
        WeatherLoggedCoverService.register();
        WeatherSurfaceCoatingService.register();
        WeatherLoggedCoverItems.register();
        WeatherLoggedCoverBreaks.register();
        AeolianDustLiveService.register();
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR,Identifier.fromNamespaceAndPath(ID,"planet"),PlanetChunkGenerator.CODEC);
        Registry.register(BuiltInRegistries.BIOME_SOURCE,Identifier.fromNamespaceAndPath(ID,"planet"),PlanetBiomeSource.CODEC);
        PlanetCommands.register();
        VolcanoCommand.register();
        VolcanoStatesService.register();
        // VO-11. Volcanic bombs thrown in the Strombolian and Vulcanian bursts of an erupting stratovolcano near a player.
        VolcanicBombs.register();
        VolcanoUnrest.register();
        LocalWeatherCommands.register();
        AtlasService.register();
        GlobeChartPackets.register();
        CrystalCaveHeat.register();
        SlotCanyonFlood.register();
        DryWashFlood.register();
        CaveRiverFloodService.register();
        CaveRiverBackwaterCoordinator.register();
        // R269. The air over a limnic lake's gas ground, which takes a player's breath and nothing else.
        LimnicGas.register();
        // VOLCANOES-V2 2.16. Volcanic gas takes the same breath, through the same rule.
        VolcanicGasService.register();
        // VX-3. Steam vents at fumarole orifices throw a player upward on a clock.
        SteamVentService.register();
        // VO-18 (2.4). The acid crater lake hurts a swimmer, 1 HP per 2 s.
        AcidLakeService.register();
        // NO-13 (NEW-ORES 5.4). Uranium's radiation: the dose, the sickness and the Geiger counter's clicks.
        RadiationService.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server->server.getWorldGenSettings().dimensions().dimensions().forEach((key,stem)->{
            if(stem.generator() instanceof PlanetChunkGenerator generator) {
                String dimension=java.util.UUID.nameUUIDFromBytes(key.identifier().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                generator.setManifestPath(server.getWorldPath(LevelResource.ROOT).resolve("realistic_worldgen").resolve(dimension+".rwp"));
            }
        }));
        ServerLevelEvents.LOAD.register((server,level)->{
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator) {
                String dimension=java.util.UUID.nameUUIDFromBytes(level.dimension().identifier().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                var manifest=server.getWorldPath(LevelResource.ROOT).resolve("realistic_worldgen").resolve(dimension+".rwp");
                try { PlanetStore.verifyOrCreate(manifest,generator.model()); }
                catch(java.io.IOException e) { throw new java.io.UncheckedIOException("Planet save verification failed; refusing to generate changed terrain",e); }
                // createState already started this model's warm-up. Only the model goes to the worker.
                var planet=generator.model();
                prepareRiverTypes(planet.warmUp(),planet::riverTypes).whenComplete((ignored,error)->{
                    if(error!=null) LOGGER.warn("River table preparation failed, will retry on demand",error);
                });
                // Rehydrate assignment-only current state before the first level tick or packet survey. Daily routing
                // resumes separately and retains this intent in the authoritative river checkpoint.
                SurfaceRiverFlowService.installRetainedCurrentIntentAtStartup(level);
                // Vanilla's stored rain and thunder must not darken or strike a planet: the local storm field owns both.
                PlanetGlobalWeather.onLoad(level);
                level.getWorldBorder().setCenter(0,0);
                level.getWorldBorder().setSize(generator.config.side());
                LOGGER.info("Planet border: {} blocks; settings are locked in the world generator codec",generator.config.side());
                if(VERBOSE) {
                    var model=generator.model();var statistics=org.realisticworldgen.planet.PlanetStatistics.measure(model);
                    LOGGER.info("Planet {}: {} land, {} continents, {} river cells, {} waterfalls, {} rapids, fingerprint {}",
                            model.seed,String.format(java.util.Locale.ROOT,"%.2f%%",statistics.landFraction()*100),
                            statistics.continents(),statistics.riverCells(),model.rivers.waterfalls().size(),
                            model.rivers.rapids().size(),Long.toUnsignedString(model.fingerprint()));
                }
            }
        });
        AtmosphereMapPackets.register();
        LOGGER.info("Cheesefries' World Generator initialized");
    }
}
