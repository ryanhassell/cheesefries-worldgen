package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;

/** Server-thread transaction seam from an accepted complete snow day to river persistence. */
final class SurfaceSnowRunoffBoundary {
    record Day(SnowRunoffBridge.PreparedDay snow,WeatherRiverDayComposition.Prepared runoff,
               FullFieldCanopyRunoffDay.Authority canopyAuthority,boolean persistedBarrier,int windPolicy) {
        Day(SnowRunoffBridge.PreparedDay snow,WeatherRiverDayComposition.Prepared runoff,
            FullFieldCanopyRunoffDay.Authority canopyAuthority,boolean persistedBarrier) {
            this(snow,runoff,canopyAuthority,persistedBarrier,PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
        }
        Day {
            if(snow==null||runoff==null||canopyAuthority==null||snow.fromTick()!=runoff.dayStart()
                    ||windPolicy<PlanetBlowingSnowForcing.LEGACY_CALM_POLICY||windPolicy>255)
                throw new IllegalArgumentException("snow and runoff day mismatch");
        }
    }
    private SurfaceSnowRunoffBoundary() {}

    static Day begin(SurfaceRiverFlowSavedData data,long graphFingerprint,RiverVolumeRouter.Snapshot river,
                     SnowRunoffBridge.PreparedDay accepted,WeatherRunoffAdapter runoff,
                     FullFieldCanopyRunoffDay.Authority expectedCanopy) {
        return begin(data,graphFingerprint,river,accepted,runoff,expectedCanopy,
                PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
    }

    static Day begin(SurfaceRiverFlowSavedData data,long graphFingerprint,RiverVolumeRouter.Snapshot river,
                     SnowRunoffBridge.PreparedDay accepted,WeatherRunoffAdapter runoff,
                     FullFieldCanopyRunoffDay.Authority expectedCanopy,int windPolicy) {
        if(data==null||river==null||accepted==null||runoff==null||!data.snapshot().equals(river)
                ||data.snowRunoffBridge().isEmpty()||!data.hasCanopyDay())
            throw new IllegalArgumentException("missing complete snow runoff boundary");
        var canopy=FullFieldCanopyRunoffDay.decode(data.canopyDay());
        if(!canopy.authority().equals(expectedCanopy))throw new IllegalArgumentException("installed canopy authority changed");
        var composed=WeatherRiverDayComposition.compose(runoff,canopy,accepted);
        data.prepareSnowMeltDay(graphFingerprint,river,accepted,composed.runoffFieldDigest(),windPolicy);
        return new Day(accepted,composed,expectedCanopy,false,windPolicy);
    }

    /** Rebuilds the reproducible field after restart and requires the persisted pending identity to match it exactly. */
    static Day resumeAfterLoad(SurfaceRiverFlowSavedData data,SnowRunoffBridge.PreparedDay accepted,
                               WeatherRunoffAdapter runoff,FullFieldCanopyRunoffDay.Authority expectedCanopy) {
        return resumeAfterLoad(data,accepted,runoff,expectedCanopy,
                PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
    }

    static Day resumeAfterLoad(SurfaceRiverFlowSavedData data,SnowRunoffBridge.PreparedDay accepted,
                               WeatherRunoffAdapter runoff,FullFieldCanopyRunoffDay.Authority expectedCanopy,
                               int windPolicy) {
        if(data==null||accepted==null||runoff==null||data.pendingSnowMelt().isEmpty()||!data.hasCanopyDay())
            throw new IllegalArgumentException("missing pending snow runoff day");
        var canopy=FullFieldCanopyRunoffDay.decode(data.canopyDay());
        if(!canopy.authority().equals(expectedCanopy))throw new IllegalArgumentException("persisted canopy authority changed");
        var composed=WeatherRiverDayComposition.compose(runoff,canopy,accepted);
        var pending=data.pendingSnowMelt().orElseThrow();
        if(pending.sourceIdentity()!=accepted.sourceIdentity()||pending.dayStart()!=accepted.fromTick()
                ||pending.dayEnd()!=accepted.toTick()||pending.meltDigest()!=accepted.meltDigest()
                ||pending.windPolicy()!=windPolicy
                ||pending.runoffFieldDigest()!=composed.runoffFieldDigest())
            throw new IllegalArgumentException("reprepared snow runoff day differs from persisted pending day");
        return new Day(accepted,composed,expectedCanopy,true,windPolicy);
    }

    /** Routes one bounded batch from the persisted cursor using only the composed rain-plus-melt field. */
    static RiverVolumeRouter.Result routeBatch(SurfaceRiverFlowSavedData data,SurfaceRiverFlowModel flow,
                                               long graphFingerprint,Day day,long targetTick) {
        if(data==null||flow==null||day==null||!day.persistedBarrier()||data.pendingSnowMelt().isEmpty())
            throw new IllegalArgumentException("missing pending snow runoff batch");
        var pending=data.pendingSnowMelt().orElseThrow();long from=data.snapshot().tick();
        if(pending.windPolicy()!=day.windPolicy()||from!=pending.creditedThroughTick()||targetTick<=from
                ||targetTick-from>SnowMeltRoutingLedger.MAX_BATCH_STEPS*(long)RiverVolumeRouter.STEP_TICKS)
            throw new IllegalArgumentException("invalid pending snow runoff batch");
        var result=flow.advance(data.snapshot(),day.runoff().forcing(from,targetTick));
        var advanced=SnowMeltRoutingLedger.advance(pending,from,targetTick,day.runoff().runoffFieldDigest(),
                pending.currentRiverStateFingerprint(),SnowRunoffBridge.riverStateFingerprint(graphFingerprint,result.snapshot()));
        data.advanceSnowMeltDay(graphFingerprint,result.snapshot(),advanced);return result;
    }

    static void finalizeDay(SurfaceRiverFlowSavedData data,long graphFingerprint,Day day) {
        if(data==null||day==null)throw new IllegalArgumentException("missing completed snow runoff day");
        data.finalizeSnowMeltDay(graphFingerprint,data.snapshot(),day.snow(),day.windPolicy());
    }

    // ---- the LEDGER path (LW-12): one slice of melt, never a whole-day field ------------------------------------------------

    /**
     * One prepared LEDGER slice: the snow span (the melt of exactly that span) and the slice runoff field built from it. It
     * replaces {@link Day}, and {@link WeatherRiverDayComposition} is not read on this path. The span is one closed 1,200-tick
     * ledger slice, or a whole-slice GAP span whose melt is counted and not delivered.
     */
    record Slice(SnowRunoffBridge.PreparedDay snow,SnowSliceRunoff.Field runoff,int windPolicy) {
        Slice {
            if(snow==null||runoff==null||snow.fromTick()!=runoff.from()||snow.toTick()!=runoff.to()
                    ||windPolicy<PlanetBlowingSnowForcing.LEGACY_CALM_POLICY||windPolicy>255)
                throw new IllegalArgumentException("snow and runoff slice mismatch");
        }
    }

    /** Builds the slice from the span's prepared melt and the canopy slice the river holds for the same span. */
    static Slice composeSlice(SnowRunoffBridge.PreparedDay snow,FullFieldCanopyRunoffSlice.Checkpoint canopy,
                              WeatherRunoffAdapter runoff,boolean gap) {
        if(snow==null||canopy==null||snow.fromTick()!=canopy.sliceStart()
                ||snow.toTick()!=canopy.sliceStart()+canopy.sliceTicks())
            throw new IllegalArgumentException("canopy and snow must describe the same slice");
        return new Slice(snow,SnowSliceRunoff.compose(runoff,canopy,snow.snow().meltMm(),gap),
                PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
    }

    /** True when the persisted pending ledger is exactly this slice's melt and field (the check a restart relies on). */
    static boolean pendingMatches(SnowMeltRoutingLedger.State pending,Slice slice) {
        return pending!=null&&pending.sourceIdentity()==slice.snow().sourceIdentity()
                &&pending.dayStart()==slice.snow().fromTick()&&pending.dayEnd()==slice.snow().toTick()
                &&pending.meltDigest()==slice.snow().meltDigest()&&pending.windPolicy()==slice.windPolicy()
                &&pending.runoffFieldDigest()==slice.runoff().digest();
    }

    /**
     * Installs the pending ledger of a slice, once, atomically with the unchanged river snapshot: a pointer swap of the held
     * hydrology record. A restart that finds the pending ledger already there verifies it instead ({@link #pendingMatches}).
     */
    static SnowMeltRoutingLedger.State beginSlice(SurfaceRiverFlowSavedData river,long graphFingerprint,Slice slice) {
        var held=river.slice().orElse(null);
        if(held==null||held.bridge()==null||held.pending()!=null||river.graphFingerprint()!=graphFingerprint
                ||slice.snow().snow().initial()!=held.bridge().snow()||slice.snow().fromTick()!=river.snapshot().tick())
            throw new IllegalArgumentException("missing slice to begin");
        var pending=SnowMeltRoutingLedger.begin(slice.snow(),slice.runoff().digest(),graphFingerprint,
                held.bridge().runoffStateFingerprint(),slice.windPolicy());
        river.installSlice(graphFingerprint,river.snapshot(),new HydrologySliceRecord(held.routeFrom(),held.routeTo(),
                held.canopy(),held.bridge(),pending),true);
        return pending;
    }

    /**
     * Routes one bounded batch of the slice and credits exactly those ticks in the pending ledger: the river snapshot, the
     * credited cursor and the held record change in one pointer swap. A tick range can only be credited once because the
     * ledger refuses a batch that does not start at its credited cursor.
     */
    static RiverVolumeRouter.Result routeSliceBatch(SurfaceRiverFlowSavedData river,SurfaceRiverFlowModel flow,
                                                    long graphFingerprint,Slice slice,java.util.Map<Long,Double> reachRates,
                                                    long targetTick) {
        var held=river.slice().orElse(null);
        if(held==null||held.pending()==null||river.graphFingerprint()!=graphFingerprint||!pendingMatches(held.pending(),slice))
            throw new IllegalArgumentException("missing pending snow slice batch");
        var pending=held.pending();long from=river.snapshot().tick();
        if(from!=pending.creditedThroughTick()||targetTick<=from||targetTick>pending.dayEnd()
                ||targetTick-from>SnowMeltRoutingLedger.MAX_BATCH_STEPS*(long)RiverVolumeRouter.STEP_TICKS)
            throw new IllegalArgumentException("invalid pending snow slice batch");
        var result=SurfaceRiverSliceRoute.route(flow.router(),river.snapshot(),reachRates,targetTick);
        var advanced=SnowMeltRoutingLedger.advance(pending,from,targetTick,slice.runoff().digest(),
                pending.currentRiverStateFingerprint(),SnowRunoffBridge.riverStateFingerprint(graphFingerprint,result.snapshot()));
        river.installSlice(graphFingerprint,result.snapshot(),new HydrologySliceRecord(held.routeFrom(),held.routeTo(),
                held.canopy(),held.bridge(),advanced),true);
        return result;
    }

    /**
     * Closes the slice: the snow state advances to the slice end and the pending ledger is dropped in one pointer swap, only
     * after every tick of the slice was credited. The snow released by this span is never prepared again.
     */
    static void finalizeSlice(SurfaceRiverFlowSavedData river,long graphFingerprint,Slice slice) {
        var held=river.slice().orElse(null);
        if(held==null||held.pending()==null||!held.pending().complete()||river.graphFingerprint()!=graphFingerprint
                ||!pendingMatches(held.pending(),slice)||held.bridge()!=null&&slice.snow().snow().initial()!=held.bridge().snow())
            throw new IllegalArgumentException("no complete snow slice owns this cursor");
        var receipt=SnowMeltRoutingLedger.finish(held.pending(),slice.snow());
        var next=SnowRunoffBridge.commit(held.bridge(),slice.snow(),receipt);
        river.installSlice(graphFingerprint,river.snapshot(),new HydrologySliceRecord(held.routeFrom(),held.routeTo(),
                held.canopy(),next,null),true);
    }
}
