package org.realisticworldgen.fabric;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary;
import org.realisticworldgen.planet.CaveRiverBackwaterState;
import org.realisticworldgen.planet.CaveRiverFloodJournal;
import org.realisticworldgen.planet.CaveRiverStages;
import org.realisticworldgen.planet.CaveRiverStages.Cell;
import org.realisticworldgen.planet.CaveRiverStages.Survey;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PrecipitationRouter;

/** A single bounded geometry job per planet. Only the level thread sees saved data or live blocks. */
public final class CaveRiverBackwaterCoordinator implements AutoCloseable {
    private static final Map<ServerLevel,CaveRiverBackwaterCoordinator> LEVELS=new ConcurrentHashMap<>();
    private static final long STEP=CaveRiverFloodJournal.SAMPLE_TICKS;
    private record Region(int x,int z) {
        static Region of(Cell cell){return new Region(cell.x()>>4,cell.z()>>4);}
    }
    private record Basin(Survey survey,CaveRiverBackwaterService service) {}
    private final PlanetModel model;
    private final CaveRiverBackwaterSavedData data;
    private final boolean enabled;
    private final Map<Long,CaveRiverBackwaterRecovery> recovering=new HashMap<>();
    private final Map<Long,Basin> active=new LinkedHashMap<>();
    private final LinkedHashMap<Region,Boolean> recent=new LinkedHashMap<>(64,.75f,true);
    private final ArrayDeque<Region> urgent=new ArrayDeque<>();
    private final java.util.concurrent.ExecutorService worker=Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Cheesefries basin survey").factory());
    private CompletableFuture<List<Survey>> job;
    private Region requested;
    private long retryAt;
    private long warnAfter;
    private int nextPlayer;

    public static void register() {
        ServerLevelEvents.LOAD.register((server,level)->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            boolean enabled=Boolean.parseBoolean(System.getProperty("rwg.flood.backwater","true"))
                    &&Boolean.parseBoolean(System.getProperty("rwg.flood.cave","true"));
            var storage=level.getDataStorage();
            var saved=enabled?storage.computeIfAbsent(CaveRiverBackwaterSavedData.TYPE)
                    :storage.get(CaveRiverBackwaterSavedData.TYPE);
            // Disabling new floods must still allow previously placed water to recede.
            if(saved!=null&&(enabled||!saved.wetBodies().isEmpty()))
                LEVELS.put(level,new CaveRiverBackwaterCoordinator(level,generator.model(),saved,enabled));
        });
        ServerTickEvents.END_LEVEL_TICK.register(level->{
            var session=LEVELS.get(level);
            if(session!=null)WeatherTickGuard.run(level,"CaveRiverBackwaterCoordinator",
                    level.getGameTime(),()->session.tick(level));
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{
            var session=LEVELS.remove(level);
            if(session!=null)session.close();
        });
    }

    private CaveRiverBackwaterCoordinator(ServerLevel level,PlanetModel model,
                                           CaveRiverBackwaterSavedData data,boolean enabled) {
        this.model=model;
        this.data=data;
        this.enabled=enabled;
        try {
            for(long id:data.wetBodies()) {
                var saved=data.get(id);
                var cells=saved.ownership().generated();
                var anchor=cells.isEmpty()?saved.flow().snapshot().generatedFlow().iterator().next():cells.getFirst();
                recovering.put(id,CaveRiverBackwaterRecovery.open(level,data,id));
                urgent.add(Region.of(anchor));
            }
        } catch(RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private void tick(ServerLevel level) {
        long game=level.getGameTime();
        if(job!=null&&job.isDone()) {
            var future=job;
            job=null;
            try {
                var surveys=future.join();
                attach(level,surveys);
                recent.put(requested,true);
                if(recent.size()>64)recent.pollFirstEntry();
            } catch(CompletionException|IllegalArgumentException failure) {
                retryAt=game+200;
                RealisticWorldgen.LOGGER.warn("Basin survey failed for {}",requested,failure);
                if(!recovering.isEmpty())urgent.add(requested);
            }
        }
        // A disabled level still surveys saved water for cleanup. Query the hazard rule
        // only on an observation tick or a potential player survey tick.
        boolean hazards=enabled&&game%5==0&&(!active.isEmpty()||game%20==0)
                &&FloodToggles.pushEnabled(level);
        if(job==null&&game>=retryAt) {
            var target=urgent.pollFirst();
            if(target==null&&hazards&&game%20==0&&!level.players().isEmpty()) {
                var people=level.players();
                var p=people.get(Math.floorMod(nextPlayer++,people.size()));
                if(p.isAlive()&&!p.isSpectator())target=new Region(p.getBlockX()>>4,p.getBlockZ()>>4);
            }
            if(target!=null&&recent.get(target)==null) {
                requested=target;
                var planet=model;
                var region=target;
                job=CompletableFuture.supplyAsync(()->CaveRiverStages.of(planet)
                        .prepareChunk(region.x(),region.z()),worker);
            }
        }
        if(active.isEmpty()||game%5!=0)return;
        if(!hazards) {
            for(var basin:active.values())removeHazard(basin.service());
            return;
        }
        var clock=WeatherClockService.observe(level);
        long now=clock.processedWeatherTick();
        var router=PrecipitationRouterService.router(level);
        var iterator=active.values().iterator();
        while(iterator.hasNext()) {
            var basin=iterator.next();
            var survey=basin.survey();
            var body=survey.body();
            var service=basin.service();
            var saved=service.snapshot();
            long from=saved.reservoir().tick();
            boolean present=level.players().stream().anyMatch(p->p.isAlive()&&!p.isSpectator()
                    &&near(body,p.getBlockX()>>4,p.getBlockZ()>>4));
            boolean wet=!saved.ownership().generated().isEmpty()||!saved.flow().snapshot().generatedFlow().isEmpty();
            if(!present&&!wet) {
                // No water to protect. Stop watching dry basins when their players leave.
                // The next nearby visit must survey again, including the cached adjacent regions.
                recent.keySet().removeIf(region->near(body,region.x(),region.z()));
                service.close();
                iterator.remove();
                continue;
            }
            long through=due(now,body.lagTicks());
            if(through<=from)continue;
            var commit=sample(service,survey,router,now,present);
            if(commit.status()==CaveRiverBackwaterRuntimeBoundary.Status.FAILED_ROLLED_BACK&&game>=warnAfter) {
                warnAfter=game+200;
                RealisticWorldgen.LOGGER.warn("Basin {} rolled back at {}",body.id(),from);
            }
        }
    }

    /** Real water can drown entities even without an explicit impulse. When the level's
     * flood rule turns off, withdraw only owned water, including on later chunk returns. */
    static void removeHazard(CaveRiverBackwaterService service) {
        var held=service.snapshot();
        if(!held.ownership().generated().isEmpty()||!held.flow().snapshot().generatedFlow().isEmpty())
            service.withdraw();
    }

    /** Consume a single interval at the surveyed head. Catch up long absences in
     * bounded dry steps. A missing sample must not swallow later known intervals. */
    static CaveRiverBackwaterService.Commit sample(CaveRiverBackwaterService service,Survey survey,
            PrecipitationRouter router,long now,boolean present) {
        var current=service.snapshot().reservoir();
        if(current.authority().bodyId()!=survey.body().id())throw new IllegalArgumentException("wrong basin");
        long from=current.tick();
        long through=due(now,survey.body().lagTicks());
        if(through<=from)throw new IllegalArgumentException("no complete rain interval");
        long remaining=through-from;
        long interval=STEP;
        OptionalDouble rain=OptionalDouble.empty();
        if(!present)interval=Math.min(remaining,1200);
        else if(remaining>24000)interval=Math.min(remaining-24000,1200);
        else if(router!=null&&survey.head()>=0)
            rain=CaveRiverFloodRain.rain(router,survey.head(),from,now,h->0);
        // Simulate missed intervals without playing historical floods into today's world.
        // A returning player may have missed an entire storm and its recession.
        return service.advance(from+interval,rain.orElse(0),interval==remaining);
    }

    /** The reservoir cursor names upstream samples. Only samples whose entire interval has arrived are due. */
    static long due(long now,int lag) {
        if(lag<0||now<0)throw new IllegalArgumentException("invalid backwater clock");
        long arrived=Math.max(0,now-lag);
        return arrived-arrived%STEP;
    }

    static boolean near(CaveRiverStages.Body body,int x,int z) {
        for(long chunk:body.chunks())
            if(Math.abs((chunk>>32)-x)<=2&&Math.abs((long)(int)chunk-z)<=2)return true;
        return false;
    }

    private void attach(ServerLevel level,List<Survey> surveys) {
        if(surveys.isEmpty())return;
        var clock=WeatherClockService.observe(level);
        for(var survey:surveys) {
            var body=survey.body();
            long id=body.id();
            if(active.containsKey(id)||(!enabled&&!recovering.containsKey(id)))continue;
            var key=CaveRiverBackwaterState.authority(model,body,clock.policyId());
            var saved=data.get(id);
            if(saved!=null)CaveRiverBackwaterRuntimeBoundary.restore(body,key,saved,survey.graph());
            long start=Math.max(0,due(clock.processedWeatherTick(),body.lagTicks())-STEP);
            var pending=recovering.remove(id);
            if(pending!=null)pending.close();
            try {
                var service=CaveRiverBackwaterService.open(level,body,key,start,survey.graph());
                active.put(id,new Basin(survey,service));
            } catch(RuntimeException failure) {
                if(pending!=null&&data.wetBodies().contains(id))
                    recovering.put(id,CaveRiverBackwaterRecovery.open(level,data,id));
                throw failure;
            }
        }
    }

    @Override public void close() {
        if(job!=null)job.cancel(false);
        worker.shutdownNow();
        for(var guard:recovering.values())guard.close();
        for(var basin:active.values())basin.service().close();
        recovering.clear();
        active.clear();
        recent.clear();
        urgent.clear();
    }
}
