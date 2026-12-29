package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.WeatherClock;

import org.realisticworldgen.fabric.season.SurfaceAir;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Bounded loaded-view discovery and maintenance for thin natural frost and glaze on native block faces. */
public final class WeatherSurfaceCoatingService {
    static final int MAX_CHANGED_CHUNKS_PER_TICK=4,MAX_BLOCK_PROBES_PER_CHUNK=1024,
            TOP_PROBES_PER_PASS=256,ENVELOPE_PROBES_PER_PASS=256,
            MAX_ENTRY_MAINTENANCE_PER_CHUNK=64,MAX_PENDING_ENTRIES=8192,
            PENDING_CHECKPOINTS_PER_PASS=4,MAX_HISTORY_CELLS=4096;
    private static final Map<ServerLevel,CursorView> CURSORS=new WeakHashMap<>();
    private static final Map<ServerLevel,PendingState> PENDING=new WeakHashMap<>();
    private static final Map<ServerLevel,LinkedHashMap<Integer,Long>> HISTORY_TICKS=new WeakHashMap<>();

    private static final class Cursor {int topColumn,entryIndex;long envelopePass,volumeIndex;}
    static final class PendingState {
        private final LinkedHashMap<Long,LinkedHashMap<Long,WeatherSurfaceCoatingData.Entry>> chunks=new LinkedHashMap<>();
        private int size;
        WeatherSurfaceCoatingData.Entry get(long chunk,long position) {
            var entries=chunks.get(chunk);return entries==null?null:entries.get(position);
        }
        boolean put(long chunk,long position,WeatherSurfaceCoatingData.Entry entry) {
            var entries=chunks.computeIfAbsent(chunk,ignored->new LinkedHashMap<>());
            if(entries.containsKey(position)){entries.put(position,entry);return true;}
            if(size>=MAX_PENDING_ENTRIES){if(entries.isEmpty())chunks.remove(chunk);return false;}
            entries.put(position,entry);size++;return true;
        }
        void remove(long chunk,long position) {
            var entries=chunks.get(chunk);if(entries==null)return;
            if(entries.remove(position)!=null)size--;
            if(entries.isEmpty())chunks.remove(chunk);
        }
        void removeChunk(long chunk) {var removed=chunks.remove(chunk);if(removed!=null)size-=removed.size();}
        int size(){return size;}
    }
    private WeatherSurfaceCoatingService(){}

    public static void register() {
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->forget(level,chunk.getPos().pack()));
        ServerLevelEvents.UNLOAD.register((server,level)->{CURSORS.remove(level);PENDING.remove(level);HISTORY_TICKS.remove(level);});
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"WeatherSurfaceCoatingService",level.getGameTime(),()->tick(level)));
    }

    private static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        List<Long> active=LoadedSnowChunks.activeView(level);var cursors=sync(level,active);if(cursors.isEmpty())return;
        var clock=WeatherClockService.observe(level);
        // The router is the only gate: a level whose precipitation ledger is not answering has no weather to coat.
        if(!RegionalWeatherService.ledgerLevel(level,clock))return;
        var calendar=AtmosphereService.calendar(level,clock);
        int chunks=Math.min(MAX_CHANGED_CHUNKS_PER_TICK,cursors.size());
        for(int count=0;count<chunks;count++) {
            var first=cursors.entrySet().iterator().next();long key=first.getKey();Cursor cursor=first.getValue();
            cursors.remove(key);cursors.put(key,cursor);
            LevelChunk chunk=level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
            if(chunk==null){forget(level,key);continue;}
            process(level,generator,clock,calendar,chunk,cursor);
        }
    }

    private static final RegionalWeatherService.Sample NO_DEPOSITION=new RegionalWeatherService.Sample(
            0,0,0,0,0,org.realisticworldgen.planet.WeatherEventState.clear(0),false);

    // Held frames can describe the sky, but cannot add frost or glaze to a newly
    // surveyed face or the history another chunk will replay. Match ice sheets.
    static RegionalWeatherService.Sample forDeposition(RainPuddleService.RainFrame frame,RegionalWeatherService.Sample sample) {
        return frame.coversTarget()?sample:NO_DEPOSITION;
    }

    private static void process(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                SeasonCalendar calendar,LevelChunk chunk,Cursor cursor) {
        int centerX=chunk.getPos().getMiddleBlockX(),centerZ=chunk.getPos().getMiddleBlockZ();long now=clock.processedWeatherTick();
        var frame=RainPuddleService.rainFrame(level,clock);
        var weather=frame.at(level,generator,centerX+.5,centerZ+.5);
        int cell=generator.model().grid.cellAt(centerX+.5,centerZ+.5);
        // LW-31: the climate plus the atmosphere's surface anomaly at the chunk (0 where the atmosphere does not serve).
        double surfaceC=siteCelsius(SurfaceMicroclimate.sampleAtSeason(generator.model(),centerX+.5,centerZ+.5,now,
                clock.sunOffsetTicks(),calendar.seasonTick(now),weather.rain(),weather.convective()).surfaceCelsius(),
                SurfaceAir.frame(level,generator.model(),cell,clock).anomalyC());
        // Keep thermal maintenance and previously verified exposure on their existing clocks.
        var sample=forDeposition(frame,weather);
        var source=clock.source();
        var history=level.getDataStorage().computeIfAbsent(WeatherSurfaceCoatingHistorySavedData.TYPE);
        recordKnownInterval(level,history,source,cell,now,sample,surfaceC);
        try(var batch=WeatherSurfaceCoatingAccess.maintenanceBatch(level,chunk)) {
            maintain(level,chunk,cursor,batch,history,source,cell,now,sample,surfaceC,calendar);
            var broad=conditions(sample,surfaceC,0x3f);
            var retained=history.retained(source,cell,centerX+.5,centerZ+.5,now,0x3f,
                    WeatherSurfaceCoatingData.Kind.FROST,surfaceC);
            boolean candidateWeather=WeatherSurfaceCoatingPolicy.classify(broad)!=null||hasDeposition(retained);
            if(!candidateWeather){batch.commit();return;}
            int probes=0;
            while(probes<TOP_PROBES_PER_PASS) {
                int local=Math.floorMod(cursor.topColumn++,256);
                int x=chunk.getPos().getMinBlockX()+(local&15),z=chunk.getPos().getMinBlockZ()+(local>>>4);
                int y=topOccupiedY(Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING,local&15,local>>>4));
                visit(level,chunk,new BlockPos(x,y,z),batch,history,source,cell,now,sample,surfaceC,calendar);probes++;
            }
            for(int local=0;local<256&&probes<TOP_PROBES_PER_PASS+ENVELOPE_PROBES_PER_PASS;local++,probes++) {
                int x=chunk.getPos().getMinBlockX()+(local&15),z=chunk.getPos().getMinBlockZ()+(local>>>4);
                int top=topOccupiedY(Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING,local&15,local>>>4));
                int lower=lowestLoadedNeighborHeight(level,x,z,top);
                int y=terrainEnvelopeY(top,lower,cursor.envelopePass);
                visit(level,chunk,new BlockPos(x,y,z),batch,history,source,cell,now,sample,surfaceC,calendar);
            }
            cursor.envelopePass++;
            int emptySections=0;
            while(probes<MAX_BLOCK_PROBES_PER_CHUNK&&emptySections<=chunk.getSections().length) {
                var step=scanStep(256,cursor.volumeIndex,chunk.getHeight());int column=step.column(),depth=step.depth();
                int localX=column&15,localZ=column>>>4;
                int y=chunk.getMaxY()-depth,sectionIndex=chunk.getSectionIndex(y);
                var section=chunk.getSections()[sectionIndex];
                if(section.hasOnlyAir()) {
                    int sectionMinY=chunk.getSectionYFromSectionIndex(sectionIndex)<<4;
                    cursor.volumeIndex+=emptySectionAdvance(column,y,sectionMinY);emptySections++;continue;
                }
                cursor.volumeIndex++;emptySections=0;
                visit(level,chunk,new BlockPos(chunk.getPos().getMinBlockX()+localX,y,
                        chunk.getPos().getMinBlockZ()+localZ),batch,history,source,cell,now,sample,surfaceC,calendar);probes++;
            }
            batch.commit();
        }
    }

    private static void maintain(ServerLevel level,LevelChunk chunk,Cursor cursor,
                                 WeatherSurfaceCoatingAccess.MaintenanceBatch batch,
                                 WeatherSurfaceCoatingHistorySavedData history,WeatherClock.Source source,
                                 int cell,long now,RegionalWeatherService.Sample sample,double surfaceC,SeasonCalendar calendar) {
        var entries=WeatherSurfaceCoatingAccess.entries(chunk);if(entries.isEmpty()){cursor.entryIndex=0;return;}
        int checked=Math.min(MAX_ENTRY_MAINTENANCE_PER_CHUNK,entries.size()),checkpoints=PENDING_CHECKPOINTS_PER_PASS;
        long chunkKey=chunk.getPos().pack();var pending=pending(level);
        for(int n=0;n<checked;n++) {
            var stored=entries.get(Math.floorMod(cursor.entryIndex++,entries.size()));var pos=BlockPos.of(stored.position());
            if(level.getBlockState(pos)!=stored.host()){batch.remove(pos);pending.remove(chunkKey,stored.position());continue;}
            int faces=exposedFaces(level,pos,stored.host());
            var conditions=conditions(sample,surfaceC,faces);
            var cached=pending.get(chunkKey,stored.position());var working=cached==null?stored:cached;
            if(working.host()!=stored.host()||working.kind()!=stored.kind()||working.faceLayers()!=stored.faceLayers())working=stored;
            long from=Math.max(0,working.timing().lastObservedTick());
            var model=generatorModel(level);
            var verified=modeledThaw(history.verified(source,cell,pos.getX()+.5,pos.getZ()+.5,
                    from,now,faces,working.kind(),surfaceC),model,cell,
                    ThermometerReading.elevationAboveClimate(model,cell,pos.getY()),from,calendar);
            var next=replay(working,now,conditions,verified);
            if(next==null){batch.remove(pos);pending.remove(chunkKey,stored.position());continue;}
            boolean geometry=next.kind()!=stored.kind()||next.faceLayers()!=stored.faceLayers();
            boolean checkpoint=!geometry&&checkpoints>0;
            if(!geometry&&!checkpoint&&pending.put(chunkKey,stored.position(),next))continue;
            batch.put(pos,next);pending.remove(chunkKey,stored.position());if(checkpoint)checkpoints--;
        }
    }

    private static void visit(ServerLevel level,LevelChunk owner,BlockPos pos,
                              WeatherSurfaceCoatingAccess.MaintenanceBatch batch,
                              WeatherSurfaceCoatingHistorySavedData history,WeatherClock.Source source,
                              int cell,long now,RegionalWeatherService.Sample sample,double surfaceC,SeasonCalendar calendar) {
        if(pos.getY()<owner.getMinY()||pos.getY()>owner.getMaxY()||(pos.getX()>>4)!=owner.getPos().x()
                ||(pos.getZ()>>4)!=owner.getPos().z()||batch.get(pos)!=null)return;
        BlockState host=level.getBlockState(pos);int faces=exposedFaces(level,pos,host);if(faces==0)return;
        var conditions=conditions(sample,surfaceC,faces);var kind=WeatherSurfaceCoatingPolicy.classify(conditions);
        long from=Math.max(0,now-WeatherSurfaceCoatingHistorySavedData.RETENTION_TICKS);
        var model=generatorModel(level);
        var retainedRaw=history.retained(source,cell,pos.getX()+.5,pos.getZ()+.5,now,faces,
                kind==null?WeatherSurfaceCoatingData.Kind.FROST:kind,surfaceC);
        var window=firstDepositionWindow(retainedRaw,from);
        if(window==null) {
            var fresh=kind==null?null:initial(pos,host,kind,faces,conditions,now);
            if(fresh!=null)batch.put(pos,fresh);
            return;
        }
        var retained=modeledThaw(window.history(),model,cell,
                ThermometerReading.elevationAboveClimate(model,cell,pos.getY()),window.from(),calendar);
        WeatherSurfaceCoatingData.Entry next=replayNew(pos,host,conditions,retained);
        if(next==null&&kind!=null)next=initial(pos,host,kind,faces,conditions,now);
        if(next!=null)batch.put(pos,next);
    }

    static int exposedFaces(ServerLevel level,BlockPos pos,BlockState host) {
        return WeatherSurfaceCoatingExposure.mask(level,pos,host,
                probe->level.getChunkSource().getChunkNow(probe.getX()>>4,probe.getZ()>>4)!=null,level::canSeeSky);
    }

    /** Pure scan-order seam used to prove top-first coverage and the complete vertical rotation. */
    static ScanStep scanStep(int topCursor,long volumeCursor,int worldHeight) {
        if(topCursor<0||topCursor>256||volumeCursor<0||worldHeight<1)
            throw new IllegalArgumentException("invalid coating scan cursor");
        if(topCursor<256)return new ScanStep(true,topCursor,0);
        int index=(int)Math.floorMod(volumeCursor,256L*worldHeight);
        return new ScanStep(false,index&255,index>>>8);
    }
    record ScanStep(boolean top,int column,int depth){}
    /** ChunkAccess.getHeight already converts the heightmap's first-available value to its occupied Y. */
    static int topOccupiedY(int chunkHeight){return chunkHeight;}
    static int terrainEnvelopeY(int top,int lowestNeighbor,long pass) {
        int span=Math.max(1,top-lowestNeighbor);return top-(int)Math.floorMod(pass,span);
    }
    static long emptySectionAdvance(int column,int y,int sectionMinY) {
        if(column<0||column>255||y<sectionMinY||y-sectionMinY>15)
            throw new IllegalArgumentException("invalid empty section cursor");
        return (long)(y-sectionMinY+1)*256-column;
    }
    private static int lowestLoadedNeighborHeight(ServerLevel level,int x,int z,int fallback) {
        int lowest=fallback;
        for(var direction:Direction.Plane.HORIZONTAL) {
            int sampleX=x+direction.getStepX(),sampleZ=z+direction.getStepZ();
            var neighbor=level.getChunkSource().getChunkNow(sampleX>>4,sampleZ>>4);if(neighbor==null)continue;
            lowest=Math.min(lowest,topOccupiedY(Heights.top(neighbor,Heightmap.Types.MOTION_BLOCKING,sampleX&15,sampleZ&15)));
        }
        return lowest;
    }

    /** The coating temperature of a chunk: the climate plus the atmosphere's surface anomaly (LW-31); the climate itself for 0. */
    static double siteCelsius(double climateCelsius,double anomalyC) {
        return org.realisticworldgen.planet.SurfaceTemperatureAnomaly.withAnomaly(climateCelsius,anomalyC);
    }

    private static WeatherSurfaceCoatingPolicy.Conditions conditions(RegionalWeatherService.Sample sample,double surfaceC,int faces) {
        return new WeatherSurfaceCoatingPolicy.Conditions(sample.event().kind(),sample.event().intensity(),surfaceC,
                sample.windXMps(),sample.windZMps(),faces);
    }

    private static void recordKnownInterval(ServerLevel level,WeatherSurfaceCoatingHistorySavedData history,
                                            WeatherClock.Source source,int cell,long now,
                                            RegionalWeatherService.Sample sample,double surfaceC) {
        var ticks=HISTORY_TICKS.computeIfAbsent(level,ignored->new LinkedHashMap<>());
        long prior=advanceHistoryTick(ticks,cell,now);
        if(prior==now)return;
        if(prior>=0&&now>prior&&now-prior<=LocalWeatherPackets.SEND_TICKS)
            history.recordNatural(source,cell,prior,now,conditions(sample,surfaceC,0x3f));
    }
    static long advanceHistoryTick(LinkedHashMap<Integer,Long> ticks,int cell,long now) {
        Long prior=ticks.remove(cell);
        if(prior==null&&ticks.size()>=MAX_HISTORY_CELLS)ticks.remove(ticks.entrySet().iterator().next().getKey());
        ticks.put(cell,now);return prior==null?-1:prior;
    }

    /** LoadedSnowChunks publishes immutable, signed-key-sorted snapshots. The processing queue
     *  rotates independently. Keep survivors in that order and append arrivals in snapshot order. */
    static final class CursorView {
        private List<Long> snapshot=List.of();
        private final LinkedHashMap<Long,Cursor> cursors=new LinkedHashMap<>();
        private final HashSet<Long> forgotten=new HashSet<>();

        LinkedHashMap<Long,Cursor> sync(List<Long> active,PendingState pending) {
            // Unload and a failed getChunkNow both forget immediately. Even an identical
            // snapshot must re-admit such a key with a fresh cursor if it is visible again.
            if(snapshot==active&&forgotten.isEmpty())return cursors;
            int old=0;
            for(Long key:active) {
                while(old<snapshot.size()&&snapshot.get(old)<key)drop(snapshot.get(old++),pending);
                if(old<snapshot.size()&&snapshot.get(old).equals(key)) {
                    old++;
                    if(forgotten.isEmpty()||!forgotten.contains(key))continue;
                }
                cursors.put(key,new Cursor());
            }
            while(old<snapshot.size())drop(snapshot.get(old++),pending);
            forgotten.clear();
            snapshot=active;
            return cursors;
        }

        void forget(long key,PendingState pending) {
            if(drop(key,pending))forgotten.add(key);
        }

        private boolean drop(Long key,PendingState pending) {
            if(pending!=null)pending.removeChunk(key);
            return cursors.remove(key)!=null;
        }
    }

    private static LinkedHashMap<Long,Cursor> sync(ServerLevel level,List<Long> active) {
        return CURSORS.computeIfAbsent(level,ignored->new CursorView()).sync(active,PENDING.get(level));
    }
    private static PendingState pending(ServerLevel level) {return PENDING.computeIfAbsent(level,ignored->new PendingState());}
    private static void forget(ServerLevel level,long key) {
        var view=CURSORS.get(level);if(view!=null)view.forget(key,PENDING.get(level));
    }

    private static boolean hasDeposition(WeatherSurfaceCoatingHistorySavedData.Historical history) {
        return history.steps().stream().anyMatch(step->!step.interval().exposure().isEmpty());
    }

    /** Never-owned hosts have no coating to thaw before their first retained deposition. */
    static ReplayWindow firstDepositionWindow(WeatherSurfaceCoatingHistorySavedData.Historical history,long from) {
        if(history==null||from<0)throw new IllegalArgumentException("invalid coating replay window");
        long cursor=from;
        for(int index=0;index<history.steps().size();index++) {
            var step=history.steps().get(index);
            if(!step.interval().exposure().isEmpty())return new ReplayWindow(
                    new WeatherSurfaceCoatingHistorySavedData.Historical(
                            history.steps().subList(index,history.steps().size()),history.latestTick(),history.complete()),cursor);
            cursor=step.endTick();
        }
        return null;
    }
    record ReplayWindow(WeatherSurfaceCoatingHistorySavedData.Historical history,long from) {}

    private static org.realisticworldgen.planet.PlanetModel generatorModel(ServerLevel level) {
        return ((PlanetChunkGenerator)level.getChunkSource().getGenerator()).model();
    }

    static WeatherSurfaceCoatingHistorySavedData.Historical modeledThaw(
            WeatherSurfaceCoatingHistorySavedData.Historical history,
            org.realisticworldgen.planet.PlanetModel model,int cell,double elevation,long from,SeasonCalendar calendar) {
        if(history==null||model==null||from<0)throw new IllegalArgumentException("invalid coating thaw history");
        var steps=new java.util.ArrayList<WeatherSurfaceCoatingHistorySavedData.Step>(history.steps().size());
        long cursor=from;
        for(var step:history.steps()) {
            var interval=step.interval();
            if(!step.thermalKnown()&&interval.exposure().isEmpty()) {
                long segment=cursor;
                for(var warm:WeatherThawExposure.warmIntervals(model,cell,elevation,cursor,step.endTick(),calendar)) {
                    if(warm.fromInclusive()>segment)steps.add(new WeatherSurfaceCoatingHistorySavedData.Step(
                            warm.fromInclusive(),interval,true));
                    steps.add(new WeatherSurfaceCoatingHistorySavedData.Step(warm.toExclusive(),
                            new WeatherSurfaceCoatingPolicy.VerifiedInterval(true,interval.exposure(),
                                    warm.toExclusive()-warm.fromInclusive()),true));
                    segment=warm.toExclusive();
                }
                if(segment<step.endTick())steps.add(new WeatherSurfaceCoatingHistorySavedData.Step(
                        step.endTick(),interval,true));
                cursor=step.endTick();continue;
            }
            steps.add(new WeatherSurfaceCoatingHistorySavedData.Step(step.endTick(),interval,true));cursor=step.endTick();
        }
        return new WeatherSurfaceCoatingHistorySavedData.Historical(steps,history.latestTick(),history.complete());
    }
    static WeatherSurfaceCoatingData.Entry replay(WeatherSurfaceCoatingData.Entry start,long now,
            WeatherSurfaceCoatingPolicy.Conditions current,WeatherSurfaceCoatingHistorySavedData.Historical history) {
        var value=start;long position=start.position();BlockState host=start.host();
        if(history.complete())for(var step:history.steps()) {
            if(value==null) {
                var exposure=step.interval().exposure();if(exposure.isEmpty())continue;
                int faces=0;for(var face:Direction.values())if(exposure.units(face)>0)
                    faces=WeatherSurfaceCoatingData.setLayers(faces,face,1);
                if(faces==0)continue;
                value=new WeatherSurfaceCoatingData.Entry(position,host,exposure.kind(),faces,
                        new WeatherSurfaceCoatingData.Timing(Math.max(0,step.endTick()-1),-1,0));
            }
            var neutral=new WeatherSurfaceCoatingPolicy.Conditions(org.realisticworldgen.planet.WeatherEventState.Kind.CLEAR,
                    0,current.surfaceCelsius(),0,0,current.exposedFaces());
            var change=WeatherSurfaceCoatingPolicy.advance(value,step.endTick(),neutral,step.interval());
            if(change.removed()){value=null;continue;}
            value=new WeatherSurfaceCoatingData.Entry(value.position(),value.host(),change.kind(),change.faceLayers(),change.timing());
        }
        if(value==null)return null;
        if(!history.complete()) {
            var change=WeatherSurfaceCoatingPolicy.advance(value,now,current,
                    WeatherSurfaceCoatingPolicy.VerifiedInterval.unavailable(value.kind()));
            if(change.removed())return null;
            value=new WeatherSurfaceCoatingData.Entry(value.position(),value.host(),change.kind(),change.faceLayers(),change.timing());
        }
        return value;
    }
    static WeatherSurfaceCoatingData.Entry replayNew(BlockPos pos,BlockState host,
            WeatherSurfaceCoatingPolicy.Conditions current,WeatherSurfaceCoatingHistorySavedData.Historical history) {
        if(!history.complete())return null;WeatherSurfaceCoatingData.Entry value=null;
        for(var step:history.steps()) {
            var exposure=step.interval().exposure();
            if(value==null&&!exposure.isEmpty()) {
                int faces=0;for(var face:Direction.values())if(exposure.units(face)>0)
                    faces=WeatherSurfaceCoatingData.setLayers(faces,face,1);
                if(faces!=0)value=new WeatherSurfaceCoatingData.Entry(pos.asLong(),host,exposure.kind(),faces,
                        new WeatherSurfaceCoatingData.Timing(Math.max(0,step.endTick()-1),-1,0));
            }
            if(value!=null) {
                var neutral=new WeatherSurfaceCoatingPolicy.Conditions(org.realisticworldgen.planet.WeatherEventState.Kind.CLEAR,
                        0,current.surfaceCelsius(),0,0,current.exposedFaces());
                var transition=WeatherSurfaceCoatingPolicy.advance(value,step.endTick(),neutral,step.interval());
                if(transition.removed())value=null;else value=new WeatherSurfaceCoatingData.Entry(pos.asLong(),host,
                        transition.kind(),transition.faceLayers(),transition.timing());
            }
        }
        return value;
    }
    private static WeatherSurfaceCoatingData.Entry initial(BlockPos pos,BlockState host,WeatherSurfaceCoatingData.Kind kind,
            int faces,WeatherSurfaceCoatingPolicy.Conditions conditions,long now) {
        int packed=0;for(var face:Direction.values())if((faces&(1<<face.get3DDataValue()))!=0
                &&WeatherSurfaceCoatingPolicy.faceWeight(kind,face,conditions.windXMps(),conditions.windZMps())>0)
            packed=WeatherSurfaceCoatingData.setLayers(packed,face,1);
        return packed==0?null:new WeatherSurfaceCoatingData.Entry(pos.asLong(),host,kind,packed,
                new WeatherSurfaceCoatingData.Timing(now,-1,0));
    }
}
