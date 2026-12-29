package org.realisticworldgen.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.core.WritableRegistry;
import org.realisticworldgen.fabric.AtlasPackets;
import org.realisticworldgen.fabric.GlobeChartPackets;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.BioBayContent;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.GoldPanContent;
import org.realisticworldgen.fabric.WorldgenContent;

public final class PlanetClient implements ClientModInitializer {
    static void clearMapSession() {
        PlanetMapScreen.clearCharts();
        PlanetMapScreen.REOPEN.clear();
        PlanetMapScreen.VIEWS.clear();
    }

    // Reset per-connection latches, fades and level references. AtmosphereView
    // owns its timeline by level and may already have the destination's window.
    static void clearWeatherSession() {
        LocalWeatherView.forget();
        ClientAtmosphereGuard.reset();
        AtmosphereFacade.forget();
        AtmosphereFlashes.forget();
        AtmosphereSky.forget();
        DistantStormView.forget();
        AeolianDustView.forget();
    }

    private static void clearLevelEffects() {
        CloudSources.forget();
        RiverCurrentView.forget();
        BreathingCaves.forget();
        CaveDrips.forget();
        BlueGrottoLight.forget();
        VolcanicDepthsAmbience.forget();
        QuakeShake.forget();
        ReddThrows.forget();
        Surf.forget();
        LocalWeatherWind.forget();
        StormFunnelRenderer.forget();
        WeatherLoggedCoverRenderer.forget();
        WeatherSurfaceCoatingRenderer.forget();
    }

    // Client thread only. INIT precedes the new level and its first packets.
    // A callback for an old listener must be harmless even before the new player exists.
    private static WeakReference<ClientPacketListener> play;
    private static boolean joined;

    static void clearSession(boolean resetSpeed) {
        play=null;
        joined=false;
        ProspectingSites.SESSION.clear();
        // An incoming integrated server can already own the shared AtmosMotion value.
        if(resetSpeed) org.realisticworldgen.fabric.WeatherSpeedRules.forgetClient();
        clearLevelEffects();
        clearMapSession();
        clearWeatherSession();
        AtmosphereView.forget();
        VolcanoStates.forget();
        AirSky.forget();
        org.realisticworldgen.client.clouds.CloudStyleRouter.forget();
    }

    private static void checkDetached(Minecraft client) {
        // Minecraft.disconnect can discard the queued DISCONNECT before it runs.
        if(client.level!=null || play==null || client.getConnection()!=null) return;
        var handler=play.get();
        if(joined || handler==null || !handler.getConnection().isConnected())
            clearSession(client.getSingleplayerServer()==null);
    }

    @Override public void onInitializeClient() {
        // SDL can spend hundreds of milliseconds scanning devices. Do that during loading, before the first map.
        ClientLifecycleEvents.CLIENT_STARTED.register(client->MapGamepads.SHARED.ready(new MapPreferences()));
        RiverCurrentView.install();
        // ORE-NAMES 3 (ON-1): the small grey <Host> <Metal> Ore line under an ore's name, vanilla's ores too; NO-17: the gray "Salted" line under a salted food's.
        net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback.EVENT.register((stack,context,flag,lines)->{org.realisticworldgen.fabric.OreTooltips.insert(stack,lines);org.realisticworldgen.fabric.SaltedFoods.insert(stack,lines);});
        BuildHandshakeClient.register();
        WeatherSurfaceTints.register();
        MercuryFluidRender.register();
        LavaLookRender.register();
        RiverWaterRender.register();
        VolcanoStates.setVentListener(LavaLookRender::markDirty);
        // RIVER-LIFE (RL-4): receivers and ticks, then the particle providers, in one hub each.
        RiverLifeClient.register();
        var menus=(WritableRegistry<MenuScreens.ScreenConstructor<?,?>>)BuiltInClientRegistries.MENU_SCREEN;
        // NO-19: the blast furnace screen for the mod's own five-slot menu.
        MenuScreens.register(menus,org.realisticworldgen.fabric.ProspectorMenu.TYPE,ProspectorScreen::new);
        MenuScreens.register(menus,org.realisticworldgen.fabric.Workshop.CUTTING,WorkshopScreens.Cutter::new);
        MenuScreens.register(menus,org.realisticworldgen.fabric.Workshop.FIRING,WorkshopScreens.Kiln::new);
        MenuScreens.register(menus,org.realisticworldgen.fabric.FluxBlastFurnaceMenu.TYPE,FluxBlastFurnaceScreen::new);

        MenuScreens.register(menus,org.realisticworldgen.fabric.LeadLinedChestMenu.TYPE,net.minecraft.client.gui.screens.inventory.ContainerScreen::new);
        // The weather_speed game rule: the server's value, and the next world must not inherit it.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                org.realisticworldgen.fabric.WeatherSpeedRules.Payload.TYPE,
                (packet,context)->org.realisticworldgen.fabric.WeatherSpeedRules.acceptClient(packet));
        var particles=ParticleProviderRegistry.getInstance();
        RiverLifeClient.particles(particles);
        particles.register(WorldgenContent.GLOW_WORM_DRIP_HANG,sprites->GlowWormDripParticle.provider(GlowWormDripParticle.Stage.HANG,sprites));
        particles.register(WorldgenContent.GLOW_WORM_DRIP_FALL,sprites->GlowWormDripParticle.provider(GlowWormDripParticle.Stage.FALL,sprites));
        particles.register(WorldgenContent.GLOW_WORM_DRIP_LAND,sprites->GlowWormDripParticle.provider(GlowWormDripParticle.Stage.LAND,sprites));
        particles.register(org.realisticworldgen.fabric.MercuryContent.QUICKSILVER_DROP,sprites->QuicksilverDropParticle.provider(QuicksilverDropParticle.Stage.FALL,sprites));
        particles.register(org.realisticworldgen.fabric.MercuryContent.QUICKSILVER_SPLASH,sprites->QuicksilverDropParticle.provider(QuicksilverDropParticle.Stage.SPLASH,sprites));
        particles.register(WorldgenContent.ALKALI_FLY,AlkaliFlyParticle::provider);
        ClientTickEvents.END_LEVEL_TICK.register(AlkaliFlies::tick);
        particles.register(WorldgenContent.SULFUR_STEAM,SulfurSteamParticle::provider);
        ClientTickEvents.END_LEVEL_TICK.register(SulfurSteam::tick);
        ClientTickEvents.END_LEVEL_TICK.register(VolcanicDepthsAmbience::tick);
        particles.register(WorldgenContent.SPRING_STEAM,SpringSteamParticle::provider);
        ClientTickEvents.END_LEVEL_TICK.register(SpringSteam::tick);
        // R222. The water an eruption throws. Its steam is R231's own, and its quiet steaming is SpringSteam's, which
        // covers the geyser basins' biome too: vapour off hot water is vapour off hot water.
        particles.register(org.realisticworldgen.fabric.GeyserContent.GEYSER_SPRAY,GeyserSprayParticle::provider);
        ClientTickEvents.END_LEVEL_TICK.register(GeyserJet::tick);
        particles.register(WorldgenContent.VENT_SMOKE,VentSmokeParticle::provider);
        particles.register(WorldgenContent.VENT_SHIMMER,VentShimmerParticle::provider);
        ClientTickEvents.END_LEVEL_TICK.register(WaterfallSpray::tick);
        particles.register(WorldgenContent.BIOLUMINESCENCE,BioluminescenceParticle::provider);
        ClientTickEvents.END_LEVEL_TICK.register(BayGlow::tick);
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,BioBayContent.THROWN_BIOLUMINESCENCE,net.minecraft.client.renderer.entity.ThrownItemRenderer::new);
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,org.realisticworldgen.fabric.SilverContent.ARROW_TYPE,SilverArrowRenderer::new);
        // VO-11. The volcanic bomb: a tumbling magma block.
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,org.realisticworldgen.fabric.VolcanicBombEntity.TYPE,VolcanicBombRenderer::new);
        particles.register(BioBayContent.BIOLUMINESCENT_SPARK,BioluminescenceParticle::spark);
        ClientTickEvents.END_LEVEL_TICK.register(BottleGlow::tick);
        // R367-R378. The atmosphere: one framework, one budget, one tick, and every effect plugged into it.
        particles.register(AtmosphereContent.SUN_HAZE,SunHazeParticle::provider);
        particles.register(AtmosphereContent.BREATH,AirPuffParticle::provider);
        particles.register(AtmosphereContent.STEP_PUFF,GroundParticle::puff);
        particles.register(AtmosphereContent.STEP_GRAIN,GroundParticle::grain);
        particles.register(AtmosphereContent.RAINBOW,RainbowParticle::provider);
        particles.register(AtmosphereContent.RAIN_STREAK,RainStreakParticle::provider);
        particles.register(AtmosphereContent.WISP,WispParticle::provider);
        particles.register(AtmosphereContent.POLLEN,DriftParticle::pollen);
        particles.register(AtmosphereContent.SEED_FLUFF,DriftParticle::fluff);
        particles.register(AtmosphereContent.MIDGE,SwarmParticle::midge);
        particles.register(AtmosphereContent.EMBER,EmberParticle::provider);
        particles.register(AtmosphereContent.SHIMMER,HazeParticle::shimmer);
        particles.register(AtmosphereContent.FOG,HazeParticle::fog);
        particles.register(AtmosphereContent.VOLCANIC_HAZE,VolcanicHazeParticle::provider);
        particles.register(AtmosphereContent.STORM_CLOUD,StormCloudParticle::provider);
        particles.register(AtmosphereContent.TORNADO_DEBRIS,TornadoDebrisParticle::provider);
        particles.register(AtmosphereContent.GLINT,GlintParticle::provider);
        particles.register(AtmosphereContent.SEA_FOAM,AirPuffParticle::foam);
        particles.register(AtmosphereContent.RIPPLE,RippleParticle::provider);
        particles.register(GoldPanContent.GARNET_WASH,GarnetWashParticle::provider);
        particles.register(AtmosphereContent.AURORA,AuroraParticle::provider);
        particles.register(AtmosphereContent.BIRD,SkeinParticle::provider);
        particles.register(AtmosphereContent.FRAGMENT,GroundParticle::fragment);
        // R371, R375. The ash a venting dome throws downwind, the bed of it on the ground, and the flicker inside the
        // plume that a player remembers.
        particles.register(AtmosphereContent.ASH,AshParticle::falling);
        particles.register(AtmosphereContent.ASH_BED,AshParticle::bed);
        particles.register(AtmosphereContent.BOLT,BoltParticle::provider);
        // VO-10. The eruption sky show: the ash column's billows (cold and glowing) and the lava a fountain throws.
        particles.register(AtmosphereContent.ASH_BILLOW,AshBillowParticle::cold);
        particles.register(AtmosphereContent.ASH_BILLOW_LIT,AshBillowParticle::lit);
        particles.register(AtmosphereContent.LAVA_SPATTER,LavaSpatterParticle::provider);
        // R368. Light coming down through a break in the clouds the game is drawing.
        particles.register(AtmosphereContent.SUNBEAM,SunbeamParticle::provider);
        // R378. What the animals throw that nothing else did: a whale's and an orca's blow, the silt a hen salmon lifts
        // off her redd, and a chip off a beaver's teeth that floats away downstream.
        particles.register(AtmosphereContent.BLOW,BlowParticle::provider);
        particles.register(AtmosphereContent.SILT,SiltParticle::provider);
        particles.register(AtmosphereContent.WOOD_CHIP,ChipParticle::provider);
        // Every effect in the lane is installed here, ONCE, and `gradlew atmosphereCheck` fails the build if one is not
        // or if one is twice: R376's haze was written, reviewed and merged without ever being added to this line, so it
        // had never once been drawn in a world; and a merge later put five effects on this line twice, which drew every
        // one of them twice over. An effect that is not in this call does not exist.
        Air.install(new PlumeWind(),new SunShafts(),new Breath(),new Footfalls(),new Rainbows(),new RainCurtain(),new DistantStorms(),new LocalRain(),new LocalSnow(),new LocalHail(),new Thunder(),
                new MarshGas(),new LivingAir(),new AutumnLeaves(),new HeatAir(),new WaterAir(),new ColdAir(),new WindAir(),new WindBed(),new StormRoar(),new StormAudio(),new VortexAudio(),new Shoreline(),new AfterRain(),new Aurora(),new Skeins(),
                new GasHaze(),new VolcanicHaze(),new Glitter(),new FallingDust(),new AshFall(),new LavaFountain(),new Catchment(),new IceHalo(),new CloudRays(),
                new VeldFire(),
                new SalmonThrows(),new ReddThrows(),
                new BreathingCaves(),new CaveDrips(),
                new BiomeVoices(),new WaterVoices(),new VentVoices(),
                // RL-13. Spray off the rocks, lips and holes of every rapid, from the surf field's emitters.
                new RapidSpray(),
                new RiverLeafDrift());
        ClientTickEvents.END_LEVEL_TICK.register(Air::tick);
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_ink"),AtlasInk.LIBRARY);
        AtlasWildlife.install();
        ProspectingSites.install();
        net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback.EVENT.register((stack,context,flag,lines)->
                org.realisticworldgen.fabric.AtlasProspects.tooltip(stack,lines,ProspectingSites::chartHistory));
        org.realisticworldgen.fabric.CartographyContent.openAtlas=stack->{
            var client=net.minecraft.client.Minecraft.getInstance();
            if(client.player!=null&&client.gui.screen()==null) {
                var screen=new PlanetMapScreen(null,true);
                screen.charts(org.realisticworldgen.fabric.AtlasProspects.marks(stack));
                client.gui.setScreen(screen);
            }
        };
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.ProspectorMenu.Report.TYPE,
                (packet,context)->packet.apply(context.client().player));
        MountedView.install();
        org.realisticworldgen.fabric.CartographyContent.open=atlas->{
            var client=net.minecraft.client.Minecraft.getInstance();
            if(client.player!=null&&client.gui.screen()==null)
                client.gui.setScreen(new PlanetMapScreen(null,atlas));
        };
        org.realisticworldgen.client.season.SeasonClient.register();
        ClientPlayNetworking.registerGlobalReceiver(GlobeChartPackets.Reply.TYPE,
                (packet,context)->PlanetMapScreen.receiveChart(packet));
        ClientPlayNetworking.registerGlobalReceiver(AtlasPackets.ForgetSurvey.TYPE,(packet,context)->
                PlanetMapScreen.forgetSurvey(context.client().gui.screen() instanceof PlanetMapScreen map?map:null));
        ClientPlayNetworking.registerGlobalReceiver(AtlasPackets.View.TYPE,(packet,context)->{
            if(context.client().gui.screen() instanceof PlanetMapScreen screen) screen.receive(packet);
        });
        ClientPlayNetworking.registerGlobalReceiver(AtlasPackets.Unchanged.TYPE,(packet,context)->{
            if(context.client().gui.screen() instanceof PlanetMapScreen screen) screen.receiveUnchanged(packet);
        });
        ClientPlayNetworking.registerGlobalReceiver(AtlasPackets.Batch.TYPE,(batch,context)->{
            if(context.client().gui.screen() instanceof PlanetMapScreen screen)
                for(var page:batch.pages()) screen.receive(page);
        });
        ClientPlayNetworking.registerGlobalReceiver(AtmosphereMapPackets.State.TYPE,(packet,context)->{
            if(context.client().gui.screen() instanceof PlanetMapScreen screen) screen.receiveStorms(packet);
        });
        // R378. A hen salmon beating her redd, said by the server on the tick it happens (AirActs).
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.AirActs.Act.TYPE,
                (packet,context)->ReddThrows.heard(packet));
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.BreathingCavePackets.State.TYPE,(packet,context)->{
            var level=context.client().level;
            if(level!=null) BreathingCaves.receive(packet,level);
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.VolcanoStatesPayload.States.TYPE,(packet,context)->
                VolcanoStates.receive(packet));
        // VO-12. A restless volcano's small earthquake: the camera shakes, nothing else.
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.VolcanoQuakePayload.Quake.TYPE,(packet,context)->
                QuakeShake.start(packet));
        ClientTickEvents.END_CLIENT_TICK.register(QuakeShake::tick);
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.CaveDripPackets.State.TYPE,(packet,context)->{
            var level=context.client().level;
            if(level!=null) CaveDrips.receive(packet,level);
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.BlueGrottoPackets.State.TYPE,(packet,context)->{
            var level=context.client().level;
            if(level!=null) BlueGrottoLight.receive(packet,level);
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.RiverCurrentPackets.State.TYPE,(packet,context)->
                RiverCurrentView.receive(packet));
        // A same-dimension respawn adds a new local player without changing levels.
        // Bind on receive too so an early packet for that player survives the callback.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents.ENTITY_LOAD.register((entity,level)->{
            if(entity instanceof net.minecraft.client.player.LocalPlayer)LocalWeatherView.observePlayer(entity);
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.LocalWeatherPackets.State.TYPE,(packet,context)->{
            var level=context.client().level;
            if(level!=null) {
                LocalWeatherView.observePlayer(context.client().player);
                LocalWeatherView.receive(packet,level);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.WeatherEventPackets.State.TYPE,(packet,context)->{
            var level=context.client().level;
            if(level!=null) {
                LocalWeatherView.observePlayer(context.client().player);
                LocalWeatherView.receiveEvent(packet,level);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.WeatherWindPackets.State.TYPE,
                (packet,context)->LocalWeatherWind.receive(packet,context.client()));
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.AeolianDustPackets.State.TYPE,(packet,context)->{
            var level=context.client().level;if(level!=null)AeolianDustView.receive(packet,level);
        });
        // P2-3. The live atmosphere: window and point packets are held whatever the authority mode currently is.
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.AtmospherePackets.Window.TYPE,(packet,context)->{
            var level=context.client().level;if(level!=null)ClientAtmosphereGuard.run("AtmosphereView.receiveWindow",()->AtmosphereView.receiveWindow(packet,level));
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.AtmospherePackets.MotionWindow.TYPE,(packet,context)->{
            var level=context.client().level;if(level!=null)ClientAtmosphereGuard.run("AtmosphereView.receiveWindow",()->AtmosphereView.receiveWindow(packet,level));
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.AtmospherePackets.WindWindow.TYPE,(packet,context)->{
            var level=context.client().level;if(level!=null)ClientAtmosphereGuard.run("AtmosphereView.receiveWindow",()->AtmosphereView.receiveWindow(packet,level));
        });
        ClientPlayNetworking.registerGlobalReceiver(org.realisticworldgen.fabric.AtmospherePackets.Point.TYPE,(packet,context)->{
            var level=context.client().level;if(level!=null)ClientAtmosphereGuard.run("AtmosphereView.receivePoint",()->AtmosphereView.receivePoint(packet,level));
        });
        // Each is wrapped by the crash guard (ClientAtmosphereGuard): the first exception switches the atmosphere off for the session.
        ClientAtmosphereGuard.setNotifier(message->{
            var minecraft=net.minecraft.client.Minecraft.getInstance();
            minecraft.execute(()->{if(minecraft.player!=null)minecraft.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));});
        });
        // The dust wall's own guard (DustWallGuard): the first draw failure latches its post-cloud route off and posts one chat line.
        DustWallGuard.setNotifier(message->{
            var minecraft=net.minecraft.client.Minecraft.getInstance();
            minecraft.execute(()->{if(minecraft.player!=null)minecraft.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));});
        });
        ClientTickEvents.END_LEVEL_TICK.register(level->ClientAtmosphereGuard.run("AtmosphereView.tick",()->AtmosphereView.tick(level)));
        // P2-9: sky flashes and client bolts from the atmosphere's flashes (after the view's tick, atmosphere mode only).
        ClientTickEvents.END_LEVEL_TICK.register(level->ClientAtmosphereGuard.run("AtmosphereFlashes.tick",()->AtmosphereFlashes.tick(level)));
        ClientTickEvents.END_LEVEL_TICK.register(level->ClientAtmosphereGuard.run("TornadoParticles.tick",()->TornadoParticles.tick(level)));
        // P2-6: sky darkness, thunder level and fog end from the live sample (atmosphere mode only).
        ClientTickEvents.END_LEVEL_TICK.register(level->ClientAtmosphereGuard.run("AtmosphereSky.tick",()->AtmosphereSky.tick(level)));
        // A dimension transfer keeps the play connection, but the new level must not
        // inherit a river window, cave ambience or particles from the previous one.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client,level)->{
            PlanetMapScreen.cancelChartRequests();
            AtmosphereView.levelChanged(level);
            org.realisticworldgen.client.clouds.CloudStyleRouter.levelChanged(level);
            clearLevelEffects();
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client->{
            if(play!=null) clearSession(client.getSingleplayerServer()==null);
        });
        ClientPlayConnectionEvents.INIT.register((handler,client)->{
            if(play!=null) clearSession(client.getSingleplayerServer()==null);
            play=new WeakReference<>(handler);
        });
        ClientPlayConnectionEvents.JOIN.register((handler,sender,client)->{
            if(play==null || !play.refersTo(handler)) return;
            joined=true;
            ProspectingSites.SESSION.join(sender);
            clearMapSession();
            clearWeatherSession();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->client.execute(()->{
            // If the old level is still visible, it can prepare another frame.
            // Its last use must precede disposal. The detached tick retries.
            if(play!=null && play.refersTo(handler)) checkDetached(client);
        }));
        // CR9. The spike probe of the cloud renderer (CLOUD-RENDERER.md 2.7): /planetclouds probe on|off.
        org.realisticworldgen.client.clouds.CloudProbeCommand.register();
        // CL-17. The cloud fade diagnostic: /planetclouds stats on|off writes one [cloudstats] line per style every 5 s.
        org.realisticworldgen.client.clouds.CloudFadeStats.wire(CloudSources::statsEnvironment,
                line -> com.mojang.logging.LogUtils.getLogger().info(line));
        // CR20. The cloud style router: style A ("Vanilla, Evolved", the default) draws the planet's clouds from the
        // atmosphere frames; style B ("Puffy voxel", CR15) and style C ("Soft volumetric", CR18) register beside it. A new cloud source
        // id tears the backends down.
        org.realisticworldgen.client.clouds.CloudStyleRouter.register(
                org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle.VANILLA_EVOLVED,
                org.realisticworldgen.client.clouds.CloudStyleRouter.factory(
                        java.util.List.of(org.realisticworldgen.client.clouds.gpu.CloudPipelines.MESH_OPAQUE,
                                org.realisticworldgen.client.clouds.gpu.CloudPipelines.MESH_EDGE),
                        ()->new org.realisticworldgen.client.clouds.style.a.StyleABackend(new StyleACloudEnvironment())));
        // Vanilla handles the OIT blit of the same cloud pass used by all three styles.
        var styleBPipelines=new java.util.ArrayList<com.mojang.blaze3d.pipeline.RenderPipeline>();
        styleBPipelines.add(org.realisticworldgen.client.clouds.gpu.CloudPipelines.MESH_OPAQUE);
        styleBPipelines.add(org.realisticworldgen.client.clouds.gpu.CloudPipelines.MESH_EDGE);
        styleBPipelines.add(org.realisticworldgen.client.clouds.gpu.CloudPipelines.MESH_RIM);
        styleBPipelines.add(org.realisticworldgen.client.clouds.gpu.CloudPipelines.MESH_RIM_LAYER);
        org.realisticworldgen.client.clouds.CloudStyleRouter.register(
                org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle.PUFFY_VOXEL,
                org.realisticworldgen.client.clouds.CloudStyleRouter.factory(styleBPipelines,
                        ()->new org.realisticworldgen.client.clouds.style.b.StyleBBackend(new StyleACloudEnvironment())));
        // CR18. Style C ("Soft volumetric") ray-marches in prepare and composites in the cloud slot; the march and the composite must both compile; a failure falls back down the chain.
        org.realisticworldgen.client.clouds.CloudStyleRouter.register(
                org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle.SOFT_VOLUMETRIC,
                org.realisticworldgen.client.clouds.CloudStyleRouter.factory(
                        java.util.List.of(org.realisticworldgen.client.clouds.gpu.CloudPipelines.MARCH,
                                org.realisticworldgen.client.clouds.gpu.CloudPipelines.COMPOSITE),
                        ()->new org.realisticworldgen.client.clouds.style.c.StyleCBackend(new StyleACloudEnvironment())));
        org.realisticworldgen.client.clouds.CloudStyleRouter.init(CloudSources::activeSourceId);
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            checkDetached(client);
            LocalWeatherWind.tick(client);
            // R472. A newly created planet asks the player where they would rather start. It is asked HERE, on the first
            // tick the player is actually in the world, and not on the loading screen: see SpawnChoiceService for the
            // three ways that was tried and why none of them could take a click.
            if(client.player!=null&&client.gui.screen()==null&&PlanetSpawnScreen.offered()) {
                var progress=org.realisticworldgen.planet.PlanetProgress.current();
                if(progress!=null) client.gui.setScreen(new PlanetSpawnScreen(null,progress));
            }
        });
    }
}
