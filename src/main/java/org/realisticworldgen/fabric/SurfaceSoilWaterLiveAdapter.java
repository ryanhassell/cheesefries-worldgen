package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;import java.util.*;

/** Server-thread barrier for replacing live shallow cells with one combined surface/soil/groundwater checkpoint. */
public final class SurfaceSoilWaterLiveAdapter {
    public record Prepared(SurfaceWetnessSavedData.Snapshot expectedSurface,
                           SurfaceSoilWaterCheckpoint.Snapshot combined) {
        public Prepared {if(expectedSurface==null||combined==null||!expectedSurface.sourceId().equals(combined.sourceId()))throw new IllegalArgumentException("invalid combined water preparation");}
        /** The installer checks this immediately before one atomic SavedData payload replacement. */
        public boolean stillCurrent(SurfaceWetnessSavedData data){return data!=null&&data.initialized()&&expectedSurface.equals(data.snapshot());}
    }
    private SurfaceSoilWaterLiveAdapter() {}

    /** Bootstrap owns no historical infiltration or drainage: both retained receivers begin at zero at the cursor. */
    public static Prepared prepare(SurfaceWetnessSavedData data,String expectedSource,
                                   SoilWaterRetentionLedger.Policy soilPolicy,
                                   ShallowGroundwaterBudget.Policy groundwaterPolicy,
                                   Collection<Long> selectedCells) {
        if(data==null||!data.initialized()||expectedSource==null||soilPolicy==null||groundwaterPolicy==null
                ||selectedCells==null||selectedCells.isEmpty())throw new IllegalArgumentException("live surface snapshot, source, water policies, and cells required");
        var surface=data.snapshot();if(!surface.sourceId().equals(expectedSource))throw new IllegalArgumentException("live wetness source changed");
        var selected=new TreeSet<Long>();for(Long id:selectedCells)if(id==null||id<0)throw new IllegalArgumentException("invalid combined water cell selection");else selected.add(id);
        if(selected.size()>SurfaceWetnessLiveService.MAX_CELLS)throw new IllegalArgumentException("combined water selection exceeds live bound");
        var cells=new ArrayList<SurfaceSoilWaterCheckpoint.Cell>();for(long id:selected){var state=surface.cells().get(id);if(state==null)throw new IllegalArgumentException("live wetness cell is not tracked: "+id);cells.add(new SurfaceSoilWaterCheckpoint.Cell(id,state.endSecond(),state.storageMm(),0));}
        return new Prepared(surface,new SurfaceSoilWaterCheckpoint.Snapshot(expectedSource,soilPolicy.id(),groundwaterPolicy.id(),cells));
    }

    public static Prepared prepare(SurfaceWetnessSavedData data,String expectedSource,
                                   SoilWaterRetentionLedger.Policy soilPolicy,Collection<Long> selectedCells) {
        return prepare(data,expectedSource,soilPolicy,ShallowGroundwaterBudget.Policy.shallow(),selectedCells);
    }

    /** Preserve every shallow cursor and storage value. Omitting a dormant cell would lose owned water. */
    public static Prepared prepareAll(SurfaceWetnessSavedData data,String expectedSource,
                                      SoilWaterRetentionLedger.Policy soilPolicy,
                                      ShallowGroundwaterBudget.Policy groundwaterPolicy) {
        if(data==null||!data.initialized()||expectedSource==null||soilPolicy==null||groundwaterPolicy==null)
            throw new IllegalArgumentException("live surface snapshot, source, and water policies required");
        var surface=data.snapshot();
        if(!surface.sourceId().equals(expectedSource)||data.combinedSnapshot().isPresent())
            throw new IllegalArgumentException("live shallow-water source or owner changed");
        var cells=new ArrayList<SurfaceSoilWaterCheckpoint.Cell>(surface.cells().size());
        for(var entry:surface.cells().entrySet()) {
            var state=entry.getValue();
            cells.add(new SurfaceSoilWaterCheckpoint.Cell(entry.getKey(),state.endSecond(),state.storageMm(),0));
        }
        return new Prepared(surface,new SurfaceSoilWaterCheckpoint.Snapshot(expectedSource,soilPolicy.id(),groundwaterPolicy.id(),cells));
    }

    public static Prepared prepareAll(SurfaceWetnessSavedData data,String expectedSource,
                                      SoilWaterRetentionLedger.Policy soilPolicy) {
        return prepareAll(data,expectedSource,soilPolicy,ShallowGroundwaterBudget.Policy.shallow());
    }
}
