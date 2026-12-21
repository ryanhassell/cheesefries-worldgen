package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.fabric.season.SurfaceAir;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongPredicate;

/** Bounded loaded-world owner for shallow rain puddles; registration supplies the dedicated puddle block. */
public final class RainPuddleService {
    public static final int INTERVAL_TICKS=20,ATTEMPTS_PER_PLAYER=6,MAX_MAINTENANCE=32,RADIUS=12;
    /** Gaps longer than this (one minute) use the diurnal-mean sun, not the instant one. */
    static final long MEAN_SUN_GAP_TICKS=1_200;
    private static final Map<ServerLevel,Long> CURSORS=new WeakHashMap<>();
    private static final Map<ServerLevel,LinkedHashSet<Long>> CLEANUP=new WeakHashMap<>();
    private static Block puddle;
    private RainPuddleService() {}

    public static void register(Block registeredPuddle) {
        if(registeredPuddle==null)throw new IllegalArgumentException("rain puddle block required");
        if(puddle!=null&&puddle!=registeredPuddle)throw new IllegalStateException("rain puddle service already registered");
        puddle=registeredPuddle;
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"RainPuddleService",level.getGameTime(),()->{cleanupOne(level);tick(level);}));
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator&&contains(chunk.getSections(),puddle))
                enqueue(level,chunk.getPos().pack());
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{var queue=CLEANUP.get(level);if(queue!=null)queue.remove(chunk.getPos().pack());});
        ServerLevelEvents.UNLOAD.register((server,level)->{CLEANUP.remove(level);CURSORS.remove(level);});
    }

    // A healthy worker can still be catching up after sleep or a pause. The
    // sampler holds the nearest frame outside its time range. That held storm
    // cannot supply new water, even if the worker has already reported RUNNING.
    record RainFrame(AtmosphereService.AtmosphereSnapshot snapshot,AtmosphereWeatherAdapter.FramePair pair) {
        RainFrame(AtmosphereService.AtmosphereSnapshot snapshot,long target) {
            this(snapshot,AtmosphereWeatherAdapter.framesAt(snapshot,target));
        }

        boolean coversTarget() {return pair!=null&&!pair.held();}

        boolean raining(RegionalWeatherService.Sample sample) {
            return coversTarget()&&liveRain(sample,snapshot);
        }

        RegionalWeatherService.Sample at(ServerLevel level,PlanetChunkGenerator generator,double x,double z) {
            return AtmosphereWeatherAdapter.at(level,generator.model(),snapshot,pair,x,z);
        }
    }

    static RainFrame rainFrame(ServerLevel level,WeatherClockService.Advance clock) {
        return new RainFrame(AtmosphereService.snapshot(level),clock.targetWeatherTick());
    }

    static void tick(ServerLevel level) {
        if(puddle==null||level.getGameTime()%INTERVAL_TICKS!=11
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var clock=WeatherClockService.observe(level);
        // A ledger gap cannot answer weather. Stale rain is filtered separately so drying can continue.
        if(!RegionalWeatherService.ledgerLevel(level,clock))return;
        long now=level.getGameTime();
        var data=level.getDataStorage().computeIfAbsent(RainPuddleSavedData.TYPE);
        var frame=rainFrame(level,clock);
        maintain(level,generator,data,clock,frame,now);
        if(!frame.coversTarget())return;
        for(var player:level.players()) {
            if(player.isRemoved()||!player.isAlive()||player.isSpectator())continue;
            var sample=frame.at(level,generator,player.getX(),player.getZ());
            if(!frame.raining(sample))continue;
            for(int attempt=0;attempt<ATTEMPTS_PER_PLAYER;attempt++) {
                // Two three-block, edge-connected patches. Each member is still independently rejected by terrain,
                // roof and loaded-chunk checks, so a patch conforms to the ground instead of becoming a sheet.
                int patch=attempt/3,member=attempt%3;
                long hash=Noise.mix(player.getUUID().getMostSignificantBits()^player.getUUID().getLeastSignificantBits()
                        ^now*31^patch*0x9e3779b97f4a7c15L);
                int[] offset=patchOffset(hash,member);int dx=offset[0],dz=offset[1];
                tryWet(level,generator,data,clock,frame,player.blockPosition().getX()+dx,player.blockPosition().getZ()+dz,now);
            }
        }
    }

    private static void tryWet(ServerLevel level,PlanetChunkGenerator generator,RainPuddleSavedData data,
                               WeatherClockService.Advance clock,RainFrame frame,int x,int z,long now) {
        if(!level.hasChunk(x>>4,z>>4))return;
        int y=Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);var pos=new BlockPos(x,y,z);
        if(!level.hasChunkAt(pos))return;
        var observed=level.getBlockState(pos);boolean open=observed.isAir();
        var vegetation=open?null:PuddleloggedVegetationBlock.capture(level,pos);
        if(vegetation==null) {
            BlockPos partial=WeatherLoggedCoverService.partialHost(level,pos,WeatherLoggedCoverData.Kind.PUDDLE);
            if(partial!=null) {
                if(!level.canSeeSky(partial.above()))return;
                var sample=frame.at(level,generator,x+.5,z+.5);
                if(!frame.raining(sample))return;
                int cell=generator.model().grid.cellAt(x+.5,z+.5);double wetness=wetness(level,cell);
                long dry=RainPuddlePolicy.dryTicks(temperature(generator,cell,clock.processedWeatherTick()),
                        Math.hypot(sample.windXMps(),sample.windZMps()),wetness);
                WeatherLoggedCoverService.placeNatural(level,partial,WeatherLoggedCoverData.Kind.PUDDLE,1,
                        WeatherLoggedCoverService.puddleTiming(now,dry));return;
            }
        }
        if(!open&&vegetation==null)return;
        BlockPos skyProbe=open?pos.above():vegetation.lowerPos().above(vegetation.upper().isPresent()?2:1);
        if(!level.canSeeSky(skyProbe))return;
        var ground=pos.below();if(open&&!level.getBlockState(ground).isFaceSturdy(level,ground,Direction.UP))return;
        var sample=frame.at(level,generator,x+.5,z+.5);
        if(!frame.raining(sample))return;
        BlockPos anchor=open?pos:vegetation.lowerPos();long key=anchor.asLong();
        // An existing owner is brought up to date (evaporation and rain) by the maintenance pass; only a new puddle forms here.
        if(data.get(key)!=null||!data.set(key,RainPuddlePolicy.FORM_MM,now))return;
        boolean placed=open?level.setBlock(pos,puddle.defaultBlockState(),Block.UPDATE_CLIENTS)
                :PuddleloggedVegetationBlock.place(level,vegetation,Block.UPDATE_CLIENTS);
        if(!placed)data.forget(key);
    }

    private static void maintain(ServerLevel level,PlanetChunkGenerator generator,RainPuddleSavedData data,
                                 WeatherClockService.Advance clock,RainFrame frame,long now) {
        retireExpiredUnloaded(data,now,packed->level.hasChunkAt(BlockPos.of(packed)));
        var snapshot=data.entries();var positions=new ArrayList<>(snapshot.keySet());if(positions.isEmpty())return;
        long cursor=CURSORS.getOrDefault(level,Long.MIN_VALUE);int start=0;
        while(start<positions.size()&&positions.get(start)<=cursor)start++;
        int checked=0;
        while(checked<MAX_MAINTENANCE&&checked<positions.size()) {
            long packed=positions.get((start+checked)%positions.size());var entry=snapshot.get(packed);var pos=BlockPos.of(packed);
            if(level.hasChunkAt(pos)) {
                var state=level.getBlockState(pos);
                if(!owned(state))data.forget(packed);
                else {
                    double depth=depthNow(level,generator,clock,frame,pos,state,entry,now);
                    if(depth<RainPuddlePolicy.GONE_MM) {
                        if(retire(level,pos))data.forget(packed);
                    } else data.set(packed,depth,now);
                }
            }
            cursor=packed;checked++;
        }
        CURSORS.put(level,cursor);
    }

    /** The air, wind, sun and humidity a puddle sees at one visit (SEASONS.md 3.7 inputs). */
    record Environment(double airC,double windMps,double sun,double humidity) {}

    /**
     * Reads the evaporation inputs at a puddle: the instant {@link SurfaceAir} (SN-12), the microclimate wind and wetness
     * (humidity), and the sun, which is zero under a roof and the diurnal mean over a gap too long for the instant sun.
     */
    static Environment environment(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                   BlockPos pos,RegionalWeatherService.Sample sample,boolean exposed,long gapTicks) {
        var model=generator.model();
        var micro=SurfaceMicroclimate.sampleWithSunOffset(model,pos.getX()+.5,pos.getZ()+.5,clock.processedWeatherTick(),
                clock.sunOffsetTicks(),sample.rain(),sample.convective());
        double sun=!exposed?0:gapTicks>MEAN_SUN_GAP_TICKS?RainPuddlePolicy.meanSun(micro.skyView(),sample.rain())
                :Math.clamp(micro.shortwaveWattsPerSquareMetre()/850,0,1);
        return new Environment(SurfaceAir.celsius(level,pos,model,clock),micro.windMetresPerSecond(),sun,micro.wetness());
    }

    /** The depth of an owned puddle at {@code now}: evaporation since its last update, plus capped rain while it is open to it. */
    private static double depthNow(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                           RainFrame frame,BlockPos pos,
                           net.minecraft.world.level.block.state.BlockState state,RainPuddleSavedData.Entry entry,long now) {
        double depth=ownedDepth(entry,now);
        if(depth==0)return 0;
        long gap=Math.max(0,now-entry.lastUpdateTick());
        var sample=frame.at(level,generator,pos.getX()+.5,pos.getZ()+.5);
        boolean exposed=level.canSeeSky(exposureProbe(pos,state));
        var env=environment(level,generator,clock,pos,sample,exposed,gap);
        return RainPuddlePolicy.advance(depth,env.airC(),env.windMps(),env.sun(),env.humidity(),
                exposed&&frame.raining(sample)?sample.rain():0,gap);
    }

    /**
     * Adds {@code mm} of water to the puddle at {@code pos} (the air block above a sturdy face), forming one when none is
     * there (SN-24b meltwater, SN-24c snowmelt). An existing puddle is first brought up to date so the gap's evaporation
     * is not forgotten. Returns whether water was added; depth is capped at {@link RainPuddlePolicy#MAX_DEPTH_MM}.
     */
    public static boolean feed(ServerLevel level,BlockPos pos,double mm) {
        if(puddle==null||level==null||pos==null||!(mm>0)||!Double.isFinite(mm)
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)||!level.hasChunkAt(pos))return false;
        var clock=WeatherClockService.observe(level);
        if(!RegionalWeatherService.ledgerLevel(level,clock))return false;
        long now=level.getGameTime(),key=pos.asLong();
        var data=level.getDataStorage().computeIfAbsent(RainPuddleSavedData.TYPE);
        var state=level.getBlockState(pos);var entry=data.get(key);
        if(entry!=null&&state.is(puddle)) {
            double depth=depthNow(level,generator,clock,rainFrame(level,clock),pos,state,entry,now);
            return storeFeed(data,key,depth+mm,now);
        }
        if(!state.isAir()||!level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP))return false;
        if(!storeFeed(data,key,mm,now))return false;
        if(level.setBlock(pos,puddle.defaultBlockState(),Block.UPDATE_CLIENTS))return true;
        data.forget(key);return false;
    }

    static boolean storeFeed(RainPuddleSavedData data,long key,double depth,long now) {
        // set() below the cutoff may report a successful deletion of an old owner.
        // That is never permission to place a new block.
        return depth>=RainPuddlePolicy.GONE_MM&&data.set(key,depth,now);
    }

    // Reload cleanup drains only one chunk per tick. Neither drying nor freezing can
    // renew an expired owner just because its chunk became visible before that pass.
    static double ownedDepth(RainPuddleSavedData.Entry owner,long now) {
        return owner==null||now-owner.lastUpdateTick()>=RainPuddlePolicy.STALE_TICKS?0:owner.depthMm();
    }

    static int retireExpiredUnloaded(RainPuddleSavedData data,long now,LongPredicate loaded) {
        int retired=0;for(var entry:data.entries().values())
            if(ownedDepth(entry,now)==0&&!loaded.test(entry.position())&&data.forget(entry.position()))retired++;
        return retired;
    }

    private static void enqueue(ServerLevel level,long chunk) {
        // One key per loaded chunk; unload removes it. Dropping keys at an arbitrary capacity would strand expired
        // cover when many old rain-soaked chunks load together. Work remains limited to one chunk per level tick.
        CLEANUP.computeIfAbsent(level,ignored->new LinkedHashSet<>()).add(chunk);
    }
    private static void cleanupOne(ServerLevel level) {
        var queue=CLEANUP.get(level);if(queue==null||queue.isEmpty())return;
        long key=queue.iterator().next();queue.remove(key);int x=ChunkPos.getX(key),z=ChunkPos.getZ(key);
        var chunk=level.getChunkSource().getChunkNow(x,z);if(chunk==null)return;
        cleanupLoadedChunk(level,chunk,level.getGameTime(),level.getDataStorage().computeIfAbsent(RainPuddleSavedData.TYPE));
        if(queue.isEmpty())CLEANUP.remove(level);
    }

    /** The block has no item or other producer, so a surface puddle without a live owner is an expired orphan. */
    private static void cleanupLoadedChunk(ServerLevel level,LevelChunk chunk,long now,RainPuddleSavedData data) {
        var owners=data.entries();int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var sections=chunk.getSections();
        for(int sectionIndex=0;sectionIndex<sections.length;sectionIndex++) {
            var section=sections[sectionIndex];if(!section.maybeHas(state->owned(state)))continue;
            int minY=chunk.getSectionYFromSectionIndex(sectionIndex)<<4;
            for(int packed:positions(section,puddle)) {
                int x=minX+(packed&15),z=minZ+(packed>>>4&15),y=minY+(packed>>>8&15);
                var pos=new BlockPos(x,y,z);var state=level.getBlockState(pos);if(!owned(state))continue;
                var anchor=PuddleloggedVegetationBlock.isPuddlelogged(state)
                        ?PuddleloggedVegetationBlock.anchor(pos,state):pos;
                var owner=owners.get(anchor.asLong());
                if(removeOnLoad(true,owner,now)) {
                    if(retire(level,pos)&&owner!=null)data.forget(anchor.asLong());
                }
            }
        }
    }
    static java.util.List<Integer> positions(LevelChunkSection section,Block target) {
        if(!section.maybeHas(state->owned(state,target)))return java.util.List.of();
        var found=new ArrayList<Integer>();
        for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            if(owned(section.getBlockState(x,y,z),target))found.add(x|z<<4|y<<8);
        return java.util.List.copyOf(found);
    }
    static boolean contains(LevelChunkSection[] sections,Block target) {
        for(var section:sections)if(section.maybeHas(state->owned(state,target)))return true;return false;
    }
    static boolean removeOnLoad(boolean isPuddle,RainPuddleSavedData.Entry owner,long now) {
        return isPuddle&&ownedDepth(owner,now)==0;
    }
    private static boolean owned(net.minecraft.world.level.block.state.BlockState state){return owned(state,puddle);}
    static boolean owned(net.minecraft.world.level.block.state.BlockState state,Block plain) {
        return state.is(plain)||PuddleloggedVegetationBlock.isPuddlelogged(state)
                &&!PuddleloggedVegetationBlock.isFrozen(state);
    }
    private static boolean retire(ServerLevel level,BlockPos pos) {
        var state=level.getBlockState(pos);
        if(state.is(puddle))return level.removeBlock(pos,false);
        return PuddleloggedVegetationBlock.isPuddlelogged(state)
                &&PuddleloggedVegetationBlock.restore(level,pos,Block.UPDATE_CLIENTS);
    }
    static BlockPos exposureProbe(BlockPos pos,net.minecraft.world.level.block.state.BlockState state) {
        if(!PuddleloggedVegetationBlock.isPuddlelogged(state))return pos.above();
        BlockPos anchor=PuddleloggedVegetationBlock.anchor(pos,state);
        return anchor.above(state.getValue(PuddleloggedVegetationBlock.ORIGINAL).tall?2:1);
    }

    static boolean forms(RegionalWeatherService.Sample sample,boolean skyOpen,boolean replaceable,boolean sturdyGround) {
        return sample!=null&&skyOpen&&replaceable&&sturdyGround&&liquidWeather(sample);
    }
    // A paused or failed engine can still supply its last shower while the client fades to clear.
    // Keep evaporation running, but never create or replenish water from a stale reading.
    static boolean liveRain(RegionalWeatherService.Sample sample,AtmosphereService.AtmosphereSnapshot snapshot) {
        return snapshot!=null&&!snapshot.stale()&&forms(sample,true,true,true);
    }

    static boolean liquidWeather(RegionalWeatherService.Sample sample) {
        if(sample==null||!Double.isFinite(sample.rain())||!Double.isFinite(sample.snow())
                ||sample.snow()>sample.rain())return false;
        // Match CameraRain's entry gate. A persistent world block cannot assume that any observer
        // already saw a shower, so don't use the client's lower continuation threshold.
        boolean freezing=sample.event()!=null&&sample.event().kind()==WeatherEventState.Kind.FREEZING_RAIN;
        boolean hazard=freezing||sample.convective()>Math.ulp(1f)
                ||sample.event()!=null&&sample.event().kind()==WeatherEventState.Kind.HAIL;
        if(sample.rain()<=(hazard?AtmosphereWeatherAdapter.PHASE_MIN:.15))return false;
        return RainPuddlePolicy.forms(sample.rain(),sample.snow(),true,true,true)
                ||freezing&&sample.rain()>=IceSheetPolicy.MIN_INTENSITY;
    }

    static double wetness(ServerLevel level,int cell) {
        var live=SurfaceWetnessLiveService.active(level);if(live==null||!live.initialized())return 0;
        var state=live.snapshot().cells().get((long)cell);
        return state==null?0:Math.clamp(state.storageMm()/SurfaceWetnessLiveService.STORAGE_CAPACITY_MM,0,1);
    }
    static double temperature(PlanetChunkGenerator generator,int cell,long tick) {
        var model=generator.model();return 15+20*SeasonalTemperature.weather(model.temperature(cell),model.grid.latitude(cell),tick,
                SeasonalTemperature.FULL_SWING_MODEL_UNITS);
    }
    static int[] patchOffset(long hash,int member) {
        if(member<0||member>2)throw new IllegalArgumentException("puddle patch member outside 0..2");
        int dx=Math.floorMod((int)hash,RADIUS*2+1)-RADIUS;
        int dz=Math.floorMod((int)(hash>>>32),RADIUS*2+1)-RADIUS;
        int direction=(int)(hash>>>61)&3;
        if(member==1) {dx+=direction==1?1:direction==3?-1:0;dz+=direction==2?1:direction==0?-1:0;}
        if(member==2) {dx+=direction==0?1:direction==2?-1:0;dz+=direction==1?1:direction==3?-1:0;}
        return new int[]{dx,dz};
    }
}
