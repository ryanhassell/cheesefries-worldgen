package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.planet.*;

/** One sampled local weather answer for particles, operator readouts and regional command overlays. */
public final class RegionalWeatherService {
    public record Sample(double rain,double snow,double convective,double windXMps,double windZMps,
                         WeatherEventState event,boolean commanded,boolean eventCommanded) {
        public Sample(double rain,double snow,double convective,double windXMps,double windZMps,
                      WeatherEventState event,boolean commanded) {
            this(rain,snow,convective,windXMps,windZMps,event,commanded,false);
        }
    }
    private RegionalWeatherService() {}

    /**
     * Whether a sample at {@code tick} answers from the live atmosphere: the level's authority is the atmosphere and its
     * router is in a LEDGER segment at that tick. A level without the atmosphere, or a GAP segment, answers nothing.
     */
    static boolean dispatchesToLedger(PrecipitationRouter router,long tick,boolean atmosphereActive) {
        return atmosphereActive&&router!=null&&tick>=0&&router.modeAt(tick)==PrecipitationRouter.Mode.LEDGER;
    }
    /** {@link #dispatchesToLedger} for a level and its clock (the hydrology tick is the processed weather tick). */
    static boolean ledgerLevel(ServerLevel level,WeatherClockService.Advance clock) {
        var router=PrecipitationRouterService.router(level);
        return router!=null&&dispatchesToLedger(router,clock.processedWeatherTick(),AtmosphereWeatherAdapter.active(level));
    }
    /**
     * Water that fell on one cell over the look-back window of a reading. With no router it is exactly the
     * {@code legacy} supplier; with a router (LEDGER or GAP segments) the router answers.
     */
    static CellPrecipitation accumulated(PrecipitationRouter router,java.util.function.Supplier<CellPrecipitation> legacy,
                                         int cell,long from,long tick) {
        if(router==null)
            return legacy.get();
        var p=router.interval(cell,from,tick,tick);
        double total=p.liquidMm()+p.solidMm();
        return new CellPrecipitation(total,total<=0?0:Noise.clamp(p.liquidMm()/total,0,1));
    }

    /*
     * The dispatcher. Every answer comes from the atmosphere adapter. The {@code authority} parameter is ignored
     * and kept only until the callers stop passing it.
     */

    /** Plain sampling for chunks, covers, puddles, ice, snow and operator queries. It uses no hysteresis and writes
     *  no memory, so these samplers can never change the class a player is told. */
    static Sample at(ServerLevel level,PlanetModel model,WeatherClockService.Advance clock,
                     Object authority,double x,double z) {
        return AtmosphereWeatherAdapter.at(level,model,clock,x,z);
    }
    /** Sampling for a caller that owns its own history; the previous class is ignored (the adapter keeps none for it). */
    static Sample at(ServerLevel level,PlanetModel model,WeatherClockService.Advance clock,
                     Object authority,double x,double z,WeatherEventState.Kind previous) {
        return AtmosphereWeatherAdapter.at(level,model,clock,x,z);
    }
    /** One player's view and damage: the adapter keeps that player's own class history, so the packet and the gameplay
     *  effects agree. */
    static Sample atFor(ServerPlayer player,ServerLevel level,PlanetModel model,WeatherClockService.Advance clock,
                        Object authority,double x,double z) {
        return AtmosphereWeatherAdapter.atFor(player,level,model,clock,x,z);
    }

    /** Drops a departed player's history. A level change needs no call: the adapter's memory is keyed by level too. */
    static void forgetPlayer(ServerPlayer player) {
        AtmosphereWeatherAdapter.forgetPlayer(player);
    }

    /** The full local sample over a column, for server consumers that need the storm at a player and not the dimension
     *  flag. Null on levels that are not planets. */
    public static Sample sampleAt(ServerLevel level,double x,double z) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return null;
        return AtmosphereWeatherAdapter.at(level,generator.model(),WeatherClockService.observe(level),x,z);
    }

    /** Local rain visibility (0 to 1) over a column, for server consumers with no sample of their own. Zero on levels
     *  that are not planets. */
    public static double rainAt(ServerLevel level,double x,double z) {
        var sample=sampleAt(level,x,z);
        return sample==null?0:sample.rain();
    }
}
