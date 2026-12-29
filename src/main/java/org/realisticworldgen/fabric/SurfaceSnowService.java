package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.realisticworldgen.planet.AtmosphereInputs;
import org.realisticworldgen.planet.CellPrecipitation;
import org.realisticworldgen.planet.LedgerSnowForcing;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowClimatology;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosStatics;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;

/** Server-thread owner of cell-average surface SWE. It reads loaded-chunk presence but never requests a chunk. */
public final class SurfaceSnowService {
    public static final int INTERVAL_TICKS=1,CHUNK_RADIUS=2,MAX_CHUNK_CHECKS=256,MAX_CELLS=32,MAX_CATCHUP_CELLS_PER_TICK=2,
            MAX_CHUNK_CELL_MAPS_PER_TICK=64,MAX_DAYS_PER_CELL=Year.DAYS,MAX_SLICES_PER_CELL=48;
    /** The ledger slice length (one twentieth of a weather day); a LEDGER sparse cursor is always a multiple of it. */
    static final long SLICE_TICKS=1_200L;
    static final String CONSUMER="surface_snow_sparse";
    private static final SurfaceSnowBudget.Policy POLICY=SurfaceSnowBudget.Policy.temperate();

    record Source(long modelFingerprint,long forcingPolicyId) {}
    record Day(CellPrecipitation precipitation,double meanSurfaceCelsius) {
        Day {if(precipitation==null||!Double.isFinite(meanSurfaceCelsius))throw new IllegalArgumentException("invalid snow day");}
    }
    @FunctionalInterface interface DaySource {Day day(int cell,long dayStart);}
    @FunctionalInterface interface CellCandidate {Integer cell(int candidate);}
    record Advance(int initializedCells,int advancedDays,long remainingDays,boolean changed,long drySubstitutedTicks) {
        Advance(int initializedCells,int advancedDays,long remainingDays,boolean changed) {
            this(initializedCells,advancedDays,remainingDays,changed,0);
        }
    }
    /** One closed ledger slice of one model cell: its deposit and its slice-mean column temperature. */
    @FunctionalInterface interface SliceSource {Day day(int cell,LedgerSlice slice);}
    /** A dry span (a fallback GAP, or a slice the ledger already dropped): no deposit, the climatological mean. */
    @FunctionalInterface interface DrySource {Day day(int cell,long fromTick,long toTick);}
    /** What the router-aware advance reads: the router, the day source (never read: a router holds no day-source segment), the ledger's slices and the dry fallback. */
    record Routed(PrecipitationRouter router,DaySource catalog,SliceSource slices,DrySource dry,LongSupplier firstRetainedTick,
                  SeedSource seed) {
        Routed {
            if(router==null||catalog==null||slices==null||dry==null||firstRetainedTick==null)
                throw new IllegalArgumentException("incomplete routed snow source");
        }
        /** No climatological start: a new cell starts empty at the start of its replay (the older behaviour). */
        Routed(PrecipitationRouter router,DaySource catalog,SliceSource slices,DrySource dry,LongSupplier firstRetainedTick) {
            this(router,catalog,slices,dry,firstRetainedTick,null);
        }
    }
    /**
     * The snowpack a new cell carries at the tick where its real record begins (a new world, or the oldest slice the ledger
     * still holds): {@code empty} is the cell's empty state at that tick, the answer its climatological start.
     */
    @FunctionalInterface interface SeedSource {SurfaceSnowBudget.State seed(int cell,SurfaceSnowBudget.State empty);}
    private static final List<int[]> NEAR_FIRST=offsets();
    private static final Map<ServerLevel,CellCache> CELL_CACHE=new WeakHashMap<>();
    private static final Map<ServerLevel,ConsumerView> CONSUMERS=new WeakHashMap<>();
    private static final Map<ServerLevel,Ledger> LEDGERS=new WeakHashMap<>();
    private static final Map<ServerLevel,DryTally> DRY=new WeakHashMap<>();
    /** Cells of chunks the send gate is holding (CL-2 step 2): visited before the round robin, bounded, newest never starves. */
    private static final Map<ServerLevel,LinkedHashSet<Integer>> DEMAND=new WeakHashMap<>();
    static final int MAX_DEMANDED_CELLS=4_096;
    /** The wall-clock budget of one snow tick; the visits stop after the group that crosses it. */
    static final long TICK_BUDGET_NANOS=2_000_000L;
    static final int VISIT_GROUP=4;
    /** Minimum wall-clock gap between two dry-credit log lines of one level. */
    static final long DRY_LOG_INTERVAL_NANOS=60_000_000_000L;
    /**
     * Per-level running total of snow ticks credited dry (dropped ledger slices and fallback GAPs), summed over cells.
     * {@link #record} adds one routed call's count and says whether it should be logged: the first loss, then at most
     * once per interval, so a long outage cannot flood the log while the total stays exact.
     */
    static final class DryTally {
        private long total,lastLoggedNanos;private boolean logged;
        synchronized boolean record(long dryTicks,long nowNanos,long intervalNanos) {
            if(dryTicks<=0)return false;
            total+=dryTicks;
            if(logged&&nowNanos-lastLoggedNanos<intervalNanos)return false;
            logged=true;lastLoggedNanos=nowNanos;return true;
        }
        synchronized long total() {return total;}
    }
    /** Ticks (cell ticks, summed over cells) this level has credited dry since startup, for hydrology reports. */
    public static long drySubstitutedTotal(ServerLevel level) {
        var tally=DRY.get(level);return tally==null?0:tally.total();
    }
    /** Server-thread view the router manager reads at the start of a save: the oldest sparse cursor, bounded to two days. */
    private static final class ConsumerView {
        SurfaceSnowSavedData data;long now;
        long cursor() {
            long min=Long.MAX_VALUE;
            if(data!=null)for(var state:data.cells().values())min=Math.min(min,state.nextWeatherTick());
            long floor=Math.max(0,now-2*Year.TICKS_A_DAY);
            return min==Long.MAX_VALUE?now-Math.floorMod(now,SLICE_TICKS):Math.max(min,floor);
        }
    }
    private static final class Ledger {
        final AtmosStatics statics;final PlanetModel model;final LedgerSnowForcing forcing;
        final Map<Long,LedgerSnowForcing.Lookup> lookups=new LinkedHashMap<>();
        Ledger(AtmosStatics statics,PlanetModel model) {
            this.statics=statics;this.model=model;this.forcing=LedgerSnowForcing.of(statics,model);
        }
        LedgerSnowForcing.Lookup lookup(LedgerSlice slice) {
            var found=lookups.get(slice.startTick());
            if(found==null||found.toTick()!=slice.endTick()) {
                if(lookups.size()>=4)lookups.remove(lookups.keySet().iterator().next());
                found=forcing.lookup(slice);lookups.put(slice.startTick(),found);
            }
            return found;
        }
    }
    private static final class CellCache {
        PlanetModel model;
        final Map<Long,int[]> chunks=new LinkedHashMap<>();
    }

    private SurfaceSnowService() {}

    /** The send gate asks for these cells to be caught up first (a held chunk's represented cells). */
    static void demand(ServerLevel level,int[] cells) {
        var wanted=DEMAND.computeIfAbsent(level,ignored->new LinkedHashSet<>());
        addDemand(wanted,cells,MAX_DEMANDED_CELLS);
    }

    /** Adds cells to a demand set that never grows past {@code cap}; already demanded cells keep their place. */
    static void addDemand(LinkedHashSet<Integer> wanted,int[] cells,int cap) {
        for(int cell:cells) {if(wanted.size()>=cap)return;wanted.add(cell);}
    }

    /**
     * The cells one tick visits (CL-2 step 2): the held chunks' demanded cells first, then the round-robin cells, no duplicates,
     * at most {@code max}. The round-robin cells keep their room, so the demand cannot starve the rotation.
     */
    static List<Integer> selectCells(Collection<Integer> demanded,List<Integer> roundRobin,int max) {
        if(demanded==null||roundRobin==null||max<1)throw new IllegalArgumentException("invalid snow cell selection");
        var picked=new LinkedHashSet<Integer>();
        int demandRoom=Math.max(0,max-Math.min(roundRobin.size(),max));
        for(int cell:demanded) {if(picked.size()>=demandRoom)break;picked.add(cell);}
        for(int cell:roundRobin) {if(picked.size()>=max)break;picked.add(cell);}
        return List.copyOf(picked);
    }

    public static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"SurfaceSnowService",level.getGameTime(),()->{
            if(level.players().isEmpty())return;
            tick(level);
        }));
    }

    static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        if(SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.SPARSE)return;
        var clock=WeatherClockService.observe(level);long now=clock.canonicalProcessedTick();
        var router=PrecipitationRouterService.router(level);
        // The atmosphere ledger is the only weather: a level whose router does not answer LEDGER from tick 0 (off-planet, a
        // cube GAP-from-0, a saved router that the version check refuses) keeps its snowpack read-only.
        if(router==null||router.modeAt(0)!=PrecipitationRouter.Mode.LEDGER)return;
        var model=generator.model();var active=activeLoadedCells(level,model);
        if(active.isEmpty())return;
        var data=level.getDataStorage().computeIfAbsent(SurfaceSnowSavedData.TYPE);
        long modelFingerprint=clock.source().modelFingerprint();
        var source=new Source(modelFingerprint,sourceId(router));
        registerConsumer(level,data,now);
        // The one-visit-a-tick catch-up goes to the cells that are behind: a cell already at the current slice needs no visit,
        // and rotating through thousands of ready cells would leave a new chunk's cells waiting past the send gate.
        var cells=selectCells(takeDemanded(level,active,data,now),
                catchupSlice(behind(active,data,now),level.getGameTime(),MAX_CATCHUP_CELLS_PER_TICK),MAX_CELLS);
        if(cells.isEmpty())return;
        // One authority per tick: the ledger slices come from the router, a GAP or a dropped slice is credited dry.
        var routedSource=routedSource(level,model,router,(cell,dayStart)->dryDay(model,cell,dayStart,dayStart+Year.TICKS_A_DAY));
        if(routedSource==null)return;
        // The visits go in small groups and stop after the group that crosses the tick budget (the demand set refills them).
        long started=System.nanoTime(),dry=0;int visited=0;
        for(int from=0;from<cells.size();from+=VISIT_GROUP) {
            if(from>0&&System.nanoTime()-started>TICK_BUDGET_NANOS)break;
            var group=cells.subList(from,Math.min(cells.size(),from+VISIT_GROUP));
            dry+=advance(data,source,now,group,routedSource).drySubstitutedTicks();visited+=group.size();
        }
        if(dry>0) {
            var tally=DRY.computeIfAbsent(level,ignored->new DryTally());
            if(tally.record(dry,System.nanoTime(),DRY_LOG_INTERVAL_NANOS))
                RealisticWorldgen.LOGGER.info("Surface snow credited {} cell-ticks dry in this pass ({} cells, canonical tick {}, router GAP ticks {}); running total {} for this level (dropped ledger slices or a GAP segment)",
                        dry,visited,now,router.gapTicksCredited(),tally.total());
        }
    }

    /**
     * The snowpack source identity: the router's lineage. Only a LEDGER-from-0 router has one (the catalog bridge's policy id
     * is gone), so any other router, or none, is refused with an exception.
     */
    static long sourceId(PrecipitationRouter router) {
        if(router!=null&&router.modeAt(0)==PrecipitationRouter.Mode.LEDGER)return router.identity();
        throw new IllegalStateException("snow source without a ledger router");
    }

    /** The router-aware source of one level (ledger slices from the live ledger), or null while its statics are not ready. */
    static Routed routedSource(ServerLevel level,PlanetModel model,PrecipitationRouter router,DaySource catalog) {
        var ledger=ledger(level,model);
        if(ledger==null&&hasLedgerSegment(router))return null;
        var view=AtmosphereService.ledgerView(level);
        long origin=PrecipitationRouterService.ledgerOriginTick(level);
        var calendar=AtmosphereService.calendar(level,WeatherClockService.observe(level));
        return new Routed(router,catalog,
                (cell,slice)->{var day=ledger.lookup(slice).day(cell);return new Day(day.precipitation(),day.meanSurfaceCelsius());},
                (cell,from,to)->dryDay(model,cell,from,to,calendar),()->dryHorizon(view==null?-1:view.firstRetainedTick(),origin),
                (cell,empty)->climatologicalStart(model,cell,empty,calendar));
    }

    /**
     * The first tick the ledger can ever show (CL-2 step 3): before the atmosphere's ledger view exists (its spin-up) the level's
     * recorded ledger origin stands in, because nothing before it can have fallen; with the view it is the later of the view's
     * oldest retained tick and the origin. An origin of 0 (a world saved before the field existed) is today's behaviour.
     * {@code viewFirstRetained} is negative while there is no view.
     */
    static long dryHorizon(long viewFirstRetained,long ledgerOriginTick) {
        long origin=Math.max(0,ledgerOriginTick);
        return viewFirstRetained<0?origin:Math.max(viewFirstRetained,origin);
    }

    // Mean of max(0,sin(2*pi*day)) over one day is 1/pi. Sample at that irradiance
    // once per synthetic step so a two-day stride cannot repeat noon or night for two years.
    private static final long MEAN_SUN_TICK=Math.round(Year.TICKS_A_DAY*Math.asin(1/Math.PI)/(2*Math.PI));

    /** The cell's snowpack at {@code empty}'s tick from its climate and the point of the year (zero for warm cells). */
    static SurfaceSnowBudget.State climatologicalStart(PlanetModel model,int cell,SurfaceSnowBudget.State empty,
                                                         SeasonCalendar calendar) {
        // Anchor the two synthetic climate years at the recorded season. Mapping each synthetic
        // step would shorten the spin-up or freeze it on a locked date. Keep the real cursor.
        long at=empty.nextWeatherTick();
        long shift=Math.floorMod(calendar.seasonTick(at),Year.TICKS)-Math.floorMod(at,Year.TICKS);
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        return SurfaceSnowClimatology.seed(POLICY,empty,AtmosphereInputs.annualRainMm(model.moisture(cell)),
                tick->{
                    long date=tick+shift;
                    long offset=Math.floorMod(MEAN_SUN_TICK-date,Year.TICKS_A_DAY);
                    return SurfaceMicroclimate.sampleWithSunOffset(model,p[0],p[1],date,offset,0,0).surfaceCelsius();
                });
    }

    private static void registerConsumer(ServerLevel level,SurfaceSnowSavedData data,long now) {
        var view=CONSUMERS.get(level);
        if(view==null) {
            var created=new ConsumerView();CONSUMERS.put(level,created);view=created;
            PrecipitationRouterService.registerConsumer(level,CONSUMER,created::cursor);
        }
        view.data=data;view.now=now;
    }

    /** The ledger snow forcing of one level for the full-field owner (LW-11); null while the atmosphere statics are not ready. */
    static LedgerSnowForcing ledgerForcing(ServerLevel level,PlanetModel model) {
        var ledger=ledger(level,model);return ledger==null?null:ledger.forcing;
    }

    private static Ledger ledger(ServerLevel level,PlanetModel model) {
        var statics=AtmosphereService.staticsOf(level);if(statics==null)return null;
        var cached=LEDGERS.get(level);
        if(cached==null||cached.statics!=statics||cached.model!=model) {
            if(statics.modelCount()!=model.grid.count)return null;
            cached=new Ledger(statics,model);LEDGERS.put(level,cached);
        }
        return cached;
    }

    /** True when the level has a router: the router-aware path is the only path. */
    static boolean routed(PrecipitationRouter router) {
        if(router==null)return false;
        return true;
    }
    private static boolean hasLedgerSegment(PrecipitationRouter router) {
        for(var segment:router.segments())if(segment.mode()==PrecipitationRouter.Mode.LEDGER)return true;
        return false;
    }

    /**
     * The slice's per-cell Day exactly as the router-aware commit reads it, or null while the statics are not ready. The
     * visible-snow projection (P3-7) uses it so a closed slice shown early is the very water the pack commits later.
     */
    static Day ledgerSliceDay(ServerLevel level,PlanetModel model,int cell,LedgerSlice slice) {
        var ledger=ledger(level,model);if(ledger==null)return null;
        var day=ledger.lookup(slice).day(cell);return new Day(day.precipitation(),day.meanSurfaceCelsius());
    }

    static Day dryDay(PlanetModel model,int cell,long from,long to) {
        return dryDay(model,cell,from,to,SeasonCalendar.identity());
    }

    static Day dryDay(PlanetModel model,int cell,long from,long to,SeasonCalendar calendar) {
        long mid=from+(to-from)/2;
        return new Day(new CellPrecipitation(0,0),dryCelsius(model,cell,mid,calendar.seasonTick(mid)));
    }

    static double dryCelsius(PlanetModel model,int cell,long mid,long seasonTick) {
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        return SurfaceMicroclimate.sampleAtSeason(model,p[0],p[1],mid,0,seasonTick,0,0).surfaceCelsius();
    }

    /**
     * Takes (and removes) the demanded cells that are still in the loaded view and still behind, at most {@link #MAX_CELLS};
     * demanded cells that left the view or are already caught up are dropped.
     */
    private static List<Integer> takeDemanded(ServerLevel level,List<Integer> active,SurfaceSnowSavedData data,long now) {
        var wanted=DEMAND.get(level);if(wanted==null||wanted.isEmpty())return List.of();
        var inView=new java.util.HashSet<>(active);var taken=new ArrayList<Integer>();
        long limit=now-Math.floorMod(now,SLICE_TICKS);var states=data.cells();
        for(var it=wanted.iterator();it.hasNext()&&taken.size()<MAX_CELLS;) {
            int cell=it.next();it.remove();
            var state=states.get(cell);
            if(inView.contains(cell)&&(state==null||state.nextWeatherTick()<limit))taken.add(cell);
        }
        return taken;
    }

    /** The cells with no state yet, or whose cursor is before the last closed slice boundary. */
    static List<Integer> behind(List<Integer> cells,SurfaceSnowSavedData data,long canonicalNow) {
        long limit=canonicalNow-Math.floorMod(canonicalNow,SLICE_TICKS);var states=data.cells();
        var out=new ArrayList<Integer>();
        for(int cell:cells) {var state=states.get(cell);if(state==null||state.nextWeatherTick()<limit)out.add(cell);}
        return out;
    }

    static List<Integer> catchupSlice(List<Integer> cells,long tick,int limit) {
        if(cells==null||tick<0||limit<1)throw new IllegalArgumentException("invalid snow catch-up slice");
        if(cells.size()<=limit)return cells;
        int start=(int)Math.floorMod(tick*limit,cells.size());var out=new ArrayList<Integer>(limit);
        for(int n=0;n<limit;n++)out.add(cells.get((start+n)%cells.size()));return List.copyOf(out);
    }

    /** Distinct model cells represented anywhere in the lifecycle-tracked loaded player view. */
    static List<Integer> activeLoadedCells(ServerLevel level,PlanetModel model) {
        var active=LoadedSnowChunks.activeView(level);var cache=CELL_CACHE.computeIfAbsent(level,ignored->new CellCache());
        if(cache.model!=model){cache.model=model;cache.chunks.clear();}
        cache.chunks.keySet().retainAll(new java.util.HashSet<>(active));var cells=new LinkedHashSet<Integer>();
        int mappedNow=0;
        for(long key:active){var mapped=cache.chunks.get(key);
            if(mapped==null&&mappedNow++<MAX_CHUNK_CELL_MAPS_PER_TICK){mapped=chunkCells(model,ChunkPos.getX(key),ChunkPos.getZ(key));cache.chunks.put(key,mapped);}
            if(mapped==null)continue;
            for(int cell:mapped)cells.add(cell);}
        return List.copyOf(cells);
    }

    /** Exact 16x16 mapping handles ordinary cell boundaries and nonlinear cube-atlas seams. */
    static int[] chunkCells(PlanetModel model,int chunkX,int chunkZ) {
        if(model==null)throw new IllegalArgumentException("missing snow model");
        return chunkCells(chunkX,chunkZ,(x,z)->model.grid.cellAt(x,z));
    }

    static int[] chunkCells(int chunkX,int chunkZ,java.util.function.IntBinaryOperator cellAt) {
        if(cellAt==null)throw new IllegalArgumentException("missing snow cell mapper");
        var cells=new LinkedHashSet<Integer>();int minX=chunkX<<4,minZ=chunkZ<<4;
        for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++)cells.add(cellAt.applyAsInt(minX+dx,minZ+dz));
        return cells.stream().mapToInt(Integer::intValue).toArray();
    }

    static List<Integer> distinctCells(List<Long> chunks,java.util.function.LongFunction<Integer> cellAt) {
        if(chunks==null||cellAt==null)throw new IllegalArgumentException("missing loaded-cell source");
        var cells=new LinkedHashSet<Integer>();
        for(Long key:chunks)if(key==null)throw new IllegalArgumentException("null loaded chunk");else cells.add(cellAt.apply(key));
        return List.copyOf(cells);
    }

    /**
     * Pure persisted catch-up transaction. New or incompatible cells replay at most the retained 32-day weather year.
     * New cells publish after their retained replay reaches the current boundary. An older persisted backlog advances
     * contiguously with its honest cursor and may require another scheduled visit; no day is skipped. Reading regional
     * precipitation here does not consume or credit runoff; the river service independently converts the same forcing.
     */
    static Advance advance(SurfaceSnowSavedData data,Source source,long canonicalNow,
                           Collection<Integer> selectedCells,DaySource days) {
        return advance(data,source,canonicalNow,selectedCells,days,SurfaceSnowSavedData.MAX_PERSISTED_CELLS);
    }

    static Advance advance(SurfaceSnowSavedData data,Source source,long canonicalNow,
                           Collection<Integer> selectedCells,DaySource days,int maxPersistedCells) {
        return advance(data,source,canonicalNow,selectedCells,days,maxPersistedCells,MAX_DAYS_PER_CELL);
    }

    /** A newly loaded chunk may replay one entire 32-day weather year in a bounded call. */
    static Advance advance(SurfaceSnowSavedData data,Source source,long canonicalNow,
                           Collection<Integer> selectedCells,DaySource days,int maxPersistedCells,int maxDaysPerCell) {
        if(data==null||source==null||selectedCells==null||days==null||canonicalNow<0)
            throw new IllegalArgumentException("surface snow service inputs required");
        if(maxPersistedCells<0||maxPersistedCells>SurfaceSnowSavedData.MAX_PERSISTED_CELLS)
            throw new IllegalArgumentException("invalid surface snow persistence cap");
        if(maxDaysPerCell<1||maxDaysPerCell>Year.DAYS)
            throw new IllegalArgumentException("invalid surface snow catch-up bound");
        long boundary=canonicalNow-Math.floorMod(canonicalNow,Year.TICKS_A_DAY);
        var selected=new TreeSet<Integer>();
        for(Integer cell:selectedCells)if(cell==null||cell<0)throw new IllegalArgumentException("invalid surface snow cell");else selected.add(cell);
        if(selected.size()>MAX_CELLS)throw new IllegalArgumentException("too many surface snow cells");
        var original=data.cells();LinkedHashMap<Integer,SurfaceSnowBudget.State> next=null;
        int initialized=0,advanced=0;long remaining=0;
        for(int cell:selected) {
            long historyStart=Math.max(0,boundary-Year.TICKS_A_DAY*(long)Year.DAYS);
            var expected=SurfaceSnowBudget.initial(source.modelFingerprint(),source.forcingPolicyId(),cell,POLICY,historyStart);
            var state=original.get(cell);
            if(state==null||state.sourceIdentity()!=expected.sourceIdentity()||state.nextWeatherTick()>boundary
                    ||state.nextWeatherTick()%Year.TICKS_A_DAY!=0) {
                if(state==null&&(next==null?original.size():next.size())>=maxPersistedCells)
                    continue;
                if(next==null)next=new LinkedHashMap<>(original);
                state=expected;next.put(cell,state);initialized++;
            }
            int steps=0;
            while(state.nextWeatherTick()<boundary&&steps<maxDaysPerCell) {
                long from=state.nextWeatherTick(),to=from+Year.TICKS_A_DAY;var day=days.day(cell,from);
                state=SurfaceSnowBudget.advance(POLICY,state,to,day.precipitation(),day.meanSurfaceCelsius()).state();
                steps++;advanced++;
            }
            if(steps>0) {if(next==null)next=new LinkedHashMap<>(original);next.put(cell,state);}
            remaining+=(boundary-state.nextWeatherTick())/Year.TICKS_A_DAY;
        }
        if(next!=null)data.set(next);
        return new Advance(initialized,advanced,remaining,next!=null);
    }

    /**
     * Router-aware catch-up (phase 3). Per cell the cursor walks the router's segments: a LEDGER slice is read
     * from the closed ledger slice (a cursor is then a multiple of 1,200 ticks), a GAP (and a slice the ledger has already
     * dropped) is credited dry and counted in {@link Advance#drySubstitutedTicks()}. A slice the ledger has not closed
     * yet, or that ends after {@code canonicalNow}, makes the cell wait: nothing is credited and nothing is skipped. The
     * source identity is the router's lineage and is unchanged by a switch.
     */
    static Advance advance(SurfaceSnowSavedData data,Source source,long canonicalNow,
                           Collection<Integer> selectedCells,Routed routed) {
        if(data==null||source==null||selectedCells==null||routed==null||canonicalNow<0)
            throw new IllegalArgumentException("surface snow service inputs required");
        var router=routed.router();
        long dayBoundary=canonicalNow-Math.floorMod(canonicalNow,Year.TICKS_A_DAY);
        long limit=canonicalNow-Math.floorMod(canonicalNow,SLICE_TICKS);
        var selected=new TreeSet<Integer>();
        for(Integer cell:selectedCells)if(cell==null||cell<0)throw new IllegalArgumentException("invalid surface snow cell");else selected.add(cell);
        if(selected.size()>MAX_CELLS)throw new IllegalArgumentException("too many surface snow cells");
        var original=data.cells();LinkedHashMap<Integer,SurfaceSnowBudget.State> next=null;
        int initialized=0,advanced=0;long remaining=0,dry=0;
        for(int cell:selected) {
            long historyStart=Math.max(0,dayBoundary-Year.TICKS_A_DAY*(long)Year.DAYS);
            var expected=SurfaceSnowBudget.initial(source.modelFingerprint(),source.forcingPolicyId(),cell,POLICY,historyStart);
            var state=original.get(cell);
            if(state==null||state.sourceIdentity()!=expected.sourceIdentity()||state.nextWeatherTick()>limit
                    ||state.nextWeatherTick()%SLICE_TICKS!=0) {
                if(state==null&&(next==null?original.size():next.size())>=SurfaceSnowSavedData.MAX_PERSISTED_CELLS)
                    continue;
                if(next==null)next=new LinkedHashMap<>(original);
                state=expected;
                // No record before the ledger's origin (a new world) or before the oldest slice it still holds: start from the
                // climatological pack of this cell and season, not from bare ground replayed dry.
                if(routed.seed()!=null) {
                    long retained=routed.firstRetainedTick().getAsLong(),begin=expected.nextWeatherTick();
                    if(retained>begin||begin==0) {
                        long start=retained>begin?Math.ceilDiv(retained,SLICE_TICKS)*SLICE_TICKS:begin;
                        if(start<=limit)
                            state=routed.seed().seed(cell,start==begin?expected:SurfaceSnowBudget.initial(
                                    source.modelFingerprint(),source.forcingPolicyId(),cell,POLICY,start));
                    }
                }
                next.put(cell,state);initialized++;
            }
            int steps=0;long stretch=0;
            while(steps<MAX_SLICES_PER_CELL) {
                long from=state.nextWeatherTick(),to;Day day;
                switch(router.modeAt(from)) {
                    case LEDGER -> {
                        var slice=router.slice(from);
                        if(slice!=null) {
                            to=slice.endTick();
                            if(to>limit)to=-1;
                            else {
                                // The real weather resumes: a long dry stretch before it (a /season or sleep jump left the ledger
                                // behind) is lifted to the cell's climatological pack at this point of the year.
                                if(stretch>0){state=climatic(state,routed.seed(),source,cell,stretch);stretch=0;}
                                day=routed.slices().day(cell,slice);
                                state=SurfaceSnowBudget.advance(POLICY,state,to,day.precipitation(),day.meanSurfaceCelsius()).state();}
                        } else if(from+SLICE_TICKS<=limit&&routed.firstRetainedTick().getAsLong()>from) {
                            to=from+SLICE_TICKS*dropSlices(state,from,routed.firstRetainedTick().getAsLong(),limit,router.segmentEnd(from));
                            dry+=to-from;stretch+=to-from;day=routed.dry().day(cell,from,to);
                            state=SurfaceSnowBudget.advance(POLICY,state,to,day.precipitation(),day.meanSurfaceCelsius()).state();
                        } else to=-1;
                    }
                    default -> {
                        to=Math.min(router.segmentEnd(from),limit);
                        if(to<=from)to=-1;
                        else {dry+=to-from;stretch+=to-from;day=routed.dry().day(cell,from,to);
                            state=SurfaceSnowBudget.advance(POLICY,state,to,day.precipitation(),day.meanSurfaceCelsius()).state();}
                    }
                }
                if(to<0)break;
                steps++;advanced++;
            }
            if(stretch>0)state=climatic(state,routed.seed(),source,cell,stretch);
            if(steps>0) {if(next==null)next=new LinkedHashMap<>(original);next.put(cell,state);}
            remaining+=Math.max(0,limit-state.nextWeatherTick())/Year.TICKS_A_DAY;
        }
        if(next!=null)data.set(next);
        return new Advance(initialized,advanced,remaining,next!=null,dry);
    }

    /**
     * How many dropped ledger slices one dry step covers (CL-2 step 1). A pack with water or cold content replays slice by slice
     * (1), because the dry days melt it. A zero pack is only moved: {@code SurfaceSnowBudget.advance} with no snowfall on no snow
     * resets density and cold content and adds nothing to a total, so the whole span to the first retained slice is one step,
     * bounded by the current slice limit and the segment end, and at least one slice.
     */
    static long dropSlices(SurfaceSnowBudget.State state,long from,long firstRetained,long limit,long segmentEnd) {
        if(state.storedSweMm()!=0||state.coldContentMJPerM2()!=0)return 1;
        long n=Math.min(Math.floorDiv(firstRetained-from+SLICE_TICKS-1,SLICE_TICKS),Math.floorDiv(limit-from,SLICE_TICKS));
        if(segmentEnd>from)n=Math.min(n,Math.floorDiv(segmentEnd-from,SLICE_TICKS));
        return Math.max(1,n);
    }

    /** A dry stretch at least this long carries no weather worth keeping: the pack is lifted to the season's climatology. */
    static final long DRY_CLIMATE_TICKS=Year.TICKS_A_DAY;

    /**
     * After a stretch of {@code stretchTicks} credited dry (slices the ledger dropped, or a GAP: a /season or sleep jump leaves the
     * snowpack's cursor behind the retained window), dry credit alone can melt a pack but never rebuild one, so a jump into winter
     * would stay bare until the next real storm. The pack becomes at least what the cell's climate carries at this point of the
     * year; a real pack deeper than that is kept. A short stretch, or no seed, leaves the state alone.
     */
    static SurfaceSnowBudget.State climatic(SurfaceSnowBudget.State state,SeedSource seed,Source source,int cell,long stretchTicks) {
        if(seed==null||stretchTicks<DRY_CLIMATE_TICKS)return state;
        var empty=SurfaceSnowBudget.initial(source.modelFingerprint(),source.forcingPolicyId(),cell,POLICY,state.nextWeatherTick());
        var climate=seed.seed(cell,empty);
        if(climate==null||climate.storedSweMm()<=state.storedSweMm())return state;
        return new SurfaceSnowBudget.State(state.sourceIdentity(),state.nextWeatherTick(),climate.storedSweMm(),
                // the lifted water is the snow the dry stretch never recorded, booked as snowfall so the state still balances
                state.cumulativeSnowfallSweMm()+(climate.storedSweMm()-state.storedSweMm()),state.cumulativeMeltMm(),climate.bulkDensityKgM3(),climate.coldContentMJPerM2(),
                state.cumulativeTransportInMm(),state.cumulativeTransportOutMm());
    }

    private static List<Integer> nearLoadedCells(ServerLevel level,PlanetModel model) {
        var players=new ArrayList<>(level.players());players.sort(java.util.Comparator.comparing(p->p.getUUID().toString()));
        var candidates=new ArrayList<CellCandidate>(players.size());
        for(var player:players)candidates.add(index->{var offset=NEAR_FIRST.get(index);
            int cx=(player.getBlockX()>>4)+offset[0],cz=(player.getBlockZ()>>4)+offset[1];
            return level.hasChunk(cx,cz)?model.grid.cellAt(cx*16+8,cz*16+8):null;});
        int start=players.isEmpty()?0:(int)Math.floorMod(level.getGameTime()/INTERVAL_TICKS,players.size());
        return selectRoundRobin(candidates,start,NEAR_FIRST.size(),MAX_CHUNK_CHECKS,MAX_CELLS);
    }

    /** Interleaves near-first candidates across players and rotates priority each service interval. */
    static List<Integer> selectRoundRobin(List<CellCandidate> players,int playerStart,int candidatesPerPlayer,
                                         int maxChecks,int maxCells) {
        if(players==null||candidatesPerPlayer<0||maxChecks<0||maxCells<0)
            throw new IllegalArgumentException("invalid surface snow selection");
        if(players.isEmpty()||maxChecks==0||maxCells==0)return List.of();
        int start=Math.floorMod(playerStart,players.size()),checks=0;var cells=new LinkedHashSet<Integer>();
        outer:for(int candidate=0;candidate<candidatesPerPlayer;candidate++)for(int n=0;n<players.size();n++) {
            if(checks++>=maxChecks)break outer;
            Integer cell=players.get((start+n)%players.size()).cell(candidate);
            if(cell!=null&&cell>=0) {cells.add(cell);if(cells.size()>=maxCells)break outer;}
        }
        return List.copyOf(cells);
    }

    private static List<int[]> offsets() {
        var result=new ArrayList<int[]>();
        for(int dz=-CHUNK_RADIUS;dz<=CHUNK_RADIUS;dz++)for(int dx=-CHUNK_RADIUS;dx<=CHUNK_RADIUS;dx++)result.add(new int[]{dx,dz});
        result.sort(java.util.Comparator.comparingInt((int[] p)->p[0]*p[0]+p[1]*p[1])
                .thenComparingInt(p->p[1]).thenComparingInt(p->p[0]));
        return List.copyOf(result);
    }
}
