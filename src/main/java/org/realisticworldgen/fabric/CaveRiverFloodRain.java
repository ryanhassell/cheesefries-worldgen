package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CaveRiverFloodCoordinator;
import org.realisticworldgen.planet.CaveRiverFloodJournal;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.IntToDoubleFunction;

/** Per-level weather cursor. Acknowledges only intervals already accepted by the flood runtime. */
final class CaveRiverFloodRain {
    private static final long STEP=CaveRiverFloodJournal.SAMPLE_TICKS;
    private long cursor;
    private PrecipitationRouter registered;

    CaveRiverFloodRain(long cursor) {
        if(cursor<0||cursor%STEP!=0)throw new IllegalArgumentException("invalid cave weather cursor");
        this.cursor=cursor;
    }

    long cursor(){return cursor;}

    Optional<CaveRiverFloodCoordinator.Frame> sample(ServerLevel level,PlanetGrid grid,long now,
            CaveRiverFloodCoordinator coordinator,List<CaveRiverFloodCoordinator.Player> players) {
        var router=PrecipitationRouterService.router(level);
        if(router!=registered) {
            registered=router;
            if(router!=null)PrecipitationRouterService.registerConsumer(level,"cave_river",this::cursor);
        }
        return sample(router,now,coordinator,players,head->{
            double[] at=grid.block(grid.face(head),grid.x(head),grid.z(head));
            return RegionalWeatherService.rainAt(level,at[0],at[1]);
        });
    }

    Optional<CaveRiverFloodCoordinator.Frame> sample(PrecipitationRouter router,long now,
            CaveRiverFloodCoordinator coordinator,List<CaveRiverFloodCoordinator.Player> players,
            IntToDoubleFunction legacy) {
        if(now<STEP)return Optional.empty();
        long latest=now-now%STEP;
        if(latest<=cursor)return Optional.empty();
        // Replay consecutive ledger intervals during asynchronous restart. Never extrapolate
        // a present local reading backwards. At most one interval is consumed per server tick.
        long end=router==null?latest:Math.min(cursor+STEP,latest);
        long from=end-STEP;
        var result=coordinator.observe(from,players,head->rain(router,head,from,now,legacy));
        if(result.isEmpty()&&end<latest) {
            // History outside retention is unknown. A successful current sample will
            // reset warm-up at the gap without inventing the missing rain.
            long current=latest-STEP;
            result=coordinator.observe(current,players,head->rain(router,head,current,now,legacy));
            end=latest;
        }
        if(result.isPresent())cursor=end;
        return result;
    }

    /** Share the atmosphere sampler's rate-to-intensity curve. Snow never becomes liquid here.
     * A bound router owns its GAP segments. An incomplete ledger response remains unknown. */
    static OptionalDouble rain(PrecipitationRouter router,int head,long from,long now,IntToDoubleFunction legacy) {
        if(router==null)return OptionalDouble.of(legacy.applyAsDouble(head));
        var p=router.interval(head,from,from+STEP,now);
        if(!p.complete())return OptionalDouble.empty();
        double rate=p.liquidMm()/STEP;
        return OptionalDouble.of(1-StrictMath.exp(-rate/WeatherSampler.P0));
    }
}
