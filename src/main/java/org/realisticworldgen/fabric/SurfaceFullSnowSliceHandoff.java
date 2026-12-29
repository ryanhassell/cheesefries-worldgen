package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.atmosphere.LedgerView;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The snow-to-river handoff of a LEDGER-from-0 level (LW-12), one hydrology slice at a time: the full-field owner prepares
 * the melt of exactly one closed ledger slice (or one GAP span), the slice runoff is routed in bounded batches, and only then
 * does the snow state advance. The river and the snow never read the catalog and never a whole-day runoff field.
 *
 * <p>CLOSURE INVARIANT: the melt of a slice reaches the river exactly once, also across a reload and across a GAP. A slice's
 * ticks are credited in the pending ledger of the held {@link HydrologySliceRecord} in the same pointer swap that moves the
 * river snapshot, so a restart resumes at the credited cursor and re-prepares the very same melt (verified by digest); a GAP
 * delivers nothing and is counted ({@link SnowSliceRunoff}); the water budget of each slice closes to 1e-9.
 */
final class SurfaceFullSnowSliceHandoff {
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(r->{
        var thread=new Thread(r,"realistic-worldgen-snow-slice");thread.setDaemon(true);return thread;
    });
    /** The slice being prepared: bound to the cursor, graph and snow state object it was started from. */
    private record Prep(long start,long graph,SnowRunoffBridge.State bridge,
                        CompletableFuture<SurfaceFullSnowRiverPendingBoundary.SlicePrepared> slice,
                        CompletableFuture<SurfaceFullSnowRouteTransaction.ReachInflow> inflow) {}
    private static final Map<ServerLevel,Prep> PREP=new WeakHashMap<>();
    private static final Map<ServerLevel,SurfaceFullSnowRouteTransaction.SliceSession> SESSION=new WeakHashMap<>();
    private static final Map<ServerLevel,WeatherRunoffAdapter> RUNOFF=new WeakHashMap<>();

    private SurfaceFullSnowSliceHandoff() {}

    static void forget(ServerLevel level){PREP.remove(level);SESSION.remove(level);RUNOFF.remove(level);}

    /** One server tick of the ledger owner. Throws IllegalArgument/IllegalState when the durable state is incompatible. */
    static void tick(ServerLevel level,PlanetChunkGenerator generator,SurfaceRiverFlowModel flow,
                     WeatherClockService.Advance clock,PrecipitationRouter router) {
        var model=generator.model();long now=clock.canonicalProcessedTick();
        var river=level.getDataStorage().computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
        long graph=SurfaceRiverFlowService.authorityFingerprint(flow,clock,router.identity());
        if(graph!=river.graphFingerprint())
            throw new IllegalArgumentException("weather/river authority changed; stored water retained");
        SurfaceRiverFlowService.registerRiverConsumer(level,river);
        var held=river.slice().orElse(null);
        if(held==null||held.bridge()==null)return;
        long cursor=river.snapshot().tick();
        if(held.pending()==null&&cursor==held.routeTo()){installNextSlice(level,model,flow,router,river,held,graph);return;}
        try {
            var prep=prepare(level,model,flow,router,held,clock,graph);
            if(prep==null||!prep.slice().isDone()||!prep.inflow().isDone())return;
            var session=SESSION.get(level);
            if(session==null) {
                session=SurfaceFullSnowRouteTransaction.openSlice(river,graph,
                        SurfaceFullSnowRiverPendingBoundary.reconcileSlice(river,graph,prep.slice().join()));
                SESSION.put(level,session);
            }
            held=river.slice().orElseThrow();
            if(cursor<held.routeTo()) {
                long target=SurfaceRiverSliceRoute.target(cursor,held.routeTo(),now);
                if(target<0)return;
                var result=SurfaceFullSnowRouteTransaction.routeSliceBatch(session,flow,target,prep.inflow().join());
                SurfaceRiverFlowService.publishRouted(level,flow,graph,target,now,result);
                held=river.slice().orElseThrow();
            }
            if(held.pending()!=null&&held.pending().complete()) {
                SurfaceFullSnowRouteTransaction.finalizeSlice(session);
                PREP.remove(level);SESSION.remove(level);
            }
        } catch(RuntimeException failure) {
            PREP.remove(level);SESSION.remove(level);throw failure;
        }
    }

    /**
     * The slice has been routed to its end: bring in the canopy slice of the next span exactly as the routed river does, then
     * put the snow state back into the new record in the same tick (the canopy installer knows nothing of the snowpack).
     */
    private static void installNextSlice(ServerLevel level,PlanetModel model,SurfaceRiverFlowModel flow,
                                         PrecipitationRouter router,SurfaceRiverFlowSavedData river,
                                         HydrologySliceRecord held,long graph) {
        long cursor=river.snapshot().tick();
        var mode=router.modeAt(cursor);
        var expected=SurfaceSnowMigrationLifecycle.ledgerCanopyAuthority(model,router,held.canopy().authority());
        var next=SurfaceRiverFlowService.installNext(level,model,router,river,river.snapshot(),mode,graph,expected,held,
                PhysicalPrecipitationEvents.climatologyPolicy(),ModelCanopyForcing.prevailingWind(model));
        if(next==null)return;
        river.installSlice(graph,river.snapshot(),new HydrologySliceRecord(next.routeFrom(),next.routeTo(),next.canopy(),
                held.bridge(),null),true);
    }

    /** The prepared slice for the held record, started once per cursor/graph/snow state; null while statics or the ledger are not ready. */
    private static Prep prepare(ServerLevel level,PlanetModel model,SurfaceRiverFlowModel flow,PrecipitationRouter router,
                                HydrologySliceRecord held,WeatherClockService.Advance clock,long graph) {
        var prep=PREP.get(level);
        if(prep!=null&&prep.start()==held.canopy().sliceStart()&&prep.graph()==graph&&prep.bridge()==held.bridge())return prep;
        var ledger=SurfaceSnowService.ledgerForcing(level,model);if(ledger==null)return null;
        long start=held.canopy().sliceStart();
        var runoff=RUNOFF.computeIfAbsent(level,ignored->new WeatherRunoffAdapter(model));
        var slice=requestSlice(model,ledger,router,AtmosphereService.ledgerView(level),held,runoff,WORKER,
                AtmosphereService.calendar(level,clock));
        if(slice==null)return null;
        var inflow=slice.thenApplyAsync(done->SurfaceFullSnowRouteTransaction.prepareSliceInflow(flow,done.slice()),WORKER);
        prep=new Prep(start,graph,held.bridge(),slice,inflow);
        PREP.put(level,prep);SESSION.remove(level);return prep;
    }

    /** The atmosphere publishes its statics before restoring the ledger. An unpublished or still-open
     *  span is not a dry GAP. Leave the river and pending cursor untouched and try again next tick. */
    static CompletableFuture<SurfaceFullSnowRiverPendingBoundary.SlicePrepared> requestSlice(
            PlanetModel model,LedgerSnowForcing ledger,PrecipitationRouter router,LedgerView view,
            HydrologySliceRecord held,WeatherRunoffAdapter runoff,java.util.concurrent.Executor worker) {
        return requestSlice(model,ledger,router,view,held,runoff,worker,SeasonCalendar.identity());
    }

    static CompletableFuture<SurfaceFullSnowRiverPendingBoundary.SlicePrepared> requestSlice(
            PlanetModel model,LedgerSnowForcing ledger,PrecipitationRouter router,LedgerView view,
            HydrologySliceRecord held,WeatherRunoffAdapter runoff,java.util.concurrent.Executor worker,SeasonCalendar calendar) {
        long start=held.sliceStart(),ticks=held.canopy().sliceTicks();
        boolean fromLedger=router.modeAt(start)==PrecipitationRouter.Mode.LEDGER;
        if(fromLedger&&(view==null||view.closedThrough()<held.sliceEnd()))return null;
        var closed=fromLedger?router.slice(start):null;
        // Fast weather closes a single interval up to midnight. Consume that exact record once.
        // Leave the existing single-quantum route alone if the store compacted after canopy capture.
        boolean recorded=closed!=null&&(ticks==PrecipitationRouter.SLICE||closed.endTick()==held.sliceEnd());
        long mid=start+ticks/2;
        var prepared=SurfaceFullSnowRiverPendingBoundary.prepareSliceAsync(held.bridge(),held.canopy(),
                ()->recorded?ledger.prepare(closed):dry(model,mid,calendar.seasonTick(mid)),
                SurfaceSnowBudget.Policy.temperate(),runoff,closed==null,worker);
        // Older saves used raw-clock dry forcing for gaps and even retained coarse spans.
        // Only try it for an already pending span. Reconciliation still checks both digests and cursor.
        if(held.pending()==null||closed!=null&&ticks==PrecipitationRouter.SLICE)return prepared;
        return prepared.thenCompose(current->SurfaceSnowRunoffBoundary.pendingMatches(held.pending(),current.slice())
                ?CompletableFuture.completedFuture(current)
                :SurfaceFullSnowRiverPendingBoundary.prepareSliceAsync(held.bridge(),held.canopy(),
                        dry(model,mid,mid),SurfaceSnowBudget.Policy.temperate(),runoff,closed==null,worker));
    }

    private static PlanetSnowpackCheckpoint.Forcing dry(PlanetModel model,long mid,long seasonTick) {
        return cell->new PlanetSnowpackCheckpoint.Day(new CellPrecipitation(0,0),
                SurfaceSnowService.dryCelsius(model,cell,mid,seasonTick));
    }
}
