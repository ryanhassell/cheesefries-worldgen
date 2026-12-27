package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.realisticworldgen.fabric.season.SurfaceAir;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.WeatherEventState;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;

/** Loaded-world owner for freezing-rain ice; it never owns or melts player-authored ice. */
public final class IceSheetService {
    public static final int INTERVAL_TICKS=20,MAX_ICE_MAINTENANCE=32,MAX_PUDDLE_CONVERSIONS=32;
    private static final Map<ServerLevel,Long> ICE_CURSORS=new WeakHashMap<>(),PUDDLE_CURSORS=new WeakHashMap<>();
    private static final Map<ServerLevel,LinkedHashSet<Long>> CLEANUP=new WeakHashMap<>();
    private static IceSheetBlock sheet;
    private IceSheetService() {}

    public static void register(IceSheetBlock registeredSheet) {
        if(registeredSheet==null)throw new IllegalArgumentException("ice sheet block required");
        if(sheet!=null&&sheet!=registeredSheet)throw new IllegalStateException("ice sheet service already registered");
        sheet=registeredSheet;
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"IceSheetService",level.getGameTime(),()->{cleanupOne(level);tick(level);}));
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator) {
                var ice=level.getDataStorage().computeIfAbsent(IceSheetSavedData.TYPE);
                if(containsNaturalIce(chunk.getSections())||ice.dormantObserved(chunk.getPos().x(),chunk.getPos().z()).isPresent())
                    CLEANUP.computeIfAbsent(level,ignored->new LinkedHashSet<>()).add(chunk.getPos().pack());
            }
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            var queue=CLEANUP.get(level);if(queue!=null)queue.remove(chunk.getPos().pack());
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)
                level.getDataStorage().computeIfAbsent(IceSheetSavedData.TYPE)
                        .releaseChunk(chunk.getPos().x(),chunk.getPos().z());
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{
            CLEANUP.remove(level);ICE_CURSORS.remove(level);PUDDLE_CURSORS.remove(level);
        });
    }

    static void tick(ServerLevel level) {
        // A still-owned puddle gets a final freezing-rain check before the :11 drying pass.
        if(sheet==null||level.getGameTime()%INTERVAL_TICKS!=9
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var clock=WeatherClockService.observe(level);
        // The router is the only gate: a level whose precipitation ledger is not answering has no weather to read.
        if(!RegionalWeatherService.ledgerLevel(level,clock))return;
        long now=level.getGameTime();var storage=level.getDataStorage();
        var ice=storage.computeIfAbsent(IceSheetSavedData.TYPE);
        var puddles=storage.computeIfAbsent(RainPuddleSavedData.TYPE);
        var calendar=AtmosphereService.calendar(level,clock);
        maintain(level,generator,clock,calendar,ice,puddles,now);
        freezePuddles(level,generator,clock,calendar,ice,puddles,now);
    }

    private static void freezePuddles(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                      SeasonCalendar calendar,IceSheetSavedData ice,
                                      RainPuddleSavedData puddles,long now) {
        var snapshot=puddles.entries();var positions=new ArrayList<>(snapshot.keySet());if(positions.isEmpty())return;
        long cursor=PUDDLE_CURSORS.getOrDefault(level,Long.MIN_VALUE);int start=after(positions,cursor),checked=0;
        while(checked<MAX_PUDDLE_CONVERSIONS&&checked<positions.size()) {
            long packed=positions.get((start+checked)%positions.size());var pos=BlockPos.of(packed);
            if(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null) {
                var state=level.getBlockState(pos);
                double depth=RainPuddleService.ownedDepth(snapshot.get(packed),now);
                if(!unfrozenPuddle(state))puddles.forget(packed);
                else if(depth>0) {
                    var weather=weather(level,generator,clock,calendar,pos,state);
                    boolean rain=IceSheetPolicy.freezingRain(weather.freezingEvent(),weather.intensity(),weather.surfaceCelsius(),weather.exposed());
                    // SN-24a: a cold night freezes an open puddle at the instant air (SurfaceAir <= -2 C), while the puddle is still eligible.
                    boolean cold=!rain&&RainPuddlePolicy.freezes(SurfaceAir.celsius(level,pos,generator.model(),clock));
                    if(weather.heavyRain()&&ice.canOwn(packed)&&(rain||cold)) {
                        int layers=cold?RainPuddlePolicy.iceLayers(depth):1;
                        // Cold-night ice does not keep growing by itself; only freezing rain re-arms the growth clock.
                        long next=cold?Long.MAX_VALUE:Math.addExact(now,IceSheetPolicy.growthTicks(weather.intensity()));
                        boolean changed=state.getBlock() instanceof RainPuddleBlock
                                ?IceSheetBlock.placeOrSetNatural(level,pos,layers,Block.UPDATE_CLIENTS)
                                :PuddleloggedVegetationBlock.placeOrSetNaturalIce(level,pos,layers,Block.UPDATE_CLIENTS);
                        if(changed&&ice.put(new IceSheetSavedData.Entry(packed,layers,next,-1,now)))puddles.forget(packed);
                    }
                }
            }
            cursor=packed;checked++;
        }
        PUDDLE_CURSORS.put(level,cursor);
    }

    private static void maintain(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                 SeasonCalendar calendar,IceSheetSavedData ice,
                                 RainPuddleSavedData puddles,long now) {
        long cursor=ICE_CURSORS.getOrDefault(level,Long.MIN_VALUE);
        var entries=ice.nextEntriesAfter(cursor,MAX_ICE_MAINTENANCE);if(entries.isEmpty())return;
        int checked=0;
        while(checked<entries.size()) {
            var entry=entries.get(checked);long packed=entry.position();var pos=BlockPos.of(packed);
            if(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null) {
                var state=level.getBlockState(pos);var material=material(pos,state);
                if(material==null||!material.natural())ice.forget(packed);
                else if(material.layers()!=entry.layers()) {
                    // The chunk state is the crash-order authority. Player ice is excluded above.
                    ice.put(new IceSheetSavedData.Entry(packed,material.layers(),entry.nextGrowthTick(),entry.warmSinceTick(),
                            entry.lastObservedTick()));
                } else {
                    var weather=weather(level,generator,clock,calendar,pos,state);
                    boolean freezing=IceSheetPolicy.freezingRain(weather.freezingEvent(),weather.intensity(),
                            weather.surfaceCelsius(),weather.exposed());
                    long growth=IceSheetPolicy.growthTicks(weather.intensity());
                    var transition=freezing?IceSheetPolicy.advance(entry,now,true,weather.surfaceCelsius(),growth)
                            :thawTransition(generator,clock,calendar,pos,entry,now,
                                    thawSurfaceCelsius(weather.surfaceCelsius(),SurfaceAir.celsius(level,pos,generator.model(),clock)),growth);
                    apply(level,pos,state,entry,transition,weather,puddles,ice,now);
                }
            } else ice.releaseChunk(pos.getX()>>4,pos.getZ()>>4);
            cursor=packed;checked++;
        }
        ICE_CURSORS.put(level,cursor);
    }

    /**
     * Thaw hysteresis (SN-24a): ice only melts once the instant air is at or above {@link RainPuddlePolicy#THAW_C}; between
     * the freeze threshold and that, a warm skin (sun on the ice) is held at 0 C so the sheet neither grows nor melts.
     */
    static double thawSurfaceCelsius(double surfaceCelsius,double airCelsius) {
        return RainPuddlePolicy.thaws(airCelsius)?surfaceCelsius:Math.min(surfaceCelsius,0);
    }

    private static IceSheetPolicy.Transition thawTransition(PlanetChunkGenerator generator,
            WeatherClockService.Advance clock,SeasonCalendar calendar,BlockPos pos,IceSheetSavedData.Entry entry,long now,
            double surfaceCelsius,long growthTicks) {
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

    private static void apply(ServerLevel level,BlockPos pos,BlockState state,IceSheetSavedData.Entry entry,
                              IceSheetPolicy.Transition transition,Weather weather,RainPuddleSavedData puddles,
                              IceSheetSavedData ice,long now) {
        if(transition.change()==IceSheetPolicy.Change.NONE) {
            if(transition.warmSinceTick()!=entry.warmSinceTick()||transition.nextGrowthTick()!=entry.nextGrowthTick()
                    ||transition.lastObservedTick()!=entry.lastObservedTick())
                ice.put(new IceSheetSavedData.Entry(entry.position(),entry.layers(),transition.nextGrowthTick(),
                        transition.warmSinceTick(),transition.lastObservedTick()));
            return;
        }
        if(transition.change()==IceSheetPolicy.Change.THAW_TO_PUDDLE) {
            // Do not briefly install water on a dry thaw. Restore wrapped vegetation in one operation.
            if(!weather.heavyRain()) {
                if(!naturalIce(state)||level.getBlockState(pos)!=state)return;
                boolean removed=IceSheetBlock.isIceSheet(state)?level.removeBlock(pos,false)
                        :PuddleloggedVegetationBlock.restoreNaturalIce(level,pos,Block.UPDATE_CLIENTS);
                if(removed) {ice.forget(entry.position());puddles.forget(entry.position());}
                return;
            }
            // Stage the returning puddle owner first. If the block write fails, remove the live entry again; across a
            // save-order split an early owner is harmless, while an unowned custom puddle would be retired on load.
            if(!puddles.set(entry.position(),RainPuddlePolicy.THAWED_MM,now))return;
            boolean changed=IceSheetBlock.isIceSheet(state)?IceSheetBlock.thawNaturalToPuddle(level,pos,Block.UPDATE_CLIENTS)
                    :PuddleloggedVegetationBlock.thawNaturalIceToPuddle(level,pos,Block.UPDATE_CLIENTS);
            if(changed)ice.forget(entry.position());else puddles.forget(entry.position());
            return;
        }
        boolean changed=IceSheetBlock.isIceSheet(state)
                ?IceSheetBlock.placeOrSetNatural(level,pos,transition.layers(),Block.UPDATE_CLIENTS)
                :PuddleloggedVegetationBlock.placeOrSetNaturalIce(level,pos,transition.layers(),Block.UPDATE_CLIENTS);
        if(changed)ice.put(new IceSheetSavedData.Entry(entry.position(),transition.layers(),
                transition.nextGrowthTick(),transition.warmSinceTick(),transition.lastObservedTick()));
    }

    private static Weather weather(ServerLevel level,PlanetChunkGenerator generator,WeatherClockService.Advance clock,
                                   SeasonCalendar calendar,BlockPos pos,BlockState state) {
        var frame=RainPuddleService.rainFrame(level,clock);
        var sample=frame.at(level,generator,pos.getX()+.5,pos.getZ()+.5);
        double temperature=SurfaceMicroclimate.sampleAtSeason(generator.model(),pos.getX()+.5,pos.getZ()+.5,
                clock.processedWeatherTick(),clock.sunOffsetTicks(),calendar.seasonTick(clock.processedWeatherTick()),
                sample.rain(),sample.convective()).surfaceCelsius();
        boolean exposed=PlanetGlobalWeather.open(level,exposureProbe(pos,state));
        return new Weather(IceSheetPolicy.icingEvent(sample.event().kind()),sample.event().intensity(),temperature,
                Math.hypot(sample.windXMps(),sample.windZMps()),exposed,frame.wet(sample,exposed));
    }

    private static void cleanupOne(ServerLevel level) {
        if(sheet==null)return;var queue=CLEANUP.get(level);if(queue==null||queue.isEmpty())return;
        long key=queue.iterator().next();queue.remove(key);int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);
        var chunk=level.getChunkSource().getChunkNow(cx,cz);
        if(chunk!=null&&adoptNaturalOrphans(level,chunk,
                level.getDataStorage().computeIfAbsent(IceSheetSavedData.TYPE)))queue.add(key);
        if(queue.isEmpty())CLEANUP.remove(level);
    }

    /** NATURAL=true is uncraftable weather provenance, so a block surviving a chunk/SavedData crash split is safe to adopt. */
    private static boolean adoptNaturalOrphans(ServerLevel level,LevelChunk chunk,IceSheetSavedData ice) {
        boolean pending=false;
        long observed=ice.dormantObserved(chunk.getPos().x(),chunk.getPos().z()).orElse(-1);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var sections=chunk.getSections();
        for(int sectionIndex=0;sectionIndex<sections.length;sectionIndex++) {
            var section=sections[sectionIndex];if(!section.maybeHas(IceSheetService::naturalIce))continue;
            int minY=chunk.getSectionYFromSectionIndex(sectionIndex)<<4;
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                var state=section.getBlockState(x,y,z);if(!naturalIce(state))continue;
                var pos=new BlockPos(minX+x,minY+y,minZ+z);
                if(PuddleloggedVegetationBlock.isFrozen(state)) {
                    var anchor=PuddleloggedVegetationBlock.anchor(pos,state);
                    if(!anchor.equals(pos)) {
                        if(!PuddleloggedVegetationBlock.intactTallPair(level.getBlockState(anchor),state))
                            level.removeBlock(pos,false);
                        continue;
                    }
                    pos=anchor;
                    state=level.getBlockState(pos);
                }
                long packed=pos.asLong();if(ice.contains(packed))continue;
                var material=material(pos,state);if(material!=null&&material.natural()) {
                    boolean adopted=ice.put(new IceSheetSavedData.Entry(packed,material.layers(),Long.MAX_VALUE,-1,observed));
                    if(!adopted)pending=true;
                }
            }
        }
        if(!pending)ice.finishReload(chunk.getPos().x(),chunk.getPos().z());
        return pending;
    }

    static boolean containsNaturalIce(LevelChunkSection[] sections) {
        for(var section:sections)if(section.maybeHas(IceSheetService::naturalIce))return true;return false;
    }
    static boolean naturalIce(BlockState state) {
        return IceSheetBlock.natural(state)&&IceSheetBlock.layers(state)<=IceSheetPolicy.MAX_NATURAL_LAYERS
                ||PuddleloggedVegetationBlock.isFrozen(state)&&PuddleloggedVegetationBlock.natural(state)
                &&PuddleloggedVegetationBlock.iceLayers(state)<=IceSheetPolicy.MAX_NATURAL_LAYERS;
    }
    private static Material material(BlockPos pos,BlockState state) {
        if(IceSheetBlock.isIceSheet(state)) {
            int layers=IceSheetBlock.layers(state);
            return new Material(pos,layers,IceSheetBlock.natural(state)&&layers<=IceSheetPolicy.MAX_NATURAL_LAYERS);
        }
        if(PuddleloggedVegetationBlock.isFrozen(state)) {
            var anchor=PuddleloggedVegetationBlock.anchor(pos,state);
            int layers=PuddleloggedVegetationBlock.iceLayers(state);
            return new Material(anchor,layers,PuddleloggedVegetationBlock.natural(state)
                    &&layers<=IceSheetPolicy.MAX_NATURAL_LAYERS);
        }
        return null;
    }
    static boolean unfrozenPuddle(BlockState state) {
        return state.getBlock() instanceof RainPuddleBlock
                ||PuddleloggedVegetationBlock.isPuddlelogged(state)&&!PuddleloggedVegetationBlock.isFrozen(state);
    }
    static BlockPos exposureProbe(BlockPos pos,BlockState state) {
        if(PuddleloggedVegetationBlock.isPuddlelogged(state)) {
            var anchor=PuddleloggedVegetationBlock.anchor(pos,state);
            return anchor.above(state.getValue(PuddleloggedVegetationBlock.ORIGINAL).tall?2:1);
        }
        return pos.above();
    }
    private static int after(ArrayList<Long> positions,long cursor) {
        int start=0;while(start<positions.size()&&positions.get(start)<=cursor)start++;return start==positions.size()?0:start;
    }
    private record Material(BlockPos anchor,int layers,boolean natural) {}
    private record Weather(boolean freezingEvent,double intensity,double surfaceCelsius,double windMetresPerSecond,
                           boolean exposed,boolean heavyRain) {}
}
