package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.CanopyPreparedDayCoordinator;
import org.realisticworldgen.planet.CanopyPreparedSliceCoordinator;
import org.realisticworldgen.planet.FullFieldCanopyRunoffDay;
import org.realisticworldgen.planet.HydrologySliceRecord;
import org.realisticworldgen.planet.SurfaceRiverRunoffForcing;
import org.realisticworldgen.planet.Year;

/** Pure service decision and two-phase durable-install seam for canopy replacement runoff. */
public final class SurfaceRiverCanopyRoute {
    public enum Action {ROUTE_INSTALLED,INSTALL_PREPARED,DEFER}
    public enum Reason {READY,WAITING_FOR_PREPARATION,STALE_AUTHORITY,OUTSIDE_PREPARED_DAY,COMBINED_SNOW_OWNER,WAITING_FOR_SLICE}
    public record Decision(Action action,Reason reason,FullFieldCanopyRunoffDay.Checkpoint checkpoint,
                           CanopyPreparedDayCoordinator.Authorization authorization) {
        public SurfaceRiverRunoffForcing forcing(long from,long to) {
            if(action!=Action.ROUTE_INSTALLED||checkpoint==null)throw new IllegalStateException("canopy replacement runoff is not installed");
            return checkpoint.forcing(from,to);
        }
    }
    @FunctionalInterface public interface DurableInstaller {void install(byte[] checkpointBytes);}
    private SurfaceRiverCanopyRoute() {}

    /** Chooses only canopy replacement forcing. There is intentionally no full-liquid fallback. */
    public static Decision decide(long riverTick,FullFieldCanopyRunoffDay.Authority expected,boolean combinedSnowOwner,
            FullFieldCanopyRunoffDay.Checkpoint installed,CanopyPreparedDayCoordinator.Authorization ready) {
        if(expected==null||riverTick<0)throw new IllegalArgumentException("canopy route authority and cursor required");
        if(combinedSnowOwner)return new Decision(Action.DEFER,Reason.COMBINED_SNOW_OWNER,null,null);
        if(installed!=null) {
            long end=installed.dayStart()+Year.TICKS_A_DAY;
            if(riverTick>=installed.dayStart()&&riverTick<end)
                return new Decision(Action.ROUTE_INSTALLED,Reason.READY,installed,null);
            if(riverTick!=end)
                return new Decision(Action.DEFER,Reason.OUTSIDE_PREPARED_DAY,null,null);
            // The old day remains installed at its exact terminal cursor until the next one is durably accepted.
        }
        if(ready==null)return new Decision(Action.DEFER,Reason.WAITING_FOR_PREPARATION,null,null);
        var prepared=ready.prepared();
        if(!prepared.authority().equals(expected))return new Decision(Action.DEFER,Reason.STALE_AUTHORITY,null,null);
        if(riverTick!=prepared.dayStart())return new Decision(Action.DEFER,Reason.OUTSIDE_PREPARED_DAY,null,null);
        return new Decision(Action.INSTALL_PREPARED,Reason.READY,prepared.checkpoint(),ready);
    }

    /** Installs bytes first and advances the in-memory acceptance cursor only after that call returns successfully. */
    public static FullFieldCanopyRunoffDay.Checkpoint install(Decision decision,DurableInstaller durable,
            CanopyPreparedDayCoordinator coordinator) {
        if(decision==null||durable==null||coordinator==null||decision.action()!=Action.INSTALL_PREPARED
                ||decision.checkpoint()==null||decision.authorization()==null)
            throw new IllegalArgumentException("complete prepared canopy install required");
        durable.install(FullFieldCanopyRunoffDay.encode(decision.checkpoint()));
        coordinator.commit(decision.authorization());
        return decision.checkpoint();
    }

    /** The LEDGER-segment decision: one slice record routes over its own span, then the next closed slice is installed. */
    public record SliceDecision(Action action,Reason reason,HydrologySliceRecord record,
                                CanopyPreparedSliceCoordinator.Authorization authorization) {
        public SurfaceRiverRunoffForcing forcing(long from,long to) {
            if(action!=Action.ROUTE_INSTALLED||record==null)throw new IllegalStateException("hydrology slice is not installed");
            return record.canopy().forcing(from,to);
        }
    }
    @FunctionalInterface public interface SliceInstaller {void install(HydrologySliceRecord record);}

    /**
     * Chooses, for one river cursor inside a LEDGER segment, between routing the installed slice record, installing the
     * prepared next one, and waiting. An installed record keeps routing through its own span whatever authority prepared it
     * (an identity change never splices two budgets); the next record installs only at the exact span edge, from a
     * prepared slice of the expected authority, and only once the ledger has closed that slice.
     */
    public static SliceDecision decideSlice(long riverTick,FullFieldCanopyRunoffDay.Authority expected,
            HydrologySliceRecord installed,boolean sliceClosed,CanopyPreparedSliceCoordinator.Authorization ready) {
        if(expected==null||riverTick<0)throw new IllegalArgumentException("canopy route authority and cursor required");
        if(installed!=null) {
            if(riverTick>=installed.routeFrom()&&riverTick<installed.routeTo())
                return new SliceDecision(Action.ROUTE_INSTALLED,Reason.READY,installed,null);
            if(riverTick!=installed.routeTo())return new SliceDecision(Action.DEFER,Reason.OUTSIDE_PREPARED_DAY,null,null);
        }
        if(!sliceClosed)return new SliceDecision(Action.DEFER,Reason.WAITING_FOR_SLICE,null,null);
        if(ready==null)return new SliceDecision(Action.DEFER,Reason.WAITING_FOR_PREPARATION,null,null);
        var prepared=ready.prepared();
        if(!prepared.authority().equals(expected))return new SliceDecision(Action.DEFER,Reason.STALE_AUTHORITY,null,null);
        if(riverTick!=prepared.sliceStart())return new SliceDecision(Action.DEFER,Reason.OUTSIDE_PREPARED_DAY,null,null);
        var record=new HydrologySliceRecord(prepared.sliceStart(),prepared.sliceStart()+prepared.sliceTicks(),
            prepared.checkpoint(),null,null);
        return new SliceDecision(Action.INSTALL_PREPARED,Reason.READY,record,ready);
    }

    /** Installs the record first and advances the in-memory acceptance cursor only after that call returns. */
    public static HydrologySliceRecord installSlice(SliceDecision decision,SliceInstaller durable,
            CanopyPreparedSliceCoordinator coordinator) {
        if(decision==null||durable==null||coordinator==null||decision.action()!=Action.INSTALL_PREPARED
                ||decision.record()==null||decision.authorization()==null)
            throw new IllegalArgumentException("complete prepared canopy slice install required");
        durable.install(decision.record());
        coordinator.commit(decision.authorization());
        return decision.record();
    }
}
