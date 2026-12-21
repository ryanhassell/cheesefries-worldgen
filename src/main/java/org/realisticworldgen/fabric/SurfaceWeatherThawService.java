package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;
import org.realisticworldgen.planet.Year;

import org.realisticworldgen.fabric.season.SurfaceAir;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntToDoubleFunction;

/** Bounded chunk-load catch-up for weather-owned snow, frost, and ice; never examines vanilla/player snow or ice. */
final class SurfaceWeatherThawService {
    static final int MAX_REPLAY_CELLS=4;
    private static final Map<ServerLevel,LinkedHashSet<Long>> QUEUED=new WeakHashMap<>();
    private static final Map<ServerLevel,Integer> VIEW_CURSOR=new WeakHashMap<>();
    private record Cover(BlockPos pos,int cell,boolean snow) {}
    private record ThermalHistory(double current,double previous,double before) {}
    private SurfaceWeatherThawService() {}

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))return;
            // A chunk can load before JOIN or beyond the immediate player neighbourhood. Inspect only its supplied
            // palettes here; climate, SavedData and block writes belong to the ordinary tick after loading completes.
            if(containsWeatherCover(chunk.getSections())||!WeatherLoggedCoverAccess.entries(chunk).isEmpty())
                enqueue(level,chunk.getPos().x(),chunk.getPos().z());
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            var queue=QUEUED.get(level);
            if(queue!=null)queue.remove(chunkKey(chunk.getPos().x(),chunk.getPos().z()));
        });
        // Spawn chunks may finish loading before JOIN. Queue the loaded view, including its distant corners.
        ServerPlayConnectionEvents.JOIN.register((handler,sender,server)->{
            var player=handler.getPlayer();var level=player.level();
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)
                for(long key:LoadedSnowChunks.activeView(level))enqueue(level,
                        net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        });
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"SurfaceWeatherThawService",level.getGameTime(),()->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))return;
            if(SurfaceSnowMigrationRuntimeGate.mode(level)==SurfaceSnowMigrationRuntimeGate.Mode.FROZEN)return;
            // New loads have their own allowance so an old maintenance sweep cannot strand stale winter cover.
            var visited=new HashSet<Long>();var queue=QUEUED.get(level);
            for(int n=0;n<2&&queue!=null&&!queue.isEmpty();n++) {
                long key=queue.iterator().next();queue.remove(key);
                if(!visited.add(key)){queue.add(key);break;}
                int cx=(int)(key>>32),cz=(int)key;
                if(level.getChunkSource().getChunkNow(cx,cz)!=null&&thaw(level,cx,cz))enqueue(level,cx,cz);
            }
            var active=LoadedSnowChunks.activeView(level);if(active.isEmpty())return;
            int cursor=Math.floorMod(VIEW_CURSOR.getOrDefault(level,0),active.size());
            int budget=maintenanceBudget(active.size());
            for(int n=0;n<budget;n++) {
                long key=active.get((cursor+n)%active.size());
                int cx=net.minecraft.world.level.ChunkPos.getX(key),cz=net.minecraft.world.level.ChunkPos.getZ(key);
                if(visited.add(chunkKey(cx,cz))&&level.getChunkSource().getChunkNow(cx,cz)!=null
                        &&thaw(level,cx,cz))enqueue(level,cx,cz);
            }
            VIEW_CURSOR.put(level,(cursor+budget)%active.size());
        }));
        ServerLevelEvents.UNLOAD.register((server,level)->{QUEUED.remove(level);VIEW_CURSOR.remove(level);});
    }

    static int maintenanceBudget(int loadedChunks) {
        return loadedChunks<=0?0:Math.min(4,Math.max(1,(loadedChunks+1199)/1200));
    }

    private static void enqueue(ServerLevel level,int cx,int cz) {
        var queue=QUEUED.computeIfAbsent(level,ignored->new LinkedHashSet<>());
        // Retain one coordinate per loaded relevant chunk. Dropping an arbitrary oldest key can strand snow after
        // a large reload; work is bounded per tick, and unload eagerly removes its key.
        queue.add(chunkKey(cx,cz));
    }

    private static long chunkKey(int cx,int cz) {return ((long)cx<<32)|(cz&0xffffffffL);}

    static boolean containsWeatherCover(net.minecraft.world.level.chunk.LevelChunkSection[] sections) {
        for(var section:sections)if(section.maybeHas(state->state.is(WorldgenContent.SURFACE_SNOW)
                ||state.is(WorldgenContent.SURFACE_FROST)||state.is(WorldgenContent.SEASONAL_ICE)
                ||PowderSnowLayerBlock.isLayer(state)||SnowloggedVegetationBlock.isSnowlogged(state)))return true;
        return false;
    }

    /** True asks for another bounded replay pass; no pass requests or loads a chunk. */
    private static boolean thaw(ServerLevel level,int cx,int cz) {
        if(SurfaceSnowMigrationRuntimeGate.mode(level)==SurfaceSnowMigrationRuntimeGate.Mode.FROZEN)return true;
        var generator=(PlanetChunkGenerator)level.getChunkSource().getGenerator();
        PlanetModel model=generator.model();var covers=surfaceCover(level,model,cx,cz);
        var clock=WeatherClockService.observe(level);long now=clock.canonicalProcessedTick();
        var powder=level.getDataStorage().computeIfAbsent(PowderSnowLayerSavedData.TYPE);
        cleanupPowderOrphans(level,cx,cz,clock.source().modelFingerprint(),powder);
        boolean powderMore=thawPowder(level,model,clock.source().modelFingerprint(),now,cx,cz,powder);
        if(covers.isEmpty())return powderMore;
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);
        var markers=level.getDataStorage().computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE);
        var storm=level.getDataStorage().computeIfAbsent(SurfaceStormSnowSavedData.TYPE);
        boolean markerModelMatches=markers.initialized()
                &&markers.state().modelFingerprint()==clock.source().modelFingerprint();
        var warmth=new HashMap<Integer,ThermalHistory>();
        // LW-31: the current sample reads the climate plus the atmosphere's surface anomaly (0 where it does not serve).
        IntToDoubleFunction anomaly=cell->SurfaceAir.frame(level,model,cell,clock).anomalyC();
        var foreignRemoved=new HashMap<Integer,Set<Long>>();
        for(var cover:covers) {
            if(!cover.snow()) {
                if(settledWarmth(model,cover,now,clock.sunOffsetTicks(),warmth,anomaly)) {
                    var state=level.getBlockState(cover.pos());
                    if(state.is(WorldgenContent.SEASONAL_ICE))
                        WorldgenContent.SEASONAL_ICE.meltSeasonally(level,cover.pos());
                    else if(state.is(WorldgenContent.SURFACE_FROST))
                        level.removeBlock(cover.pos(),false);
                }
                continue;
            }
            // Generated exposed snow has the same distinct block but no weather ledger entry. The generator can tag
            // that provenance before play; a saved vanilla snow block can also be player-placed and is never guessed.
            if(markerModelMatches&&owned(markers,cover)) {
                // The ordinary projection reconciles the stored visual floor downward from exact
                // elapsed warmth. Retiring it wholesale here used to make visit order control melt and permitted a
                // later retained command query to rebuild the snow.
                continue;
            }
            if(!markerModelMatches&&markers.initialized()) {
                var foreignOwner=markers.ownerCell(cover.pos().asLong());
                if(foreignOwner.isPresent()) {
                    // The old geometry is irrelevant: the exact position and distinct block identity are sufficient
                    // provenance. Recheck the block before removal so an intervening replacement is preserved.
                    removeOwned(level,cover.pos());storm.retire(cover.pos().asLong());
                    foreignRemoved.computeIfAbsent(foreignOwner.getAsInt(),ignored->new HashSet<>()).add(cover.pos().asLong());
                    continue;
                }
            }
            // The generator uses the dedicated SURFACE_SNOW identity specifically so non-player world snow can thaw;
            // vanilla SNOW remains untouched. With no creation timestamp, require reconstructed sustained warmth
            // before deleting it, rather than extending one warm endpoint backward across an unknown interval.
            var generated=level.getBlockState(cover.pos());
            if(generated.is(WorldgenContent.SURFACE_SNOW)
                    &&settledGeneratedWarmth(model,cover,now,clock.sunOffsetTicks(),warmth,anomaly)) {
                // Melt one layer per pass, never a whole drift in one step; the last layer is removed (no drops, no effect).
                if(generated.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)>1)
                    level.setBlock(cover.pos(),generated.setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS,
                            generated.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)-1),
                            net.minecraft.world.level.block.Block.UPDATE_ALL);
                else if(removeOwned(level,cover.pos()))storm.retire(cover.pos().asLong());
            }
        }
        if(!foreignRemoved.isEmpty())retire(markers,foreignRemoved,markers.state().modelFingerprint());
        if(SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.SPARSE
                ||!markerModelMatches)return powderMore;
        var marked=new ArrayList<Cover>();var selected=new LinkedHashSet<Integer>();
        for(var cover:covers)if(cover.snow()) {
            if(owned(markers,cover)) {
                marked.add(cover);selected.add(cover.cell());
            }
        }
        if(marked.isEmpty())return powderMore;
        var snow=level.getDataStorage().computeIfAbsent(SurfaceSnowSavedData.TYPE);
        var router=PrecipitationRouterService.router(level);
        List<Integer> cells=List.copyOf(selected);boolean moreCells=cells.size()>MAX_REPLAY_CELLS;
        if(moreCells) {
            int start=(int)Math.floorMod(level.getGameTime()/2,cells.size());
            var rotated=new ArrayList<Integer>(MAX_REPLAY_CELLS);
            for(int n=0;n<MAX_REPLAY_CELLS;n++)rotated.add(cells.get((start+n)%cells.size()));
            cells=rotated;
        }
        // Only a LEDGER-from-0 level has a snowpack: any other router (off-planet, or a router that starts in GAP) is left as it is.
        if(router==null||router.modeAt(0)!=PrecipitationRouter.Mode.LEDGER)return powderMore;
        var source=new SurfaceSnowService.Source(clock.source().modelFingerprint(),SurfaceSnowService.sourceId(router));
        SurfaceSnowService.DaySource dry=(cell,dayStart)->SurfaceSnowService.dryDay(model,cell,dayStart,dayStart+Year.TICKS_A_DAY);
        var advance=replay(snow,source,now,cells,router,dry,SurfaceSnowService.routedSource(level,model,router,dry));
        if(advance==null)return true;
        var removed=new HashMap<Integer,Set<Long>>();
        for(var cover:marked) {
            if(!cells.contains(cover.cell()))continue;
            var owned=markers.state().cells().get(cover.cell());var physical=snow.cells().get(cover.cell());
            boolean stale=physical==null||physical.sourceIdentity()!=owned.sourceIdentity();
            boolean empty=!stale&&physical.nextWeatherTick()>=boundary
                    &&thawLayers(model.grid,snow.cells()::get,cover.cell(),physical,cover.pos(),clock.source().modelFingerprint())==0
                    &&storm.floor(clock.source().modelFingerprint(),cover.cell(),cover.pos().asLong())==0;
            if((stale||empty&&settledWarmth(model,cover,now,clock.sunOffsetTicks(),warmth,anomaly))&&removeOwned(level,cover.pos())) {
                storm.retire(cover.pos().asLong());
                removed.computeIfAbsent(cover.cell(),ignored->new HashSet<>()).add(cover.pos().asLong());
            }
        }
        if(!removed.isEmpty())retire(markers,removed,clock.source().modelFingerprint());
        return powderMore||moreCells||advance.remainingDays()>0;
    }

    /**
     * The layers the projection would draw at a marked block from the stored snowpack: the same {@link SnowDepthField} the
     * projection uses (blended over the four surrounding cell centres, one drift salt for the level), so the two never
     * disagree by a layer. A neighbour with no stored state stands in as the block's own cell.
     */
    static int thawLayers(org.realisticworldgen.planet.PlanetGrid grid,SurfaceSnowProjectionService.PhysicalSnow stored,int cell,
                          SurfaceSnowBudget.State physical,BlockPos pos,long levelFingerprint) {
        return SurfaceSnowProjectionService.blendedLayers(grid,levelFingerprint,pos.asLong(),cell,physical,stored,
                (c,state)->SurfaceSnowVisualLedger.depthMetresFor(state));
    }

    /**
     * The thaw replay of the marked cells' snowpack. A LEDGER router replays per closed ledger slice through the router
     * (a LEDGER cursor is a slice multiple, which a whole-day replay would re-initialise); the whole-day branch only serves
     * a router that never left its single segment and is kept for the tests of LW-25. Null while a routed level's ledger
     * statics are not ready.
     */
    static SurfaceSnowService.Advance replay(SurfaceSnowSavedData snow,SurfaceSnowService.Source source,long now,
                                             java.util.Collection<Integer> cells,PrecipitationRouter router,
                                             SurfaceSnowService.DaySource catalogDays,SurfaceSnowService.Routed routed) {
        if(SurfaceSnowService.routed(router)) {
            if(routed==null)return null;
            return SurfaceSnowService.advance(snow,source,now,cells,routed);
        }
        return SurfaceSnowService.advance(snow,source,now,cells,catalogDays,SurfaceSnowSavedData.MAX_PERSISTED_CELLS,Year.DAYS);
    }

    private static boolean thawPowder(ServerLevel level,PlanetModel model,long fingerprint,long now,int cx,int cz,
                                      PowderSnowLayerSavedData powder) {
        var entries=powder.inChunk(cx,cz);if(entries.isEmpty())return false;
        final int limit=64;boolean more=entries.size()>limit;
        int start=more?(int)Math.floorMod(level.getGameTime()/2*limit,entries.size()):0;
        for(int n=0;n<Math.min(limit,entries.size());n++) {
            var entry=entries.get((start+n)%entries.size());BlockPos base=BlockPos.of(entry.getKey());var column=entry.getValue();
            boolean compatible=powder.compatible(fingerprint)
                    &&model.grid.cellAt(base.getX(),base.getZ())==column.cell();
            if(!compatible||!SurfaceSnowProjectionService.matchesPowder(level,base,column)) {
                SurfaceSnowProjectionService.retirePowder(level,base,column);powder.remove(entry.getKey());continue;
            }
            // Exact historical command decay and intraday natural melt are reconciled by applyPowder. Removing the
            // complete column on the first warm maintenance visit made deep powder disappear at a visit-dependent
            // rate and discarded still-present physical SWE.
        }
        return more;
    }

    /**
     * Chunk palettes can outlive a level SavedData write across a crash. These two custom state families have no item
     * or non-weather producer, so an exact state absent from the ownership index is an interrupted-write orphan.
     */
    private static void cleanupPowderOrphans(ServerLevel level,int cx,int cz,long fingerprint,
                                             PowderSnowLayerSavedData powder) {
        LevelChunk chunk=level.getChunkSource().getChunkNow(cx,cz);if(chunk==null)return;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();var sections=chunk.getSections();
        for(int sectionIndex=0;sectionIndex<sections.length;sectionIndex++) {
            var section=sections[sectionIndex];
            if(!section.maybeHas(state->PowderSnowLayerBlock.isLayer(state)
                    ||SnowloggedVegetationBlock.isSnowlogged(state)
                    &&SnowloggedVegetationBlock.kind(state)==SnowloggedVegetationBlock.Kind.POWDER))continue;
            int minY=chunk.getSectionYFromSectionIndex(sectionIndex)<<4;
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                var state=section.getBlockState(x,y,z);boolean layer=PowderSnowLayerBlock.isLayer(state);
                boolean logged=SnowloggedVegetationBlock.isSnowlogged(state)
                        &&SnowloggedVegetationBlock.kind(state)==SnowloggedVegetationBlock.Kind.POWDER;
                if(!layer&&!logged)continue;
                var pos=new BlockPos(minX+x,minY+y,minZ+z);
                if(!powderLoadOrphan(true,powder.ownerBase(fingerprint,pos.asLong()).isPresent()))continue;
                if(layer)level.removeBlock(pos,false);
                else SnowloggedVegetationBlock.restore(level,pos,net.minecraft.world.level.block.Block.UPDATE_ALL);
            }
        }
    }

    static boolean powderLoadOrphan(boolean exactPowderState,boolean hasOwner) {
        return exactPowderState&&!hasOwner;
    }

    static SurfaceSnowMarkerSavedData.State retire(SurfaceSnowMarkerSavedData markers,Map<Integer,Set<Long>> removed,long fingerprint) {
        var copy=new LinkedHashMap<>(markers.state().cells());
        for(var entry:removed.entrySet()) {
            var owned=copy.get(entry.getKey());if(owned==null)continue;var positions=SurfaceSnowMarkerSavedData.editMarkers(owned);
            entry.getValue().forEach(positions::remove);
            if(positions.isEmpty())copy.remove(entry.getKey());else copy.put(entry.getKey(),new SurfaceSnowMarkerSavedData.Cell(owned.sourceIdentity(),positions));
        }
        markers.setChangedCells(fingerprint,copy);return markers.state();
    }

    private static boolean owned(SurfaceSnowMarkerSavedData markers,Cover cover) {
        var cell=markers.state().cells().get(cover.cell());
        return cell!=null&&cell.markers().containsKey(cover.pos().asLong());
    }

    private static List<Cover> surfaceCover(ServerLevel level,PlanetModel model,int cx,int cz) {
        var found=new LinkedHashMap<Long,Cover>();
        var chunk=level.getChunkSource().getChunkNow(cx,cz);
        if(chunk!=null)for(var entry:WeatherLoggedCoverAccess.entries(chunk))
            if(entry.natural()&&entry.kind()==WeatherLoggedCoverData.Kind.SNOW) {
                var pos=BlockPos.of(entry.position());
                if(WeatherLoggedCoverAccess.get(level,pos)!=null)
                    found.put(entry.position(),new Cover(pos,model.grid.cellAt(pos.getX(),pos.getZ()),true));
            }
        for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++) {
            int x=(cx<<4)+dx,z=(cz<<4)+dz;
            int floor=Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            int exposed=Heights.free(level,Heightmap.Types.WORLD_SURFACE,x,z);
            int cell=model.grid.cellAt(x,z);
            for(int at:coverHeights(floor,exposed)) {
                var pos=new BlockPos(x,at,z);var state=level.getBlockState(pos);
                if(SnowloggedVegetationBlock.isSnowlogged(state))pos=SnowloggedVegetationBlock.anchor(pos,state);
                state=level.getBlockState(pos);long key=pos.asLong();
                if(state.is(WorldgenContent.SURFACE_SNOW)||SnowloggedVegetationBlock.isSnowlogged(state)
                        &&SnowloggedVegetationBlock.kind(state)==SnowloggedVegetationBlock.Kind.SNOW)
                    found.put(key,new Cover(pos,cell,true));
                else if(state.is(WorldgenContent.SURFACE_FROST))found.put(key,new Cover(pos,cell,false));
                else if(state.is(WorldgenContent.SEASONAL_ICE))found.put(key,new Cover(pos,cell,false));
            }
        }
        return List.copyOf(found.values());
    }

    private static boolean removeOwned(ServerLevel level,BlockPos pos) {
        if(WeatherLoggedCoverService.removeNatural(level,pos,WeatherLoggedCoverData.Kind.SNOW))return true;
        var state=level.getBlockState(pos);
        if(state.is(WorldgenContent.SURFACE_SNOW))return level.removeBlock(pos,false);
        return SnowloggedVegetationBlock.isSnowlogged(state)
                &&SnowloggedVegetationBlock.restore(level,pos,net.minecraft.world.level.block.Block.UPDATE_ALL);
    }

    /** The no-leaves floor catches ground snow; the exposed top also catches generated snow on a tree crown. */
    static int[] coverHeights(int floor,int exposed) {
        int[] candidates={floor-1,floor,exposed-1,exposed};int count=0;
        for(int candidate:candidates) {
            boolean seen=false;
            for(int i=0;i<count;i++)if(candidates[i]==candidate){seen=true;break;}
            if(!seen)candidates[count++]=candidate;
        }
        return Arrays.copyOf(candidates,count);
    }

    private static boolean settledWarmth(PlanetModel model,Cover cover,long now,long sunOffset,Map<Integer,ThermalHistory> cache,
                                         IntToDoubleFunction anomaly) {
        int cell=cover.cell();
        var history=cache.computeIfAbsent(cell,key->thermalHistory(model,key,now,sunOffset,anomaly.applyAsDouble(key)));
        double elevation=ThermometerReading.elevationAboveClimate(model,cell,cover.pos().getY());
        double lapse=elevation*PlanetModel.LAPSE_PER_METRE
                *org.realisticworldgen.planet.SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        return WeatherThawExposure.aboveFreezing(history.current()-lapse);
    }

    private static boolean settledGeneratedWarmth(PlanetModel model,Cover cover,long now,long sunOffset,
                                                   Map<Integer,ThermalHistory> cache,IntToDoubleFunction anomaly) {
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);if(boundary<2*Year.TICKS_A_DAY)return false;
        var history=cache.computeIfAbsent(cover.cell(),key->thermalHistory(model,key,now,sunOffset,anomaly.applyAsDouble(key)));
        double elevation=ThermometerReading.elevationAboveClimate(model,cover.cell(),cover.pos().getY());
        double lapse=elevation*PlanetModel.LAPSE_PER_METRE
                *org.realisticworldgen.planet.SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        return settledGeneratedWarmth(boundary,history.current()-lapse,history.previous()-lapse,history.before()-lapse);
    }

    private static ThermalHistory thermalHistory(PlanetModel model,int cell,long now,long sunOffset,double anomalyC) {
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        double current=siteCelsius(SurfaceMicroclimate.sampleWithSunOffset(model,p[0],p[1],now,sunOffset,0,0).surfaceCelsius(),
                anomalyC);
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);
        double previous=boundary>=Year.TICKS_A_DAY?dayMean(model,p,boundary-Year.TICKS_A_DAY):Double.NaN;
        double before=boundary>=2*Year.TICKS_A_DAY?dayMean(model,p,boundary-2*Year.TICKS_A_DAY):Double.NaN;
        return new ThermalHistory(current,previous,before);
    }

    /** The temperature the thaw reads now: the climate plus the atmosphere's surface anomaly (LW-31); the climate itself for 0. */
    static double siteCelsius(double climateCelsius,double anomalyC) {
        return org.realisticworldgen.planet.SurfaceTemperatureAnomaly.withAnomaly(climateCelsius,anomalyC);
    }

    static boolean settledWarmth(long boundary,double current,double previous,double before) {
        return WeatherThawExposure.aboveFreezing(current);
    }

    static boolean settledGeneratedWarmth(long boundary,double current,double previous,double before) {
        return boundary>=2*Year.TICKS_A_DAY&&WeatherThawExposure.aboveFreezing(current)
                &&WeatherThawExposure.aboveFreezing(previous)&&WeatherThawExposure.aboveFreezing(before);
    }

    private static double dayMean(PlanetModel model,double[] p,long dayStart) {
        return (SurfaceMicroclimate.sample(model,p[0],p[1],dayStart+6_000,0,0).surfaceCelsius()
                +SurfaceMicroclimate.sample(model,p[0],p[1],dayStart+18_000,0,0).surfaceCelsius())*.5;
    }
}
