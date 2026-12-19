package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Icicles;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.WeatherEventState;

import org.realisticworldgen.fabric.season.SurfaceAir;
import org.realisticworldgen.planet.SurfaceTemperatureAnomaly;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;

/** Bounded loaded-view growth and warmth-driven melt for ledger-owned weather icicles. */
public final class WeatherIcicleService {
    /** Matches the existing coating scanner's 4,096 worst-case host probes, but only while freezing moisture exists. */
    public static final int CHUNKS_PER_TICK=8,PROBES_PER_CHUNK=512,MAINTENANCE_PER_CHUNK=32;
    private static final Map<ServerLevel,LinkedHashMap<Long,Cursor>> CURSORS=new WeakHashMap<>();
    private static final class Cursor {long scan;int ownedIndex;}
    private WeatherIcicleService() {}

    /** Register after LoadedSnowChunks and the regional weather clock services. */
    public static void register() {
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->forget(level,chunk.getPos().pack()));
        ServerLevelEvents.UNLOAD.register((server,level)->CURSORS.remove(level));
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"WeatherIcicleService",level.getGameTime(),()->tick(level)));
    }

    private static void tick(ServerLevel level) {
        if(level.players().isEmpty()||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        List<Long> active=LoadedSnowChunks.activeView(level);var cursors=sync(level,active);if(cursors.isEmpty())return;
        var clock=WeatherClockService.observe(level);
        // The router is the only gate: a level whose precipitation ledger is not answering has no weather to freeze.
        if(!RegionalWeatherService.ledgerLevel(level,clock))return;
        var source=clock.source();
        var data=level.getDataStorage().computeIfAbsent(WeatherIcicleSavedData.TYPE);
        int count=Math.min(CHUNKS_PER_TICK,cursors.size());
        for(int n=0;n<count;n++) {
            var first=cursors.entrySet().iterator().next();long key=first.getKey();Cursor cursor=first.getValue();
            cursors.remove(key);cursors.put(key,cursor);
            var chunk=level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
            if(chunk==null){forget(level,key);continue;}
            process(level,generator,clock,source,data,chunk,cursor);
        }
    }

    private static void process(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                WeatherClock.Source source,WeatherIcicleSavedData data,LevelChunk chunk,Cursor cursor) {
        int centerX=chunk.getPos().getMiddleBlockX(),centerZ=chunk.getPos().getMiddleBlockZ();
        var sample=RegionalWeatherService.at(level,generator.model(),clock,null,centerX+.5,centerZ+.5);
        // LW-31: the climate plus the atmosphere's surface anomaly at the chunk (0 where the atmosphere does not serve).
        double baseC=siteCelsius(SurfaceMicroclimate.sampleWithSunOffset(generator.model(),centerX+.5,centerZ+.5,
                clock.processedWeatherTick(),clock.sunOffsetTicks(),sample.rain(),sample.convective()).surfaceCelsius(),
                SurfaceAir.frame(level,generator.model(),generator.model().grid.cellAt(centerX+.5,centerZ+.5),clock).anomalyC());
        maintain(level,generator.model(),clock.processedWeatherTick(),source,sample,baseC,data,chunk,cursor);
        if(!depositionEvent(sample.event()))return;
        for(int probe=0;probe<PROBES_PER_CHUNK;probe++) {
            BlockPos host=probe<256?topLipPosition(chunk,probe):scanPosition(chunk,cursor.scan++);if(host==null)continue;
            BlockPos root=host.below();if(data.get(root.asLong())!=null)continue;
            BlockState hostState=level.getBlockState(host);
            if(!candidate(level,host,hostState)||!WeatherIciclePolicy.admitted(root.asLong(),sample.event().intensity()))continue;
            int cell=generator.model().grid.cellAt(root.getX()+.5,root.getZ()+.5);
            double temperature=temperature(generator.model(),cell,host.getY(),baseC);
            var conditions=conditions(sample,temperature,true);
            if(!WeatherIciclePolicy.depositing(conditions))continue;
            long now=clock.processedWeatherTick(),next=Math.addExact(now,WeatherIciclePolicy.growthTicks(conditions.intensity()));
            var entry=new WeatherIcicleSavedData.Entry(root.asLong(),hostState,source,1,next,now,0,temperature);
            if(!data.put(entry))continue;
            if(!level.setBlock(root,WorldgenContent.ICICLE.segment(Direction.DOWN,IcicleBlock.thickness(0,1)),Block.UPDATE_ALL))
                data.forget(root.asLong());
        }
    }

    private static void maintain(ServerLevel level,PlanetModel model,long now,WeatherClock.Source source,
                                 RegionalWeatherService.Sample sample,double baseC,WeatherIcicleSavedData data,
                                 LevelChunk chunk,Cursor cursor) {
        var entries=data.inChunk(chunk.getPos().x(),chunk.getPos().z());if(entries.isEmpty()){cursor.ownedIndex=0;return;}
        int count=Math.min(MAINTENANCE_PER_CHUNK,entries.size());
        for(int n=0;n<count;n++) {
            var entry=entries.get(Math.floorMod(cursor.ownedIndex++,entries.size()));var root=BlockPos.of(entry.root());
            if(!entry.source().equals(source)||!matches(level,root,entry)) {
                cleanupOwnedSegments(entry,packed->level.getBlockState(BlockPos.of(packed)),
                        packed->level.removeBlock(BlockPos.of(packed),false));
                data.forget(entry.root());continue;
            }
            boolean exposed=exposedEave(level,root.above());int cell=model.grid.cellAt(root.getX()+.5,root.getZ()+.5);
            double temperature=temperature(model,cell,root.getY()+1,baseC);
            var current=conditions(sample,temperature,exposed);
            long elapsed=now-entry.lastObservedTick();
            WeatherThawExposure.Exposure thaw=elapsed==0?WeatherThawExposure.Exposure.NONE
                    :elapsed<=WeatherIciclePolicy.MAX_OBSERVED_THERMAL_GAP_TICKS
                    ?WeatherIciclePolicy.observedExposure(entry.lastSurfaceCelsius(),temperature,elapsed)
                    :WeatherThawExposure.between(model,cell,root.getY()+1-model.height(cell),
                    entry.lastObservedTick(),now);
            var transition=WeatherIciclePolicy.advance(entry.policyState(),now,current,thaw);
            if(transition.change()==WeatherIciclePolicy.Change.GROW) {
                if(canGrow(level,root,entry.length())&&writeLength(level,root,entry.length(),transition.length()))
                    data.put(entry.transition(transition,temperature));
                else data.put(new WeatherIcicleSavedData.Entry(entry.root(),entry.host(),entry.source(),entry.length(),
                        Math.addExact(now,WeatherIciclePolicy.growthTicks(current.intensity())),now,
                        transition.meltDegreeTicks(),temperature));
            } else if(transition.change()==WeatherIciclePolicy.Change.MELT
                    ||transition.change()==WeatherIciclePolicy.Change.REMOVE) {
                if(writeLength(level,root,entry.length(),transition.length())) {
                    if(transition.removed())data.forget(entry.root());else data.put(entry.transition(transition,temperature));
                }
            } else data.put(entry.transition(transition,temperature));
        }
    }

    private static WeatherIciclePolicy.Conditions conditions(RegionalWeatherService.Sample sample,double temperature,
                                                              boolean exposed) {
        return new WeatherIciclePolicy.Conditions(sample.event().kind(),sample.event().intensity(),temperature,exposed);
    }
    static boolean depositionEvent(WeatherEventState event) {
        if(event==null||event.intensity()<WeatherIciclePolicy.MIN_INTENSITY)return false;
        return switch(event.kind()) {case SNOW,BLIZZARD,THUNDERSNOW,FREEZING_RAIN -> true;default -> false;};
    }
    /** The base temperature of a chunk: the climate plus the atmosphere's surface anomaly (LW-31); the climate itself for 0. */
    static double siteCelsius(double climateCelsius,double anomalyC) {
        return SurfaceTemperatureAnomaly.withAnomaly(climateCelsius,anomalyC);
    }
    private static double temperature(PlanetModel model,int cell,int y,double baseC) {
        double elevation=y-model.height(cell);
        return baseC-elevation*PlanetModel.LAPSE_PER_METRE*SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
    }

    /** Direct top-lip probe. ChunkAccess#getHeight already returns the occupied block Y in 26.3. */
    static BlockPos topLipPosition(LevelChunk chunk,int sequence) {
        if(chunk==null||sequence<0||sequence>255)throw new IllegalArgumentException("invalid top-lip scan");
        int local=LoadedSnowChunkScheduler.permutedLocalIndex(chunk.getPos().pack(),0,sequence);
        int x=local&15,z=local>>>4,y=topOccupiedY(Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z));
        if(y<=chunk.getMinY()+1||y>chunk.getMaxY())return null;
        return new BlockPos(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z);
    }

    /** One complete 256-column pass visits a different depth per column; 48 passes cover the full eave reach. */
    static BlockPos scanPosition(LevelChunk chunk,long scan) {
        if(chunk==null||scan<0)throw new IllegalArgumentException("invalid icicle scan");
        long pass=scan>>>8;int sequence=(int)scan&255;
        int local=LoadedSnowChunkScheduler.permutedLocalIndex(chunk.getPos().pack(),0,sequence);
        int x=local&15,z=local>>>4,top=topOccupiedY(Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z));
        int depth=depthFor(chunk.getPos().pack(),local,pass);
        int y=top-depth;if(y<=chunk.getMinY()+1||y>chunk.getMaxY())return null;
        return new BlockPos(chunk.getPos().getMinBlockX()+x,y,chunk.getPos().getMinBlockZ()+z);
    }
    static int topOccupiedY(int chunkHeight){return chunkHeight;}
    static int depthFor(long chunkKey,int local,long pass) {
        if(local<0||local>255||pass<0)throw new IllegalArgumentException("invalid icicle depth query");
        return (int)Math.floorMod(pass+(long)depthSalt(chunkKey,local),(long)Icicles.REACH);
    }
    private static int depthSalt(long chunkKey,int local) {
        long value=chunkKey^local*0x9e3779b97f4a7c15L;value^=value>>>33;value*=0xff51afd7ed558ccdL;
        return (int)(value^(value>>>33));
    }

    private static boolean candidate(ServerLevel level,BlockPos host,BlockState state) {
        BlockPos root=host.below();return !state.isAir()&&state.getFluidState().isEmpty()
                &&state.isFaceSturdy(level,host,Direction.DOWN)&&level.getBlockState(root).isAir()
                &&level.getBlockState(root.below()).isAir()&&exposedEave(level,host);
    }
    static boolean exposedEave(ServerLevel level,BlockPos host) {
        BlockPos root=host.below();
        for(var side:Direction.Plane.HORIZONTAL) {
            BlockPos lip=host.relative(side),outside=root.relative(side);
            if(level.getChunkSource().getChunkNow(outside.getX()>>4,outside.getZ()>>4)!=null
                    &&level.getBlockState(lip).isAir()&&level.getBlockState(outside).isAir()&&level.canSeeSky(outside))return true;
        }
        return false;
    }

    static boolean matches(ServerLevel level,BlockPos root,WeatherIcicleSavedData.Entry entry) {
        if(level.getBlockState(root.above())!=entry.host())return false;
        for(int index=0;index<entry.length();index++)if(level.getBlockState(root.below(index))
                !=WorldgenContent.ICICLE.segment(Direction.DOWN,IcicleBlock.thickness(index,entry.length())))return false;
        return !level.getBlockState(root.below(entry.length())).is(WorldgenContent.ICICLE);
    }

    /**
     * Retires only states that still exactly match this ledger entry. A lamp-melted or player-edited segment is left
     * untouched, while every unchanged remnant of the formerly owned chain is removed instead of becoming permanent.
     */
    static int cleanupOwnedSegments(WeatherIcicleSavedData.Entry entry,LongFunction<BlockState> stateAt,
                                    LongConsumer removeAt) {
        if(entry==null||stateAt==null||removeAt==null)throw new IllegalArgumentException("invalid icicle cleanup");
        long[] exact=new long[entry.length()];int count=0;BlockPos root=BlockPos.of(entry.root());
        for(int index=entry.length()-1;index>=0;index--) {
            BlockPos pos=root.below(index);BlockState expected=WorldgenContent.ICICLE.segment(Direction.DOWN,
                    IcicleBlock.thickness(index,entry.length()));
            if(stateAt.apply(pos.asLong())==expected)exact[count++]=pos.asLong();
        }
        for(int index=0;index<count;index++)removeAt.accept(exact[index]);
        return count;
    }
    private static boolean canGrow(ServerLevel level,BlockPos root,int length) {
        return length<Icicles.LONGEST&&level.getBlockState(root.below(length)).isAir()
                &&level.getBlockState(root.below(length+1)).isAir();
    }
    static boolean writeLength(ServerLevel level,BlockPos root,int oldLength,int newLength) {
        if(oldLength<1||oldLength>Icicles.LONGEST||newLength<0||newLength>Icicles.LONGEST
                ||newLength>oldLength+1)
            throw new IllegalArgumentException("invalid icicle length transition");
        if(newLength>oldLength&&!canGrow(level,root,oldLength))return false;
        for(int index=oldLength-1;index>=newLength;index--)level.removeBlock(root.below(index),false);
        for(int index=0;index<newLength;index++) {
            BlockState target=WorldgenContent.ICICLE.segment(Direction.DOWN,IcicleBlock.thickness(index,newLength));
            BlockPos pos=root.below(index);if(level.getBlockState(pos)==target)continue;
            if(!level.setBlock(pos,target,Block.UPDATE_ALL))return false;
        }
        return true;
    }

    private static LinkedHashMap<Long,Cursor> sync(ServerLevel level,List<Long> active) {
        var cursors=CURSORS.computeIfAbsent(level,ignored->new LinkedHashMap<>());Set<Long> retained=new HashSet<>(active);
        cursors.keySet().removeIf(key->!retained.contains(key));for(long key:active)cursors.putIfAbsent(key,new Cursor());return cursors;
    }
    private static void forget(ServerLevel level,long chunk) {var cursors=CURSORS.get(level);if(cursors!=null)cursors.remove(chunk);}
}
