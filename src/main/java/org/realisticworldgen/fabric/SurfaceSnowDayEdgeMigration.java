package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;

import java.util.LinkedHashMap;

/** Pure opt-in day-edge plan. Deliberately has no installer because three SavedData files are not one disk transaction. */
final class SurfaceSnowDayEdgeMigration {
    record Plan(SurfaceSnowOwnershipMigration.CatchUp physical,SnowRunoffBridge.State combined,
                SurfaceSnowMarkerSavedData.State markers,long canopyAuthorityIdentity,long identity) {
        Plan {
            if(physical==null||combined==null||markers==null||canopyAuthorityIdentity==0||identity==0
                    ||combined.snow()!=physical.snapshot().physical())
                throw new IllegalArgumentException("invalid full snow day-edge plan");
        }
    }
    private SurfaceSnowDayEdgeMigration() {}

    static Plan prepare(SurfaceRiverFlowSavedData river,SurfaceSnowSavedData sparse,
                        SurfaceSnowMarkerSavedData markerData,PlanetSnowpackCheckpoint.Source target,
                        SurfaceSnowOwnershipMigration.SparseSource sparseSource,
                        FullFieldCanopyRunoffDay.Authority expectedCanopy,int maxCatchUpDays,
                        SurfaceSnowOwnershipMigration.PreparedDays forcingDays) {
        if(river==null||sparse==null||markerData==null||target==null||sparseSource==null||expectedCanopy==null
                ||forcingDays==null||river.graphFingerprint()==0||river.snowRunoffBridge().isPresent()
                ||river.pendingSnowMelt().isPresent()||!river.hasCanopyDay()||!markerData.initialized())
            throw new IllegalArgumentException("day-edge snow migration prerequisites are incomplete");
        long boundary=river.snapshot().tick();
        if(boundary%Year.TICKS_A_DAY!=0)throw new IllegalArgumentException("snow migration is not at a day edge");
        // LW-11: a LEDGER level holds a 1,200-tick canopy slice at the boundary; a day checkpoint decodes to the same fields.
        var canopy=FullFieldCanopyRunoffSlice.decode(river.canopyDay());
        if(!canopy.authority().equals(expectedCanopy)||canopy.sliceStart()!=boundary||canopy.cellCount()!=target.cells()
                ||markerData.state().modelFingerprint()!=target.modelFingerprint())
            throw new IllegalArgumentException("installed canopy or marker authority does not match snow migration");
        var visuals=new LinkedHashMap<Integer,SurfaceSnowVisualLedger.State>();
        markerData.state().cells().forEach((cell,owned)->visuals.put(cell,new SurfaceSnowVisualLedger.State(owned.markers())));
        var physical=SurfaceSnowOwnershipMigration.catchUpAndCapture(target,sparseSource,boundary,sparse.cells(),visuals,
                maxCatchUpDays,forcingDays);
        var rebound=SurfaceSnowMarkerSavedData.rebind(markerData.state(),physical.snapshot());
        long riverState=SnowRunoffBridge.riverStateFingerprint(river.graphFingerprint(),river.snapshot());
        var combined=new SnowRunoffBridge.State(physical.snapshot().physical(),river.graphFingerprint(),boundary,
                riverState,physical.snapshot().identity());
        long canopyIdentity=Noise.mix(canopy.authority().modelFingerprint()
                ^Long.rotateLeft(canopy.authority().forcingPolicyId(),21)^canopy.authority().sourceId().hashCode());
        if(canopyIdentity==0)canopyIdentity=1;
        long identity=Noise.mix(physical.snapshot().identity()^riverState^canopyIdentity^markerFingerprint(rebound));
        if(identity==0)identity=1;return new Plan(physical,combined,rebound,canopyIdentity,identity);
    }

    private static long markerFingerprint(SurfaceSnowMarkerSavedData.State state) {
        long hash=state.modelFingerprint()*0x100000001b3L;
        for(var cell:state.cells().entrySet()){hash=(hash^cell.getKey())*0x100000001b3L;hash=(hash^cell.getValue().sourceIdentity())*0x100000001b3L;
            for(var marker:cell.getValue().markers().entrySet()){hash=(hash^marker.getKey())*0x100000001b3L;hash=(hash^marker.getValue())*0x100000001b3L;}}
        return hash;
    }
}
