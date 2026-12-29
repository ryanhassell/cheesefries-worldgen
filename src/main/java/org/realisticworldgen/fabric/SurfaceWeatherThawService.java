package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;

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
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** Bounded chunk-load catch-up for weather-owned snow, frost, and ice; never examines vanilla/player snow or ice. */
final class SurfaceWeatherThawService {
    static final int MAX_REPLAY_CELLS=4;
    private static final Map<ServerLevel,Visits> VISITS=new WeakHashMap<>();
    private static final Map<LevelChunk,PowderSnowLayerSavedData.Review> POWDER_REVIEWS=new WeakHashMap<>();
    private record Cover(BlockPos pos,int cell,boolean snow,WeatherLoggedCoverData.Entry attachment) {
        Cover(BlockPos pos,int cell,boolean snow){this(pos,cell,snow,null);}
    }
    record ThermalHistory(double current,double previous,double before) {}
    private SurfaceWeatherThawService() {}

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))return;
            // A chunk can load before JOIN or beyond the immediate player neighbourhood. Inspect only its supplied
            // palettes here; climate, SavedData and block writes belong to the ordinary tick after loading completes.
            if(!SeasonalIceService.entries(chunk).isEmpty()||containsWeatherCover(chunk.getSections())
                    ||!WeatherLoggedCoverAccess.entries(chunk).isEmpty())
                visits(level).request(chunk.getPos().pack(),true);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            POWDER_REVIEWS.remove(chunk);
            var queue=VISITS.get(level);
            if(queue!=null)queue.forget(chunk.getPos().pack());
        });
        // JOIN can revisit already loaded chunks. Check the ledgers without melting
        // another layer for each player. Preserve any pending first load.
        ServerPlayConnectionEvents.JOIN.register((handler,sender,server)->{
            var level=handler.getPlayer().level();
            if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator) {
                var queue=visits(level);
                for(long key:LoadedSnowChunks.activeView(level))queue.request(key,false);
            }
        });
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"SurfaceWeatherThawService",level.getGameTime(),()->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            var mode=SurfaceSnowMigrationRuntimeGate.mode(level);
            if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FROZEN)return;
            var queue=visits(level);
            if(!queue.waiting.isEmpty()) {
                if(mode==SurfaceSnowMigrationRuntimeGate.Mode.FULL)queue.waiting.clear();
                else queue.retryLedger(()->SurfaceSnowService.ledgerForcing(level,generator.model())!=null);
            }
            queue.tick(LoadedSnowChunks.activeView(level),(cx,cz,generatedPass)->
                    level.getChunkSource().getChunkNow(cx,cz)!=null&&thaw(level,cx,cz,generatedPass));
        }));
        ServerLevelEvents.UNLOAD.register((server,level)->VISITS.remove(level));
    }

    private static Visits visits(ServerLevel level) {
        return VISITS.computeIfAbsent(level,ignored->new Visits());
    }

    @FunctionalInterface
    interface Visit {
        boolean thaw(int cx,int cz,boolean generatedPass);
    }

    /** Generated layers melt once on load and once per ordinary maintenance visit.
     *  Extra ledger or powder work must not accelerate an entire chunk's thaw. */
    static final class Visits {
        private static final int RETRIES=2;
        private final LinkedHashMap<Long,Boolean> pending=new LinkedHashMap<>();
        // Only sparse ledger work waits. A fresh load, join or ordinary sweep still checks the chunk.
        private final LinkedHashSet<Long> waiting=new LinkedHashSet<>();
        // A load ahead of this sweep's cursor already had its generated-snow turn.
        private final Set<Long> loadedEarly=new HashSet<>();
        private int cursor;
        private long lastServed;

        void request(long key,boolean firstLoad) {
            waiting.remove(key);
            if(firstLoad)pending.put(key,true);
            else pending.putIfAbsent(key,false);
        }

        void forget(long key) {pending.remove(key);loadedEarly.remove(key);waiting.remove(key);}

        void awaitLedger(long key) {waiting.add(key);}

        void retryLedger(java.util.function.BooleanSupplier ready) {
            if(waiting.isEmpty()||!ready.getAsBoolean())return;
            for(int n=0;n<RETRIES&&!waiting.isEmpty();n++)request(waiting.removeFirst(),false);
        }

        void tick(List<Long> active,Visit visit) {
            // LoadedSnowChunks sorts by packed key. An insertion or removal before
            // the cursor shifts every following index. Resume strictly after the
            // last maintenance key, even if that chunk has itself left the view.
            if(cursor>0&&(cursor>active.size()||active.get(cursor-1)!=lastServed)) {
                int index=java.util.Collections.binarySearch(active,lastServed);
                cursor=index<0?~index:index+1;
            }
            if(cursor>=active.size()) {
                cursor=0;
                loadedEarly.clear();
            }
            int end=Math.min(active.size(),cursor+maintenanceBudget(active.size()));
            var due=new LinkedHashSet<Long>();
            while(cursor<end)due.add(active.get(cursor++));
            if(cursor>0)lastServed=active.get(cursor-1);
            // Take at most two keys already waiting. Retries go to the back for a
            // later tick. Merge a coincident maintenance turn into the same visit.
            int count=Math.min(RETRIES,pending.size());
            for(int i=0;i<count;i++) {
                var next=pending.pollFirstEntry();
                if(next==null)break;
                long key=next.getKey();
                boolean scheduled=due.remove(key);
                boolean generatedPass=next.getValue()||(scheduled&&!loadedEarly.remove(key));
                if(next.getValue()&&!scheduled&&cursor<active.size())loadedEarly.add(key);
                if(visit.thaw(ChunkPos.getX(key),ChunkPos.getZ(key),generatedPass))request(key,false);
            }
            for(long key:due) {
                pending.remove(key);
                waiting.remove(key);
                if(visit.thaw(ChunkPos.getX(key),ChunkPos.getZ(key),!loadedEarly.remove(key)))request(key,false);
            }
            if(cursor>=active.size()) {
                cursor=0;
                loadedEarly.clear();
            }
        }
    }

    // A warm step on the way to a cold clock target is not a thaw visit.
    // Plain generated layers must wait for the same clock as plant and partial-block snow.
    static boolean generatedThawTurn(boolean scheduled,long pendingTicks) {
        return scheduled&&pendingTicks==0;
    }

    static int maintenanceBudget(int loadedChunks) {
        return loadedChunks<=0?0:Math.min(4,Math.max(1,(loadedChunks+1199)/1200));
    }

    static boolean containsWeatherCover(net.minecraft.world.level.chunk.LevelChunkSection[] sections) {
        for(var section:sections)if(section.maybeHas(state->state.is(WorldgenContent.SURFACE_SNOW)
                ||SurfaceFrostBlock.weatherOwned(state)||state.is(WorldgenContent.SEASONAL_ICE)
                ||PowderSnowLayerBlock.isLayer(state)||SnowloggedVegetationBlock.isSnowlogged(state)))return true;
        return false;
    }

    /** True asks for another bounded replay pass; no pass requests or loads a chunk. */
    private static boolean thaw(ServerLevel level,int cx,int cz,boolean generatedPass) {
        if(SurfaceSnowMigrationRuntimeGate.mode(level)==SurfaceSnowMigrationRuntimeGate.Mode.FROZEN)return true;
        var generator=(PlanetChunkGenerator)level.getChunkSource().getGenerator();
        PlanetModel model=generator.model();
        var clock=WeatherClockService.observe(level);long now=clock.canonicalProcessedTick();
        var powder=level.getDataStorage().computeIfAbsent(PowderSnowLayerSavedData.TYPE);
        var chunk=level.getChunkSource().getChunkNow(cx,cz);
        if(chunk==null)return false;
        boolean iceMore=SeasonalIceService.review(level,model,chunk,clock);
        var covers=surfaceCover(level,model,chunk,clock.source().modelFingerprint(),powder);
        cleanupPowderOrphans(level,chunk,clock.source().modelFingerprint(),powder);
        boolean pending=thawPowder(level,model,clock.source().modelFingerprint(),chunk,powder)||iceMore;
        if(covers.isEmpty())return pending;
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);
        var markers=level.getDataStorage().computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE);
        var storm=level.getDataStorage().computeIfAbsent(SurfaceStormSnowSavedData.TYPE);
        boolean markerModelMatches=markers.initialized()
                &&markers.state().modelFingerprint()==clock.source().modelFingerprint();
        var calendar=AtmosphereService.calendar(level,clock);
        var cache=new HashMap<Integer,ThermalHistory>();
        // LW-31: the current sample reads the climate plus the atmosphere's surface anomaly (0 where it does not serve).
        Function<Integer,ThermalHistory> sample=cell->thermalHistory(model,cell,now,clock.sunOffsetTicks(),
                SurfaceAir.frame(level,model,cell,clock).anomalyC(),calendar);
        IntFunction<ThermalHistory> warmth=cell->cache.computeIfAbsent(cell,sample);
        var foreignRemoved=new HashMap<Integer,Set<Long>>();
        WeatherLoggedCoverAccess.MaintenanceBatch melt=null;
        for(var cover:covers) {
            if(!cover.snow()) {
                if(settledWarmth(model,cover,warmth)) {
                    var state=level.getBlockState(cover.pos());
                    if(state.is(WorldgenContent.SEASONAL_ICE)) {
                        if(SeasonalIceService.iceClockReady(clock))
                            WorldgenContent.SEASONAL_ICE.meltSeasonally(level,cover.pos());
                    }
                    else if(SurfaceFrostBlock.weatherOwned(state))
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
            if(!generatedThawTurn(generatedPass,clock.pendingTicks()))continue;
            var entry=cover.attachment();
            if(entry!=null) {
                // A saved attachment can outlast its snow marker. Even the last layer under a new
                // roof must thaw. Use the generated-snow cadence and wait out any clock backlog.
                if(unmarkedSnowCover(entry,markers,storm,clock.source().modelFingerprint(),cover.cell(),clock.pendingTicks())
                        &&settledGeneratedWarmth(model,cover,boundary,warmth)) {
                    if(melt==null)melt=WeatherLoggedCoverAccess.maintenanceBatch(level,chunk);
                    if(melt.get(cover.pos())==entry) {
                        if(entry.layers()==1)melt.remove(cover.pos());
                        else melt.put(cover.pos(),entry.withLayers(entry.layers()-1));
                    }
                }
                continue;
            }
            var generated=level.getBlockState(cover.pos());
            // The plant and its snow depth are stored in the chunk. If the separate marker
            // is missing, a dry target of zero can neither adopt nor clear its last layer.
            if(SnowloggedVegetationBlock.isSnowlogged(generated)) {
                int target=unmarkedPlantTarget(SnowloggedVegetationBlock.kind(generated),SnowloggedVegetationBlock.layers(generated),
                        cover.pos().asLong(),markers,storm,clock.source().modelFingerprint(),cover.cell(),clock.pendingTicks());
                if(target>=0&&settledGeneratedWarmth(model,cover,boundary,warmth))
                    SnowloggedVegetationBlock.meltUnmarkedLayer(level,cover.pos(),target);
                continue;
            }
            if(generated.is(WorldgenContent.SURFACE_SNOW)
                    &&settledGeneratedWarmth(model,cover,boundary,warmth)) {
                // Melt one layer per pass, never a whole drift in one step; the last layer is removed (no drops, no effect).
                if(generated.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)>1)
                    level.setBlock(cover.pos(),generated.setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS,
                            generated.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)-1),
                            net.minecraft.world.level.block.Block.UPDATE_ALL);
                else if(removeOwned(level,cover.pos()))storm.retire(cover.pos().asLong());
            }
        }
        if(melt!=null)melt.commit();
        if(!foreignRemoved.isEmpty())retire(markers,foreignRemoved,markers.state().modelFingerprint());
        if(SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.SPARSE
                ||!markerModelMatches)return pending;
        var marked=new ArrayList<Cover>();var selected=new LinkedHashSet<Integer>();
        for(var cover:covers)if(cover.snow()) {
            if(owned(markers,cover)) {
                marked.add(cover);selected.add(cover.cell());
            }
        }
        if(marked.isEmpty())return pending;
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
        if(router==null||router.modeAt(0)!=PrecipitationRouter.Mode.LEDGER)return pending;
        var source=new SurfaceSnowService.Source(clock.source().modelFingerprint(),SurfaceSnowService.sourceId(router));
        SurfaceSnowService.DaySource dry=(cell,dayStart)->SurfaceSnowService.dryDay(model,cell,dayStart,dayStart+Year.TICKS_A_DAY);
        var advance=replay(snow,source,now,cells,router,dry,SurfaceSnowService.routedSource(level,model,router,dry));
        if(advance==null) {
            // A saved ledger can outlive the atmosphere run. No amount of surface scanning
            // can supply its missing forcing. Ice and powder still get their normal retries.
            if(!pending)visits(level).awaitLedger(chunk.getPos().pack());
            return pending;
        }
        var removed=new HashMap<Integer,Set<Long>>();
        var swept=SurfaceSnowProjectionService.thawSurface(level,chunk.getPos().pack(),powder,clock.source().modelFingerprint());
        for(var cover:marked) {
            if(!cells.contains(cover.cell()))continue;
            var owned=markers.state().cells().get(cover.cell());var physical=snow.cells().get(cover.cell());
            boolean stale=physical==null||physical.sourceIdentity()!=owned.sourceIdentity();
            boolean empty=!stale&&physical.nextWeatherTick()>=boundary
                    &&thawLayers(model.grid,snow.cells()::get,cover.cell(),physical,cover.pos(),clock.source().modelFingerprint())==0
                    &&storm.floor(clock.source().modelFingerprint(),cover.cell(),cover.pos().asLong())==0;
            if(retireMarked(stale,empty&&settledWarmth(model,cover,warmth),cover.pos(),swept)
                    &&removeOwned(level,cover.pos())) {
                storm.retire(cover.pos().asLong());
                removed.computeIfAbsent(cover.cell(),ignored->new HashSet<>()).add(cover.pos().asLong());
            }
        }
        if(!removed.isEmpty())retire(markers,removed,clock.source().modelFingerprint());
        return pending||moreCells||advance.remainingDays()>0;
    }

    // A warm chunk visit must not strip an entire drift ahead of the one-layer live sweep.
    // Keep catch-up outside that sweep and always retire stale source identities.
    static boolean retireMarked(boolean stale,boolean warmAndEmpty,BlockPos pos,Predicate<BlockPos> swept) {
        return stale||warmAndEmpty&&(swept==null||!swept.test(pos));
    }

    /**
     * The layers the projection would draw at a marked block from the stored snowpack: the same {@link SnowDepthField} the
     * projection uses (blended over the four surrounding cell centres, one drift salt for the level), so the two never
     * disagree by a layer. A neighbour with no stored state carries no weight.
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

    private static boolean thawPowder(ServerLevel level,PlanetModel model,long fingerprint,LevelChunk chunk,
                                      PowderSnowLayerSavedData powder) {
        // Time-based rotation can keep hitting the same 64 columns. Request another
        // immediate visit only until the current snapshot has been checked once.
        var review=POWDER_REVIEWS.get(chunk);
        if(review==null) {
            review=powder.beginReview(chunk.getPos().x(),chunk.getPos().z());
            if(review==null)return false;
        }
        boolean more=review.advance(powder,(packed,column)->{
            BlockPos base=BlockPos.of(packed);
            boolean compatible=powder.compatible(fingerprint)
                    &&model.grid.cellAt(base.getX(),base.getZ())==column.cell();
            if(!compatible||!SurfaceSnowProjectionService.matchesPowder(level,base,column)) {
                SurfaceSnowProjectionService.retirePowder(level,base,column);
                powder.remove(packed);
            }
            // Historical decay and natural melt remain the responsibility of applyPowder.
        });
        if(more)POWDER_REVIEWS.put(chunk,review);
        else POWDER_REVIEWS.remove(chunk);
        return more;
    }

    /**
     * Chunk palettes can outlive a level SavedData write across a crash. These two custom state families have no item
     * or non-weather producer, so an exact state absent from the ownership index is an interrupted-write orphan.
     */
    private static void cleanupPowderOrphans(ServerLevel level,LevelChunk chunk,long fingerprint,
                                             PowderSnowLayerSavedData powder) {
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

    static boolean unmarkedSnowCover(WeatherLoggedCoverData.Entry entry,SurfaceSnowMarkerSavedData markers,
                                      SurfaceStormSnowSavedData storm,long fingerprint,int cell,long pendingTicks) {
        return entry.natural()&&entry.kind()==WeatherLoggedCoverData.Kind.SNOW
                &&unclaimed(entry.position(),markers,storm,fingerprint,cell,pendingTicks);
    }

    /** Negative leaves the plant alone. Zero restores the recorded vanilla plant. */
    static int unmarkedPlantTarget(SnowloggedVegetationBlock.Kind kind,int layers,long position,
                                   SurfaceSnowMarkerSavedData markers,SurfaceStormSnowSavedData storm,
                                   long fingerprint,int cell,long pendingTicks) {
        return kind==SnowloggedVegetationBlock.Kind.SNOW&&layers>=1&&layers<=8
                &&unclaimed(position,markers,storm,fingerprint,cell,pendingTicks)?layers-1:-1;
    }

    private static boolean unclaimed(long position,SurfaceSnowMarkerSavedData markers,SurfaceStormSnowSavedData storm,
                                     long fingerprint,int cell,long pendingTicks) {
        return pendingTicks==0&&markers.ownerCell(position).isEmpty()&&storm.floor(fingerprint,cell,position)==0;
    }

    // A chunk attachment can survive a lost powder ledger write just like a palette layer.
    // Never consult a neighbouring chunk or retire a player cover from this snapshot.
    static boolean orphanPowderCover(WeatherLoggedCoverData.Entry entry,ChunkPos chunk,long fingerprint,
                                     PowderSnowLayerSavedData powder) {
        if(!entry.natural()||entry.kind()!=WeatherLoggedCoverData.Kind.POWDER)return false;
        long key=entry.position();
        return (BlockPos.getX(key)>>4)==chunk.x()&&(BlockPos.getZ(key)>>4)==chunk.z()
                &&powder.ownerBase(fingerprint,key).isEmpty();
    }

    private static List<Cover> surfaceCover(ServerLevel level,PlanetModel model,LevelChunk chunk,long fingerprint,
                                            PowderSnowLayerSavedData powder) {
        var found=new LinkedHashMap<Long,Cover>();
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();
        WeatherLoggedCoverAccess.MaintenanceBatch cleanup=null;
        for(var entry:WeatherLoggedCoverAccess.entries(chunk)) {
            if(orphanPowderCover(entry,chunk.getPos(),fingerprint,powder)) {
                if(cleanup==null)cleanup=WeatherLoggedCoverAccess.maintenanceBatch(level,chunk);
                var pos=BlockPos.of(entry.position());
                if(cleanup.get(pos)==entry)cleanup.remove(pos);
            } else if(entry.natural()&&entry.kind()==WeatherLoggedCoverData.Kind.SNOW) {
                var pos=BlockPos.of(entry.position());
                if((pos.getX()>>4)==cx&&(pos.getZ()>>4)==cz&&WeatherLoggedCoverAccess.get(level,pos)==entry)
                    found.put(entry.position(),new Cover(pos,model.grid.cellAt(pos.getX(),pos.getZ()),true,entry));
            }
        }
        if(cleanup!=null)cleanup.commit();
        // Join and maintenance visits also reach bare chunks. Attachments above
        // can exist without a matching block, so only skip the column scan.
        if(!containsWeatherCover(chunk.getSections()))return List.copyOf(found.values());
        for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++) {
            int x=(cx<<4)+dx,z=(cz<<4)+dz;
            int floor=Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            int exposed=Heights.free(level,Heightmap.Types.WORLD_SURFACE,x,z);
            int cell=model.grid.cellAt(x,z);
            for(int at:coverHeights(floor,exposed)) {
                var pos=new BlockPos(x,at,z);var state=level.getBlockState(pos);
                if(SnowloggedVegetationBlock.isSnowlogged(state)) {
                    var anchor=SnowloggedVegetationBlock.anchor(pos,state);
                    if(!anchor.equals(pos)){pos=anchor;state=level.getBlockState(pos);}
                }
                long key=pos.asLong();
                if(state.is(WorldgenContent.SURFACE_SNOW)||SnowloggedVegetationBlock.isSnowlogged(state)
                        &&SnowloggedVegetationBlock.kind(state)==SnowloggedVegetationBlock.Kind.SNOW)
                    found.put(key,new Cover(pos,cell,true));
                else if(SurfaceFrostBlock.weatherOwned(state))found.put(key,new Cover(pos,cell,false));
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

    private static boolean settledWarmth(PlanetModel model,Cover cover,IntFunction<ThermalHistory> warmth) {
        int cell=cover.cell();
        var history=warmth.apply(cell);
        double elevation=ThermometerReading.elevationAboveClimate(model,cell,cover.pos().getY());
        double lapse=elevation*PlanetModel.LAPSE_PER_METRE
                *org.realisticworldgen.planet.SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        return WeatherThawExposure.aboveFreezing(history.current()-lapse);
    }

    private static boolean settledGeneratedWarmth(PlanetModel model,Cover cover,long boundary,IntFunction<ThermalHistory> warmth) {
        if(boundary<2*Year.TICKS_A_DAY)return false;
        var history=warmth.apply(cover.cell());
        double elevation=ThermometerReading.elevationAboveClimate(model,cover.cell(),cover.pos().getY());
        double lapse=elevation*PlanetModel.LAPSE_PER_METRE
                *org.realisticworldgen.planet.SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        return settledGeneratedWarmth(boundary,history.current()-lapse,history.previous()-lapse,history.before()-lapse);
    }

    static ThermalHistory thermalHistory(PlanetModel model,int cell,long now,long sunOffset,double anomalyC,
                                         SeasonCalendar calendar) {
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        double current=siteCelsius(SurfaceMicroclimate.sampleAtSeason(model,p[0],p[1],now,sunOffset,
                calendar.seasonTick(now),0,0).surfaceCelsius(),anomalyC);
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);
        double previous=boundary>=Year.TICKS_A_DAY?dayMean(model,p,boundary-Year.TICKS_A_DAY,calendar):Double.NaN;
        double before=boundary>=2*Year.TICKS_A_DAY?dayMean(model,p,boundary-2*Year.TICKS_A_DAY,calendar):Double.NaN;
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

    private static double dayMean(PlanetModel model,double[] p,long dayStart,SeasonCalendar calendar) {
        // These are completed weather days. A rate change or a lock can lie between the two samples.
        long morning=dayStart+6_000,night=dayStart+18_000;
        return (SurfaceMicroclimate.sampleAtSeason(model,p[0],p[1],morning,0,calendar.seasonTick(morning),0,0).surfaceCelsius()
                +SurfaceMicroclimate.sampleAtSeason(model,p[0],p[1],night,0,calendar.seasonTick(night),0,0).surfaceCelsius())*.5;
    }
}
