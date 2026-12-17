package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.RiverVolumeRouter;
import org.realisticworldgen.planet.SnowMeltRoutingLedger;
import org.realisticworldgen.planet.SnowRunoffBridge;
import org.realisticworldgen.planet.SurfaceRiverFlowModel;
import org.realisticworldgen.planet.SurfaceRiverEffectIntent;

/** Atomic live batch transaction; SavedData restart recovery reopens a session from its serialized cursor. */
final class SurfaceFullSnowRouteTransaction {
    record ReachInflow(long physicalGraph,long fieldDigest,java.util.Map<Long,Double> rates) {
        ReachInflow {rates=java.util.Map.copyOf(rates);}
    }
    static ReachInflow prepareInflow(SurfaceRiverFlowModel flow,
                                    org.realisticworldgen.planet.WeatherRiverDayComposition.Prepared runoff) {
        return new ReachInflow(flow.fingerprint(),runoff.runoffFieldDigest(),flow.localInflow(
                runoff.forcing(runoff.dayStart(),runoff.dayStart()+org.realisticworldgen.planet.Year.TICKS_A_DAY)));
    }
    enum Completion {FINALIZED_IN_MEMORY}
    record RoutedBatch(RiverVolumeRouter.Result route,SurfaceRiverEffectIntent.Intent intent) {}
    record Session(SurfaceRiverFlowSavedData river,long graphFingerprint,SurfaceSnowRunoffBoundary.Day day,
                   long recoveredCursor) {
        Session {
            if(river==null||graphFingerprint==0||day==null||!day.persistedBarrier()||recoveredCursor<0)
                throw new IllegalArgumentException("invalid full snow route session");
        }
    }
    private SurfaceFullSnowRouteTransaction() {}

    static Session open(SurfaceRiverFlowSavedData river,long graphFingerprint,
                        SurfaceFullSnowRiverPendingBoundary.Result boundary) {
        if(river==null||boundary==null||boundary.next()!=SurfaceFullSnowRiverPendingBoundary.Next.READY_FOR_DORMANT_ROUTING
                ||boundary.dormantDay()==null
                ||river.graphFingerprint()!=graphFingerprint||boundary.creditedThroughTick()!=river.snapshot().tick())
            throw new IllegalArgumentException("full snow route session lacks decoded recovery authority");
        var pending=river.pendingSnowMelt().orElseThrow();var day=boundary.dormantDay().snow();
        if(pending.sourceIdentity()!=day.sourceIdentity()||pending.dayStart()!=day.fromTick()
                ||pending.dayEnd()!=day.toTick()||pending.meltDigest()!=day.meltDigest()
                ||pending.windPolicy()!=boundary.dormantDay().windPolicy()
                ||pending.runoffFieldDigest()!=boundary.dormantDay().runoff().runoffFieldDigest()
                ||pending.creditedThroughTick()!=boundary.creditedThroughTick())
            throw new IllegalArgumentException("full snow route boundary differs from pending authority");
        return new Session(river,graphFingerprint,boundary.dormantDay(),river.snapshot().tick());
    }

    static RiverVolumeRouter.Result routeBatch(Session session,SurfaceRiverFlowModel flow,long targetTick) {
        validate(session);
        if(flow==null||flow.fingerprint()!=session.graphFingerprint())
            throw new IllegalArgumentException("snow route router differs from persisted river graph");
        var river=session.river();var pending=river.pendingSnowMelt().orElseThrow();long from=river.snapshot().tick();
        if(targetTick<=from||targetTick-from>SnowMeltRoutingLedger.MAX_BATCH_STEPS*(long)RiverVolumeRouter.STEP_TICKS)
            throw new IllegalArgumentException("invalid full snow route batch target");
        var result=flow.advance(river.snapshot(),session.day().runoff().forcing(from,targetTick));
        var advanced=SnowMeltRoutingLedger.advance(pending,from,targetTick,session.day().runoff().runoffFieldDigest(),
                pending.currentRiverStateFingerprint(),SnowRunoffBridge.riverStateFingerprint(session.graphFingerprint(),result.snapshot()));
        commitBatch(session,result.snapshot(),advanced);return result;
    }

    /** One route, snapshot/cursor, and unpublished assignment intent commit together. */
    static RoutedBatch routeBatchWithCurrentIntent(Session session,SurfaceRiverFlowModel flow,long targetTick) {
        return routeBatchWithCurrentIntent(session,flow,targetTick,flow==null?0:flow.fingerprint());
    }

    /** The live owner binds the physical graph to the world clock and coherent forcing policy. */
    static RoutedBatch routeBatchWithCurrentIntent(Session session,SurfaceRiverFlowModel flow,long targetTick,
                                                   long expectedAuthority) {
        return routeBatchWithCurrentIntent(session,flow,targetTick,expectedAuthority,
                flow==null?null:prepareInflow(flow,session.day().runoff()));
    }

    /** Uses the worker's once-per-day reach aggregation while retaining the exact field and graph authority. */
    static RoutedBatch routeBatchWithCurrentIntent(Session session,SurfaceRiverFlowModel flow,long targetTick,
                                                   long expectedAuthority,ReachInflow inflow) {
        validate(session);
        if(flow==null||expectedAuthority!=session.graphFingerprint()||inflow==null
                ||inflow.physicalGraph()!=flow.fingerprint()||inflow.fieldDigest()!=session.day().runoff().runoffFieldDigest())
            throw new IllegalArgumentException("current intent router differs from persisted river graph");
        var river=session.river();var pending=river.pendingSnowMelt().orElseThrow();long from=river.snapshot().tick();
        if(river.riverEffectIntent().isPresent()
                &&(!river.riverEffectAcknowledged()||!river.riverEffectInstalledInProcess()))
            throw new IllegalStateException("previous river current intent is not installed");
        if(targetTick<=from||targetTick>pending.dayEnd()
                ||targetTick-from>SnowMeltRoutingLedger.MAX_BATCH_STEPS*(long)RiverVolumeRouter.STEP_TICKS)
            throw new IllegalArgumentException("invalid full snow route batch target");
        var before=river.snapshot();var result=flow.router().advance(before,targetTick,inflow.rates());
        var advanced=SnowMeltRoutingLedger.advance(pending,from,targetTick,session.day().runoff().runoffFieldDigest(),
                pending.currentRiverStateFingerprint(),SnowRunoffBridge.riverStateFingerprint(session.graphFingerprint(),result.snapshot()));
        var authority=new SurfaceRiverEffectIntent.Authority(session.graphFingerprint(),pending.sourceIdentity(),
                pending.dayStart(),pending.dayEnd(),pending.meltDigest(),pending.runoffFieldDigest());
        var intent=SurfaceRiverEffectIntent.prepare(authority,flow.router().reaches(),before,result);
        river.advanceSnowMeltDay(session.graphFingerprint(),result.snapshot(),advanced,intent);
        return new RoutedBatch(result,intent);
    }

    /** Records only the exact in-memory assignment acknowledgement; the retained intent remains restart authority. */
    static void acknowledgeCurrentIntent(Session session,SurfaceRiverFlowService.CurrentInstallAcknowledgement acknowledgement) {
        validate(session);session.river().acknowledgeRiverCurrentIntent(acknowledgement);
    }

    static void commitBatch(Session session,RiverVolumeRouter.Snapshot next,SnowMeltRoutingLedger.State pending) {
        validate(session);session.river().advanceSnowMeltDay(session.graphFingerprint(),next,pending);
    }

    static Completion finalizeDay(Session session) {
        validate(session);var river=session.river();
        if(river.pendingSnowMelt().isEmpty()||!river.pendingSnowMelt().orElseThrow().complete())
            throw new IllegalArgumentException("full snow day is not routed to completion");
        SurfaceSnowRunoffBoundary.finalizeDay(river,session.graphFingerprint(),session.day());
        return Completion.FINALIZED_IN_MEMORY;
    }

    private static void validate(Session session) {
        if(session==null||session.river().graphFingerprint()!=session.graphFingerprint()
                ||session.river().pendingSnowMelt().isEmpty()
                ||session.river().pendingSnowMelt().orElseThrow().creditedThroughTick()!=session.river().snapshot().tick()
                ||session.river().snowRunoffBridge().isEmpty()
                ||session.day().snow().snow().initial()!=session.river().snowRunoffBridge().orElseThrow().snow())
            throw new IllegalArgumentException("stale full snow route session");
    }

    // ---- the LEDGER path (LW-12): batches of one slice ----------------------------------------------------------------------

    /** The open slice: the durable river, the graph identity and the prepared melt and runoff of the span being routed. */
    record SliceSession(SurfaceRiverFlowSavedData river,long graphFingerprint,SurfaceSnowRunoffBoundary.Slice slice) {
        SliceSession {
            if(river==null||graphFingerprint==0||slice==null)throw new IllegalArgumentException("invalid full snow slice session");
        }
    }

    static SliceSession openSlice(SurfaceRiverFlowSavedData river,long graphFingerprint,
                                  SurfaceFullSnowRiverPendingBoundary.SliceResult boundary) {
        if(river==null||boundary==null||river.graphFingerprint()!=graphFingerprint
                ||boundary.creditedThroughTick()!=river.snapshot().tick())
            throw new IllegalArgumentException("full snow slice session lacks recovery authority");
        var held=river.slice().orElse(null);
        if(held==null||!SurfaceSnowRunoffBoundary.pendingMatches(held.pending(),boundary.slice()))
            throw new IllegalArgumentException("full snow slice boundary differs from pending authority");
        return new SliceSession(river,graphFingerprint,boundary.slice());
    }

    /** The reach rates of the whole slice: aggregated once per slice by the worker, never per batch. */
    static ReachInflow prepareSliceInflow(SurfaceRiverFlowModel flow,SurfaceSnowRunoffBoundary.Slice slice) {
        var field=slice.runoff();
        return new ReachInflow(flow.fingerprint(),field.digest(),flow.localInflow(field.forcing(field.from(),field.to())));
    }

    /** Routes one batch of the slice and credits it; {@code inflow} must be this slice's field on this physical graph. */
    static RiverVolumeRouter.Result routeSliceBatch(SliceSession session,SurfaceRiverFlowModel flow,long targetTick,
                                                    ReachInflow inflow) {
        if(session==null||flow==null||inflow==null||inflow.physicalGraph()!=flow.fingerprint()
                ||inflow.fieldDigest()!=session.slice().runoff().digest())
            throw new IllegalArgumentException("snow slice router differs from the prepared slice");
        return SurfaceSnowRunoffBoundary.routeSliceBatch(session.river(),flow,session.graphFingerprint(),session.slice(),
                inflow.rates(),targetTick);
    }

    static void finalizeSlice(SliceSession session) {
        if(session==null)throw new IllegalArgumentException("missing full snow slice session");
        SurfaceSnowRunoffBoundary.finalizeSlice(session.river(),session.graphFingerprint(),session.slice());
    }
}
