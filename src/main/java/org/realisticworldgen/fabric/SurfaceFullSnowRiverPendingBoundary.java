package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Dormant bridge from reconstructible prepared-day metadata to authoritative schema-4 pending melt state. */
final class SurfaceFullSnowRiverPendingBoundary {
    enum Next {READY_FOR_DORMANT_ROUTING}
    record Prepared(SnowRunoffBridge.State bridgeReference,SnowRunoffBridge.PreparedDay snow,
                    WeatherRiverDayComposition.Prepared runoff,FullFieldCanopyRunoffDay.Authority canopyAuthority,
                    long canopyCheckpointIdentity) {
        Prepared {
            if(bridgeReference==null||snow==null||runoff==null||canopyAuthority==null||canopyCheckpointIdentity==0
                    ||snow.snow().initial()!=bridgeReference.snow()||snow.fromTick()!=runoff.dayStart())
                throw new IllegalArgumentException("invalid prepared full snow river day");
        }
    }
    record Result(Next next,long creditedThroughTick,SurfaceSnowRunoffBoundary.Day dormantDay) {
        Result {if(next==null||creditedThroughTick<0||(next==Next.READY_FOR_DORMANT_ROUTING)!=(dormantDay!=null))
            throw new IllegalArgumentException("invalid full snow river pending result");}
    }
    private SurfaceFullSnowRiverPendingBoundary() {}

    static CompletableFuture<Prepared> prepareAsync(SurfaceFullSnowDayInstallSavedData install,
                                                     SurfaceSnowMigrationJournalSavedData journal,
                                                     SnowRunoffBridge.State current,
                                                     SurfaceFullSnowDayRuntime.Prepared replay,
                                                     WeatherRunoffAdapter runoff,
                                                     FullFieldCanopyRunoffDay.Checkpoint canopy,
                                                     Executor executor) {
        if(install==null||journal==null||current==null||replay==null||runoff==null||canopy==null
                ||executor==null)
            throw new IllegalArgumentException("missing full snow river preparation input");
        var snow=install.ready(journal,current,replay);
        return CompletableFuture.supplyAsync(()->{
            if(!replay.capture().canopyAuthority().equals(canopy.authority()))
                throw new IllegalArgumentException("replay and composed canopy authority differ");
            long identity=SurfaceRiverFlowSavedData.checkpointIdentity(FullFieldCanopyRunoffDay.encode(canopy));
            return new Prepared(current,snow,WeatherRiverDayComposition.compose(runoff,canopy,snow),
                    canopy.authority(),identity);
        },executor);
    }

    /** Constant-time server-thread persistence seam. It installs pending authority without routing. */
    static Result reconcile(SurfaceRiverFlowSavedData river,long graphFingerprint,
                            SurfaceFullSnowDayInstallSavedData install,SurfaceSnowMigrationJournalSavedData journal,
                            SurfaceFullSnowDayRuntime.Prepared replay,Prepared prepared) {
        if(river==null||install==null||journal==null||replay==null||prepared==null
                ||river.graphFingerprint()!=graphFingerprint||river.snowRunoffBridge().isEmpty())
            throw new IllegalArgumentException("missing full snow pending boundary");
        var bridge=river.snowRunoffBridge().orElseThrow();var snow=install.ready(journal,bridge,replay);
        if(prepared.bridgeReference()!=bridge||prepared.snow()!=snow
                ||river.canopyCheckpointIdentity()!=prepared.canopyCheckpointIdentity())
            throw new IllegalArgumentException("stale full snow pending preparation");
        if(river.pendingSnowMelt().isEmpty()) {
            river.prepareSnowMeltDay(graphFingerprint,river.snapshot(),snow,prepared.runoff().runoffFieldDigest(),
                    replay.capture().windPolicy());
            var day=new SurfaceSnowRunoffBoundary.Day(snow,prepared.runoff(),prepared.canopyAuthority(),true,
                    replay.capture().windPolicy());
            return new Result(Next.READY_FOR_DORMANT_ROUTING,river.snapshot().tick(),day);
        }
        var pending=river.pendingSnowMelt().orElseThrow();
        if(pending.sourceIdentity()!=snow.sourceIdentity()||pending.dayStart()!=snow.fromTick()
                ||pending.dayEnd()!=snow.toTick()||pending.meltDigest()!=snow.meltDigest()
                ||pending.windPolicy()!=replay.capture().windPolicy()
                ||pending.runoffFieldDigest()!=prepared.runoff().runoffFieldDigest()
                ||pending.creditedThroughTick()!=river.snapshot().tick())
            throw new IllegalArgumentException("persisted pending melt ledger differs from installed full snow day");
        var day=new SurfaceSnowRunoffBoundary.Day(snow,prepared.runoff(),prepared.canopyAuthority(),true,
                replay.capture().windPolicy());
        return new Result(Next.READY_FOR_DORMANT_ROUTING,pending.creditedThroughTick(),day);
    }

    // ---- the LEDGER path (LW-12): the pending boundary of one slice ---------------------------------------------------------

    /** A slice prepared off the server thread, bound to the exact snow state it was prepared from. */
    record SlicePrepared(SnowRunoffBridge.State bridgeReference,SurfaceSnowRunoffBoundary.Slice slice) {
        SlicePrepared {
            if(bridgeReference==null||slice==null||slice.snow().snow().initial()!=bridgeReference.snow())
                throw new IllegalArgumentException("invalid prepared full snow river slice");
        }
    }
    record SliceResult(long creditedThroughTick,SurfaceSnowRunoffBoundary.Slice slice) {}

    /**
     * Prepares one slice from the held snow state, its forcing and the held canopy slice: the melt of exactly this span, then
     * the slice runoff. {@code gap}: a GAP span (or a slice the ledger no longer holds), whose melt is counted, not delivered.
     * Reads only immutable input and credits nothing.
     */
    static CompletableFuture<SlicePrepared> prepareSliceAsync(SnowRunoffBridge.State bridge,
            FullFieldCanopyRunoffSlice.Checkpoint canopy,PlanetSnowpackCheckpoint.Forcing forcing,
            SurfaceSnowBudget.Policy policy,WeatherRunoffAdapter runoff,boolean gap,Executor executor) {
        if(forcing==null)throw new IllegalArgumentException("missing full snow river slice preparation input");
        return prepareSliceAsync(bridge,canopy,()->forcing,policy,runoff,gap,executor);
    }

    /** As above, with the forcing itself built on the worker (a closed ledger slice is a whole-planet preparation). */
    static CompletableFuture<SlicePrepared> prepareSliceAsync(SnowRunoffBridge.State bridge,
            FullFieldCanopyRunoffSlice.Checkpoint canopy,java.util.function.Supplier<PlanetSnowpackCheckpoint.Forcing> forcing,
            SurfaceSnowBudget.Policy policy,WeatherRunoffAdapter runoff,boolean gap,Executor executor) {
        if(bridge==null||canopy==null||forcing==null||policy==null||runoff==null||executor==null)
            throw new IllegalArgumentException("missing full snow river slice preparation input");
        return CompletableFuture.supplyAsync(()->{
            var snow=SnowRunoffBridge.prepare(policy,bridge,forcing.get(),canopy.sliceTicks());
            return new SlicePrepared(bridge,SurfaceSnowRunoffBoundary.composeSlice(snow,canopy,runoff,gap));
        },executor);
    }

    /**
     * Constant-time server-thread seam. A fresh slice gets its pending ledger installed at the unchanged river cursor; after a
     * restart the ledger is already there and must be exactly this slice's melt and field, credited through the river cursor.
     */
    static SliceResult reconcileSlice(SurfaceRiverFlowSavedData river,long graphFingerprint,SlicePrepared prepared) {
        var held=river==null||prepared==null?null:river.slice().orElse(null);
        if(held==null||held.bridge()!=prepared.bridgeReference()||river.graphFingerprint()!=graphFingerprint)
            throw new IllegalArgumentException("stale full snow slice preparation");
        var slice=prepared.slice();
        if(held.pending()==null) {
            SurfaceSnowRunoffBoundary.beginSlice(river,graphFingerprint,slice);
            return new SliceResult(river.snapshot().tick(),slice);
        }
        if(!SurfaceSnowRunoffBoundary.pendingMatches(held.pending(),slice)
                ||held.pending().creditedThroughTick()!=river.snapshot().tick())
            throw new IllegalArgumentException("persisted pending melt slice differs from the reprepared slice");
        return new SliceResult(held.pending().creditedThroughTick(),slice);
    }
}
