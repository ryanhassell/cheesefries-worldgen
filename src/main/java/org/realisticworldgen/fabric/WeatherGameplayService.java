package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.WeatherWindPolicy;

/** Server-owned player consequences of the same local event seen by weather particles and commands. */
public final class WeatherGameplayService {
    static final int WIND_INTERVAL_TICKS=1,EXPOSURE_INTERVAL_TICKS=5;
    private WeatherGameplayService() {}

    public static void register() {
        WeatherWindPackets.register();
        VortexEntityEffects.register();
        StormBlockDamageService.register();
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->RegionalWeatherService.forgetPlayer(handler.player));
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"WeatherGameplayService",level.getGameTime(),()->{
            if(level.getGameTime()%WIND_INTERVAL_TICKS!=0||level.players().isEmpty())return;
            long sequence=level.getGameTime();
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                for(var player:level.players())WeatherWindEffects.clearPlayer(player,sequence,sequence);
                return;
            }
            boolean exposureTick=level.getGameTime()%EXPOSURE_INTERVAL_TICKS==0;
            var clock=WeatherClockService.observe(level);
            // The atmosphere is the only weather: a level without a running one is calm and has no weather gameplay.
            if(!AtmosphereWeatherAdapter.active(level)) {
                for(var player:level.players())WeatherWindEffects.clearPlayer(
                        player,clock.canonicalProcessedTick(),sequence);
                return;
            }
            for(var player:level.players()) {
                if(!player.isAlive()||player.isRemoved()||player.isCreative()||player.isSpectator()||player.isSleeping()
                        ||!level.hasChunkAt(player.blockPosition())) {
                    WeatherWindEffects.clearPlayer(player,clock.canonicalProcessedTick(),sequence);continue;
                }
                var sample=AtmosphereWeatherAdapter.atFor(player,level,generator.model(),clock,player.getX(),player.getZ());
                boolean wind=hasWindGameplay(sample),precipitation=exposureTick&&hasExposureGameplay(sample);
                if(!wind)WeatherWindEffects.clearPlayer(player,clock.canonicalProcessedTick(),sequence);
                if(!wind&&!precipitation)continue;
                var exposure=WeatherShelter.sample(level,player,sample);
                if(wind)WeatherWindEffects.publishPlayer(level,player,sample,exposure.wind(),
                        clock.canonicalProcessedTick(),sequence);
                if(precipitation)WeatherExposureEffects.apply(level,player,sample,exposure.precipitation(),EXPOSURE_INTERVAL_TICKS);
            }
        }));
    }

    static boolean hasGameplay(RegionalWeatherService.Sample sample) {
        return hasExposureGameplay(sample)||hasWindGameplay(sample);
    }

    static boolean hasExposureGameplay(RegionalWeatherService.Sample sample) {
        var event=sample.event();
        return event.kind()==WeatherEventState.Kind.HAIL||event.kind()==WeatherEventState.Kind.BLIZZARD
                ||event.kind()==WeatherEventState.Kind.THUNDERSNOW&&event.windMetresPerSecond()>=15.6;
    }

    static boolean hasWindGameplay(RegionalWeatherService.Sample sample) {
        return Math.hypot(sample.windXMps(),sample.windZMps())>WeatherWindPolicy.START_METRES_PER_SECOND;
    }
}
