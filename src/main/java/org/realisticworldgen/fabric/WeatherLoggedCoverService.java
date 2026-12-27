package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Entry;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Kind;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Timing;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.WeatherEventState;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Loaded-only lifecycle adapter for persistent cover attached to an unchanged partial structural block. */
public final class WeatherLoggedCoverService {
    static final int MAX_CHUNKS_PER_TICK=4,MAX_ENTRIES_PER_CHUNK_PASS=64;
    private static final Map<ServerLevel,LinkedHashSet<Long>> ACTIVE=new WeakHashMap<>();
    private static final Map<ServerLevel,LinkedHashSet<Long>> RELOADED=new WeakHashMap<>();
    private static final Map<ServerLevel,Map<Long,Integer>> CURSORS=new WeakHashMap<>();
    private WeatherLoggedCoverService() {}

    public static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator
                    &&!WeatherLoggedCoverAccess.entries(chunk).isEmpty()) {
                long key=chunk.getPos().pack();track(level,key);
                RELOADED.computeIfAbsent(level,ignored->new LinkedHashSet<>()).add(key);
            }
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->untrack(level,chunk.getPos().pack()));
        ServerLevelEvents.UNLOAD.register((server,level)->{ACTIVE.remove(level);RELOADED.remove(level);CURSORS.remove(level);});
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"WeatherLoggedCoverService",level.getGameTime(),()->tick(level)));
    }

    /** Returns only an unsupported partial host; known flora keep their lossless wrapper path. */
    static BlockPos partialHost(BlockGetter level,BlockPos candidate,Kind kind) {
        BlockState state=level.getBlockState(candidate);
        int current=genericCapacity(level,candidate,state,kind),below=0;
        if(state.isAir()) {
            BlockPos host=candidate.below();below=genericCapacity(level,host,level.getBlockState(host),kind);
        }
        int offset=partialHostOffset(state.isAir(),current,below);
        if(offset<0&&current==0&&WeatherLoggedCoverGeometry.fullTopHost(level,candidate,state)) {
            // A heightmap cell holding a non-solid block that draws a whole cube (eight layers of ash): its top is already
            // full, so snow is an ordinary layer in the cell above, never a cover on the host's own top plane.
            BlockState above=level.getBlockState(candidate.above());
            if(above.isAir()||above.is(WorldgenContent.SURFACE_SNOW))return candidate.above();
        }
        return offset<0?null:offset==0?candidate:candidate.below();
    }

    static int partialHostOffset(boolean candidateAir,int candidateCapacity,int belowCapacity) {
        if(candidateCapacity<0||belowCapacity<0)throw new IllegalArgumentException("negative partial-cover capacity");
        if(candidateCapacity>0)return 0;
        return candidateAir&&belowCapacity>0?1:-1;
    }

    static int genericCapacity(BlockGetter level,BlockPos pos,BlockState state,Kind kind) {
        if(SnowloggedVegetationBlock.Original.fromVanilla(state)!=null||SnowloggedVegetationBlock.isSnowlogged(state)
                ||PuddleloggedVegetationBlock.isPuddlelogged(state))return 0;
        return WeatherLoggedCoverGeometry.capacityLayers(level,pos,state,kind);
    }

    static Entry cover(ServerLevel level,BlockPos pos) {return WeatherLoggedCoverAccess.get(level,pos);}

    static boolean is(ServerLevel level,BlockPos pos,Kind kind) {
        Entry entry=cover(level,pos);return entry!=null&&entry.kind()==kind;
    }

    static int layers(ServerLevel level,BlockPos pos,Kind kind) {
        Entry entry=cover(level,pos);return entry!=null&&entry.kind()==kind?entry.layers():0;
    }

    static boolean placeNatural(ServerLevel level,BlockPos pos,Kind kind,int requested,Timing timing) {
        Entry current=cover(level,pos);
        if(current!=null) {
            if(!current.natural()||current.kind()!=kind&&!(kind==Kind.SNOW&&current.kind()==Kind.PUDDLE))return false;
            int capacity=WeatherLoggedCoverGeometry.capacityLayers(level,pos,current.host(),kind);
            int target=kind==Kind.ICE
                    ?WeatherLoggedCoverPolicy.naturalIceTarget(requested,capacity,true)
                    :WeatherLoggedCoverPolicy.naturalTarget(requested,capacity,true);
            if(target==0) {
                WeatherLoggedCoverAccess.remove(level,pos,current.kind(),current.host());return false;
            }
            Entry next=current.kind()==kind?current.withLayers(target):current.withKind(kind,target);
            boolean changed=WeatherLoggedCoverAccess.put(level,pos,next.withTiming(timing));
            if(changed)track(level,pos);return changed;
        }
        BlockState host=level.getBlockState(pos);
        int capacity=WeatherLoggedCoverGeometry.capacityLayers(level,pos,host,kind);
        int target=kind==Kind.ICE
                ?WeatherLoggedCoverPolicy.naturalIceTarget(requested,capacity,true)
                :WeatherLoggedCoverPolicy.naturalTarget(requested,capacity,true);
        if(target==0)return false;
        Entry captured=WeatherLoggedCoverAccess.capture(level,pos,kind,target,true,timing);
        boolean placed=captured!=null&&WeatherLoggedCoverAccess.put(level,pos,captured);
        if(!placed&&captured!=null) {
            Entry stored=cover(level,pos);
            if(stored!=null&&stored.natural()&&stored.kind()==kind&&stored.host()==captured.host())
                WeatherLoggedCoverAccess.remove(level,pos,kind,captured.host());
        }
        if(placed)track(level,pos);
        return placed;
    }

    static boolean removeNatural(ServerLevel level,BlockPos pos,Kind kind) {
        Entry entry=cover(level,pos);
        return entry!=null&&entry.kind()==kind&&entry.natural()
                &&WeatherLoggedCoverAccess.remove(level,pos,kind,entry.host());
    }

    static boolean convertNatural(ServerLevel level,BlockPos pos,Kind kind,int requested,Timing timing) {
        Entry current=cover(level,pos);if(current==null||!current.natural())return false;
        int capacity=WeatherLoggedCoverGeometry.capacityLayers(level,pos,current.host(),kind);
        int target=kind==Kind.ICE?WeatherLoggedCoverPolicy.naturalIceTarget(requested,capacity,true)
                :WeatherLoggedCoverPolicy.naturalTarget(requested,capacity,true);
        if(target==0) {
            WeatherLoggedCoverAccess.remove(level,pos,current.kind(),current.host());return false;
        }
        boolean changed=WeatherLoggedCoverAccess.put(level,pos,current.withKind(kind,target).withTiming(timing));
        if(changed)track(level,pos);return changed;
    }

    static Timing puddleTiming(long now,long dryTicks) {
        return new Timing(Math.addExact(now,dryTicks),-1,-1);
    }

    static Timing inertTiming() {return new Timing(Long.MAX_VALUE,-1,-1);}

    private static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var active=ACTIVE.get(level);if(active==null||active.isEmpty())return;
        var clock=WeatherClockService.observe(level);
        int chunks=Math.min(MAX_CHUNKS_PER_TICK,active.size());
        var frame=RainPuddleService.rainFrame(level,clock);
        var calendar=AtmosphereService.calendar(level,clock);
        for(int n=0;n<chunks;n++)tickChunk(level,generator,clock,calendar,frame,active);
    }

    private static void tickChunk(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                  SeasonCalendar calendar,RainPuddleService.RainFrame frame,LinkedHashSet<Long> active) {
        long key=active.iterator().next();active.remove(key);
        int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);LevelChunk chunk=level.getChunkSource().getChunkNow(cx,cz);
        if(chunk==null){untrack(level,key);return;}
        List<Entry> entries=WeatherLoggedCoverAccess.entries(chunk);
        if(entries.isEmpty()){untrack(level,key);return;}
        int start=CURSORS.computeIfAbsent(level,ignored->new java.util.HashMap<>()).getOrDefault(key,0);
        int checked=Math.min(MAX_ENTRIES_PER_CHUNK_PASS,entries.size());
        var batch=WeatherLoggedCoverAccess.maintenanceBatch(level,chunk);
        var reloads=RELOADED.get(level);boolean reloaded=reloads!=null&&reloads.contains(key);
        for(int n=0;n<checked;n++)maintain(level,generator,clock,calendar,frame,
                entries.get((start+n)%entries.size()),reloaded,batch);
        batch.commit();
        CURSORS.get(level).put(key,(start+checked)%Math.max(1,entries.size()));
        if(reloaded&&start+checked>=entries.size())reloads.remove(key);
        active.add(key);
    }

    private static void maintain(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                 SeasonCalendar calendar,RainPuddleService.RainFrame frame,Entry persisted,boolean reloaded,
                                 WeatherLoggedCoverAccess.MaintenanceBatch batch) {
        BlockPos pos=BlockPos.of(persisted.position());Entry entry=batch.get(pos);
        if(entry==null) {
            // The attachment survived but its exact host did not. Remove only the sidecar; the replacement is sovereign.
            batch.remove(pos);return;
        }
        if(!entry.natural())return;
        int capacity=WeatherLoggedCoverGeometry.capacityLayers(level,pos,entry);
        int maintained=WeatherLoggedCoverPolicy.maintainedLayers(entry.layers(),capacity,entry.natural());
        if(maintained==0) {batch.remove(pos,entry.kind(),entry.host());return;}
        if(entry.layers()!=maintained) {
            entry=entry.withLayers(maintained);if(!batch.put(pos,entry))return;
        }
        long now=level.getGameTime();
        if(entry.kind()==Kind.SNOW||entry.kind()==Kind.POWDER) {
            // SurfaceSnowMarkerSavedData/PowderSnowLayerSavedData remain the physical authority. Their chunk-load
            // replay sees these entries and removes them only after the same snow-budget checks as block cover.
            return;
        }
        if(!RegionalWeatherService.ledgerLevel(level,clock)||(entry.kind()==Kind.PUDDLE&&!frame.coversTarget())) {
            if(entry.kind()==Kind.PUDDLE)batch.remove(pos,Kind.PUDDLE,entry.host());
            return;
        }
        var sample=frame.at(level,generator,pos.getX()+.5,pos.getZ()+.5);
        boolean exposed=PlanetGlobalWeather.open(level,pos.above());
        // The saved deadline is not evidence of rain. Only remove the natural attachment, never its host.
        if(entry.kind()==Kind.PUDDLE&&!frame.wet(sample,exposed)) {
            batch.remove(pos,Kind.PUDDLE,entry.host());return;
        }
        double temperature=SurfaceMicroclimate.sampleAtSeason(generator.model(),pos.getX()+.5,pos.getZ()+.5,
                clock.processedWeatherTick(),clock.sunOffsetTicks(),calendar.seasonTick(clock.processedWeatherTick()),
                sample.rain(),sample.convective()).surfaceCelsius();
        if(entry.kind()==Kind.PUDDLE) {
            if(IceSheetPolicy.freezingRain(IceSheetPolicy.icingEvent(sample.event().kind()),
                    sample.event().intensity(),temperature,exposed)) {
                long growth=IceSheetPolicy.growthTicks(sample.event().intensity());
                batch.put(pos,entry.withKind(Kind.ICE,1)
                        .withTiming(new Timing(Math.addExact(now,growth),-1,now)));
            }
            return;
        }
        if(entry.kind()!=Kind.ICE)return;
        boolean freezing=IceSheetPolicy.freezingRain(IceSheetPolicy.icingEvent(sample.event().kind()),
                sample.event().intensity(),temperature,exposed);
        long growth=IceSheetPolicy.growthTicks(sample.event().intensity());
        var prior=new IceSheetSavedData.Entry(entry.position(),entry.layers(),entry.timing().deadlineTick(),
                entry.timing().warmSinceTick(),entry.timing().lastObservedTick());
        var transition=freezing?IceSheetPolicy.advance(prior,now,true,temperature,growth)
                :thawTransition(generator,clock,calendar,pos,prior,now,temperature,growth,reloaded);
        if(transition.change()==IceSheetPolicy.Change.THAW_TO_PUDDLE) {
            if(!frame.wet(sample,exposed)) {batch.remove(pos,Kind.ICE,entry.host());return;}
            int cell=generator.model().grid.cellAt(pos.getX()+.5,pos.getZ()+.5);
            long dry=RainPuddlePolicy.dryTicks(temperature,Math.hypot(sample.windXMps(),sample.windZMps()),
                    RainPuddleService.wetness(level,cell));
            batch.put(pos,entry.withKind(Kind.PUDDLE,1)
                    .withTiming(puddleTiming(now,dry)));return;
        }
        int layers=WeatherLoggedCoverPolicy.naturalIceTarget(transition.layers(),capacity,true);
        batch.put(pos,entry.withLayers(layers).withTiming(new Timing(
                transition.nextGrowthTick(),transition.warmSinceTick(),transition.lastObservedTick())));
    }

    private static IceSheetPolicy.Transition thawTransition(PlanetChunkGenerator generator,
            WeatherClockService.Advance clock,SeasonCalendar calendar,BlockPos pos,IceSheetSavedData.Entry entry,long now,
            double surfaceCelsius,long growthTicks,boolean reloaded) {
        if(entry.lastObservedTick()>=0&&now>=entry.lastObservedTick()
                &&now-entry.lastObservedTick()<=IceSheetPolicy.MAX_CONTINUITY_GAP_TICKS)
            return IceSheetPolicy.advance(entry,now,false,surfaceCelsius,growthTicks);
        if(entry.lastObservedTick()<0||now<entry.lastObservedTick())
            return IceSheetPolicy.advance(entry,now,false,surfaceCelsius,growthTicks);
        long weatherNow=clock.processedWeatherTick();
        long from=Math.max(0,weatherNow-Math.min(weatherNow,now-entry.lastObservedTick()));
        var model=generator.model();int cell=model.grid.cellAt(pos.getX()+.5,pos.getZ()+.5);
        double elevation=ThermometerReading.elevationAboveClimate(model,cell,pos.getY());
        var warm=WeatherThawExposure.warmIntervals(model,cell,
                elevation,from,weatherNow,calendar);
        return warm.isEmpty()?IceSheetPolicy.advance(entry,now,false,surfaceCelsius,growthTicks)
                :IceSheetPolicy.advanceWarmIntervals(entry,now,weatherNow,warm);
    }

    private static void track(ServerLevel level,BlockPos pos) {track(level,new ChunkPos(pos.getX()>>4,pos.getZ()>>4).pack());}
    private static void track(ServerLevel level,long chunk) {ACTIVE.computeIfAbsent(level,ignored->new LinkedHashSet<>()).add(chunk);}
    private static void untrack(ServerLevel level,long chunk) {
        var active=ACTIVE.get(level);if(active!=null)active.remove(chunk);
        var reloaded=RELOADED.get(level);if(reloaded!=null)reloaded.remove(chunk);
        var cursors=CURSORS.get(level);if(cursors!=null)cursors.remove(chunk);
    }
}
