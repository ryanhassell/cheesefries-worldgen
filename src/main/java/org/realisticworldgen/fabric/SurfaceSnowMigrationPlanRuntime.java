package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.FullFieldCanopyRunoffDay;
import org.realisticworldgen.planet.PlanetSnowpackCheckpoint;
import org.realisticworldgen.planet.RiverVolumeRouter;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowOwnershipMigration;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Off-thread construction and server-thread acceptance barrier for the one-way full-snow migration plan. */
final class SurfaceSnowMigrationPlanRuntime {
    record Capture(long graphFingerprint,RiverVolumeRouter.Snapshot river,byte[] canopyDay,
                   Map<Integer, SurfaceSnowBudget.State> sparse,SurfaceSnowMarkerSavedData.State markers,
                   PlanetSnowpackCheckpoint.Source target,SurfaceSnowOwnershipMigration.SparseSource sparseSource,
                   FullFieldCanopyRunoffDay.Authority canopyAuthority,int maxCatchUpDays) {
        Capture {
            if(graphFingerprint==0||river==null||canopyDay==null||sparse==null||markers==null||target==null
                    ||sparseSource==null||canopyAuthority==null||maxCatchUpDays<0
                    ||maxCatchUpDays>SurfaceSnowOwnershipMigration.MAX_CATCH_UP_DAYS_PER_CELL)
                throw new IllegalArgumentException("invalid full snow migration capture");
            canopyDay=canopyDay.clone();sparse=Map.copyOf(sparse);
        }
        @Override public byte[] canopyDay(){return canopyDay.clone();}
        boolean sameAuthority(Capture other) {
            return other!=null&&graphFingerprint==other.graphFingerprint&&river.equals(other.river)
                    &&Arrays.equals(canopyDay,other.canopyDay)&&sparse.equals(other.sparse)&&markers.equals(other.markers)
                    &&target.equals(other.target)&&sparseSource.equals(other.sparseSource)
                    &&canopyAuthority.equals(other.canopyAuthority)&&maxCatchUpDays==other.maxCatchUpDays;
        }
    }
    record Candidate(Capture capture,SurfaceSnowDayEdgeMigration.Plan plan) {
        Candidate {if(capture==null||plan==null)throw new IllegalArgumentException("invalid full snow migration candidate");}
    }

    record Alignment(Capture capture,Map<Integer,SurfaceSnowBudget.State> cells,boolean complete) {
        Alignment {cells=Map.copyOf(cells);}
    }

    private SurfaceSnowMigrationPlanRuntime() {}

    /** Four oldest weather days per worker pass, so a long-unvisited sparse cell cannot prevent migration forever. */
    static CompletableFuture<Alignment> alignAsync(Capture capture,SurfaceSnowOwnershipMigration.PreparedDays days,
                                                   Executor executor) {
        return CompletableFuture.supplyAsync(()->{
            long boundary=capture.river().tick(),oldest=boundary;
            var cells=new java.util.TreeMap<Integer,SurfaceSnowBudget.State>(capture.sparse());
            var source=capture.sparseSource();
            for(var entry:cells.entrySet()) {
                var state=entry.getValue();int cell=entry.getKey();
                if(cell<0||cell>=capture.target().cells()||state.nextWeatherTick()>boundary
                        ||state.nextWeatherTick()%org.realisticworldgen.planet.Year.TICKS_A_DAY!=0
                        ||state.sourceIdentity()!=SurfaceSnowBudget.initial(source.modelFingerprint(),
                            source.forcingPolicyId(),cell,source.snowPolicy(),state.nextWeatherTick()).sourceIdentity())
                    throw new IllegalArgumentException("sparse snow alignment authority differs");
                oldest=Math.min(oldest,state.nextWeatherTick());
            }
            long end=Math.min(boundary,oldest+SurfaceSnowOwnershipMigration.MAX_CATCH_UP_DAYS_PER_CELL
                    *(long)org.realisticworldgen.planet.Year.TICKS_A_DAY);
            for(long tick=oldest;tick<end;tick+=org.realisticworldgen.planet.Year.TICKS_A_DAY) {
                var day=days.day(tick);
                if(day==null||day.fromTick()!=tick||day.source().identity()!=capture.target().forcingPolicyId()
                        ||day.source().cells()!=capture.target().cells())
                    throw new IllegalArgumentException("snow alignment forcing differs");
                for(var entry:cells.entrySet())if(entry.getValue().nextWeatherTick()==tick) {
                    var weather=day.cell(entry.getKey());
                    entry.setValue(SurfaceSnowBudget.advance(source.snowPolicy(),entry.getValue(),day.toTick(),
                            weather.precipitation(),weather.meanSurfaceCelsius()).state());
                }
            }
            return new Alignment(capture,cells,end==boundary);
        },executor);
    }

    static Capture installAlignment(Alignment aligned,SurfaceSnowMigrationJournalSavedData journal,
                                    SurfaceRiverFlowSavedData river,SurfaceSnowSavedData sparse,
                                    SurfaceSnowMarkerSavedData markers) {
        var expected=aligned.capture();
        var current=capture(journal,river,sparse,markers,expected.target(),expected.sparseSource(),
                expected.canopyAuthority(),expected.maxCatchUpDays());
        if(!expected.sameAuthority(current))throw new IllegalArgumentException("snow changed during alignment");
        if(!aligned.cells().equals(sparse.cells()))sparse.set(aligned.cells());
        return capture(journal,river,sparse,markers,expected.target(),expected.sparseSource(),
                expected.canopyAuthority(),expected.maxCatchUpDays());
    }

    /** Captures immutable inputs only while sparse ownership is still live and no migration journal exists. */
    static Capture capture(SurfaceSnowMigrationJournalSavedData journal,SurfaceRiverFlowSavedData river,
                           SurfaceSnowSavedData sparse,SurfaceSnowMarkerSavedData markers,
                           PlanetSnowpackCheckpoint.Source target,SurfaceSnowOwnershipMigration.SparseSource sparseSource,
                           FullFieldCanopyRunoffDay.Authority canopyAuthority,int maxCatchUpDays) {
        return capture(journal,false,river,sparse,markers,target,sparseSource,canopyAuthority,maxCatchUpDays);
    }

    /** Reconstructs the same plan after restart; the exact target combined owner may already be installed. */
    static Capture captureForRecovery(SurfaceSnowMigrationJournalSavedData journal,SurfaceRiverFlowSavedData river,
                           SurfaceSnowSavedData sparse,SurfaceSnowMarkerSavedData markers,
                           PlanetSnowpackCheckpoint.Source target,SurfaceSnowOwnershipMigration.SparseSource sparseSource,
                           FullFieldCanopyRunoffDay.Authority canopyAuthority,int maxCatchUpDays) {
        return capture(journal,true,river,sparse,markers,target,sparseSource,canopyAuthority,maxCatchUpDays);
    }

    private static Capture capture(SurfaceSnowMigrationJournalSavedData journal,boolean recovery,
                           SurfaceRiverFlowSavedData river,SurfaceSnowSavedData sparse,SurfaceSnowMarkerSavedData markers,
                           PlanetSnowpackCheckpoint.Source target,SurfaceSnowOwnershipMigration.SparseSource sparseSource,
                           FullFieldCanopyRunoffDay.Authority canopyAuthority,int maxCatchUpDays) {
        if(journal==null||journal.present()!=recovery||river==null||sparse==null||markers==null||!markers.initialized()
                ||(!recovery&&river.snowRunoffBridge().isPresent())
                ||river.pendingSnowMelt().isPresent()||!river.hasCanopyDay())
            throw new IllegalArgumentException("full snow migration is not at an unowned sparse boundary");
        return new Capture(river.graphFingerprint(),river.snapshot(),river.canopyDay(),sparse.cells(),markers.state(),
                target,sparseSource,canopyAuthority,maxCatchUpDays);
    }

    /** Performs the planet-sized checkpoint construction on a caller-owned worker. */
    static CompletableFuture<Candidate> prepareAsync(Capture capture,
            SurfaceSnowOwnershipMigration.PreparedDays forcingDays,Executor executor) {
        if(capture==null||forcingDays==null||executor==null)
            throw new IllegalArgumentException("missing full snow migration preparation input");
        return CompletableFuture.supplyAsync(()->new Candidate(capture,prepare(capture,forcingDays)),executor);
    }

    /** Acceptance performs only bounded checkpoint comparisons. Any intervening durable-owner mutation rejects the plan. */
    static void stage(SurfaceSnowMigrationJournalSavedData journal,Candidate candidate,
                      SurfaceRiverFlowSavedData river,SurfaceSnowSavedData sparse,
                      SurfaceSnowMarkerSavedData markers) {
        if(journal==null||candidate==null||journal.present())
            throw new IllegalArgumentException("full snow migration journal is already owned");
        var expected=candidate.capture();
        var current=capture(journal,river,sparse,markers,expected.target(),expected.sparseSource(),
                expected.canopyAuthority(),expected.maxCatchUpDays());
        if(!expected.sameAuthority(current))
            throw new IllegalArgumentException("full snow migration authority changed during preparation");
        journal.stage(candidate.plan(),sparse,markers,river);
    }

    /**
     * Installs the captured canopy checkpoint into the scratch river: a whole-day checkpoint through the day setter exactly
     * as before; a LEDGER level's 1,200-tick canopy slice (LW-11) as a hydrology-slice record routed from the boundary.
     */
    private static void installCanopy(SurfaceRiverFlowSavedData river,long graph,RiverVolumeRouter.Snapshot snapshot,byte[] encoded) {
        var checkpoint=org.realisticworldgen.planet.FullFieldCanopyRunoffSlice.decode(encoded);
        if(checkpoint.sliceTicks()==org.realisticworldgen.planet.Year.TICKS_A_DAY){river.prepareCanopyDay(graph,snapshot,encoded);return;}
        river.installSlice(graph,snapshot,new org.realisticworldgen.planet.HydrologySliceRecord(checkpoint.sliceStart(),
                checkpoint.sliceStart()+checkpoint.sliceTicks(),checkpoint,null,null),true);
    }

    private static SurfaceSnowDayEdgeMigration.Plan prepare(Capture capture,
            SurfaceSnowOwnershipMigration.PreparedDays forcingDays) {
        var river=new SurfaceRiverFlowSavedData();river.set(capture.graphFingerprint(),capture.river());
        installCanopy(river,capture.graphFingerprint(),capture.river(),capture.canopyDay());
        var sparse=new SurfaceSnowSavedData();sparse.set(capture.sparse());
        var markers=new SurfaceSnowMarkerSavedData();markers.set(capture.markers());
        return SurfaceSnowDayEdgeMigration.prepare(river,sparse,markers,capture.target(),capture.sparseSource(),
                capture.canopyAuthority(),capture.maxCatchUpDays(),forcingDays);
    }
}
