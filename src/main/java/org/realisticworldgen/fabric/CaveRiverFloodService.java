package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.CaveRiverFloodCoordinator;
import org.realisticworldgen.planet.CaveRiverFloodCoordinator.*;
import org.realisticworldgen.planet.CaveRiverFloodJournal;
import org.realisticworldgen.planet.CaveRiverFloodRuntime;
import org.realisticworldgen.planet.CaveRiverRoutedReaches.Cell;
import org.realisticworldgen.planet.PlanetModel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/** One runtime per loaded planet level. Only immutable model geometry is prepared off the server thread. */
public final class CaveRiverFloodService {
    private static final long STEP=CaveRiverFloodJournal.SAMPLE_TICKS;
    private static final Map<ServerLevel,Session> LEVELS=new IdentityHashMap<>();
    private static long nextInstance;
    private CaveRiverFloodService() {}

    public static void register() {
        if(!Boolean.parseBoolean(System.getProperty("rwg.flood.cave","true")))return;
        ServerTickEvents.END_LEVEL_TICK.register(level->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            WeatherTickGuard.run(level,"CaveRiverFloodService",level.getGameTime(),()->{
                var session=LEVELS.get(level);
                if(session==null) {
                    if(level.players().isEmpty())return;
                    session=new Session(level,generator.model(),++nextInstance);
                    LEVELS.put(level,session);
                }
                session.tick(level);
            });
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{
            var session=LEVELS.remove(level);
            if(session!=null)session.close();
        });
    }

    private static List<Player> positions(ServerLevel level) {
        var people=new ArrayList<Player>();
        for(var p:level.players())if(p.isAlive()&&!p.isSpectator())
            people.add(new Player(p.getBlockX(),p.getBlockY(),p.getBlockZ()));
        return people;
    }

    static long lastCursor(CaveRiverFloodRuntime.Persisted state,long now) {
        long latest=state.journals().values().stream().mapToLong(j->j.coveredUntil()).max().orElse(-1);
        return latest>=0?latest:Math.max(0,now-now%STEP-STEP);
    }

    private static final class Session {
        private final PlanetModel model;
        private final CaveRiverFloodSavedData data;
        private final CaveRiverFloodRuntime runtime;
        private final CaveRiverFloodCoordinator coordinator;
        private final CaveRiverFloodRain rain;
        private final ExecutorService worker=Executors.newSingleThreadExecutor(
                Thread.ofPlatform().daemon().name("Cheesefries cave survey").factory());
        private final Map<CaveRiverFloodRuntime.Ticket,CompletableFuture<CaveRiverFloodRuntime.Preparation>> jobs=
                new LinkedHashMap<>();
        private final Map<Long,Warning> pending=new LinkedHashMap<>();
        private final Map<Cell,Long> voices=new LinkedHashMap<>();
        private boolean restoring;
        private long retryAfter;
        private Frame visible;
        private long shownAt;

        Session(ServerLevel level,PlanetModel model,long instance) {
            this.model=model;
            data=level.getDataStorage().computeIfAbsent(CaveRiverFloodSavedData.TYPE);
            var saved=data.runtimeState();
            long now=WeatherClockService.observe(level).processedWeatherTick();
            long cursor=lastCursor(saved,now);
            restoring=!saved.journals().isEmpty();
            long boundary=restoring?cursor-STEP:cursor;
            var key=new CaveRiverFloodRuntime.WorldKey(level.dimension().identifier().toString(),model.seed,instance);
            runtime=new CaveRiverFloodRuntime(key,instance,boundary,saved);
            coordinator=new CaveRiverFloodCoordinator(runtime);
            rain=new CaveRiverFloodRain(cursor);
        }

        void tick(ServerLevel level) {
            long game=level.getGameTime();
            var people=positions(level);
            // Publish at most one completed chunk per game tick. Never wait on a worker here.
            var iterator=jobs.entrySet().iterator();
            if(iterator.hasNext()) {
                var entry=iterator.next();
                if(entry.getValue().isDone()) {
                    iterator.remove();
                    try {
                        coordinator.publish(entry.getValue().join(),people);
                    } catch(CompletionException|IllegalArgumentException failure) {
                        runtime.cancel(entry.getKey());
                        retryAfter=game+200;
                        RealisticWorldgen.LOGGER.warn("Cave survey failed for {}",entry.getKey(),failure);
                    }
                }
            }
            if(game>=retryAfter&&(restoring||game%10==0))
                for(var ticket:coordinator.requests(people)) {
                    var planet=model;
                    jobs.put(ticket,CompletableFuture.supplyAsync(()->CaveRiverFloodRuntime.prepare(ticket,planet),worker));
                }
            // Preserve delayed rain across a restart until the first occupied chunks have been rebuilt.
            if(restoring) {
                if(people.isEmpty()||!jobs.isEmpty())return;
                restoring=false;
            }
            long now=WeatherClockService.observe(level).processedWeatherTick();
            if(now-rain.cursor()>=STEP) {
                var result=rain.sample(level,model.grid,now,coordinator,people);
                if(result.isEmpty()) {
                    visible=null;
                    return;
                }
                var frame=result.get();
                data.setRuntimeState(runtime.persisted());
                if(now-rain.cursor()>=STEP) {
                    visible=null;
                    return;
                }
                shownAt=game;
                visible=frame;
                for(var warning:frame.warnings())if(warning.arrival()>now)pending.put(warning.reach(),warning);
            }
            if(game%5!=0)return;
            voices.values().removeIf(until->until<=game);
            pending.values().removeIf(warning->{
                long ahead=warning.arrival()-now;
                if(ahead>60)return false;
                if(ahead>0&&open(level,warning.position()))sound(level,warning.position(),game,true,.45f);
                return true;
            });
            if(visible==null||game-shownAt>=STEP||people.isEmpty()||visible.flows().isEmpty())return;
            var wet=eligible(visible,cell->open(level,cell));
            if(wet.isEmpty())return;
            var pushed=new HashSet<Integer>();
            boolean pushing=FloodToggles.pushEnabled(level);
            int sprays=0;
            for(var flow:wet) {
                var cell=flow.wet().cell();
                double depth=flow.wet().depth(),top=cell.y()+depth;
                if(game-shownAt<5) {
                    if(sprays<24&&Math.floorMod(cell.hashCode()+game/STEP,5)==0) {
                        FloodEffects.spray(level,cell.x(),top,cell.z(),1,.28);
                        sprays++;
                    }
                    if(depth>=.01)sound(level,cell,game,false,(float)Math.min(.42,Math.sqrt(depth)*.65));
                }
                if(!pushing)continue;
                var box=new AABB(cell.x(),cell.y(),cell.z(),cell.x()+1,top,cell.z()+1);
                for(var mob:level.getEntitiesOfClass(LivingEntity.class,box)) {
                    if(!mob.isAlive()||mob.isSpectator()
                            ||mob instanceof ServerPlayer p&&(p.isCreative()||p.getAbilities().flying)
                            ||!pushed.add(mob.getId()))continue;
                    FloodEffects.carry(mob,impulse(flow),true);
                }
            }
        }

        private void sound(ServerLevel level,Cell cell,long game,boolean warning,float volume) {
            for(var previous:voices.keySet()) {
                double dx=(double)previous.x()-cell.x(),dy=(double)previous.y()-cell.y(),dz=(double)previous.z()-cell.z();
                if(dx*dx+dy*dy+dz*dz<=32*32)return;
            }
            voices.put(cell,game+(warning?52:40));
            var sound=AtmosphereContent.sound(warning?"water.cave.warning":"water.cave.current").value();
            level.playSound(null,new BlockPos(cell.x(),cell.y(),cell.z()),sound,SoundSource.WEATHER,volume,1);
        }

        void close() {
            runtime.close();
            for(var future:jobs.values())future.cancel(false);
            jobs.clear();
            worker.shutdownNow();
        }
    }

    private static boolean open(ServerLevel level,Cell cell) {
        var chunk=level.getChunkSource().getChunkNow(cell.x()>>4,cell.z()>>4);
        return chunk!=null&&chunk.getBlockState(new BlockPos(cell.x(),cell.y(),cell.z())).isAir();
    }

    static List<Flow> eligible(Frame frame,Predicate<Cell> loadedAir) {
        var cells=new LinkedHashMap<Cell,Flow>();
        for(var flow:frame.flows()) {
            var cell=flow.wet().cell();
            if(flow.wet().depth()>0&&loadedAir.test(cell))
                cells.merge(cell,flow,(a,b)->a.wet().depth()>=b.wet().depth()?a:b);
        }
        return List.copyOf(cells.values());
    }

    static FloodEffects.Impulse impulse(Flow flow) {
        var face=flow.outlet();
        var cell=flow.wet().cell();
        double dx=face.upstream().x()+face.dx()-cell.x(),dz=face.upstream().z()+face.dz()-cell.z();
        double distance=Math.hypot(dx,dz);
        if(distance==0) {dx=face.dx();dz=face.dz();distance=1;}
        return FloodEffects.along(dx/distance,dz/distance,SlotCanyonFlood.CARRY*flow.wet().depth(),0);
    }
}
