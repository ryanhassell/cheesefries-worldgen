package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.SurfaceWetnessBudget;
import org.realisticworldgen.planet.SurfaceSoilWaterCheckpoint;
import org.realisticworldgen.planet.SoilWaterRetentionLedger;
import org.realisticworldgen.planet.ShallowGroundwaterBudget;

import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Optional;

/** Durable sparse surface/root-zone/shallow-groundwater ledger with exact per-cell cursors. */
public final class SurfaceWetnessSavedData extends SavedData {
    public static final int SCHEMA=3;
    private static final int LEGACY_SCHEMA=1;
    private static final int SOIL_SCHEMA=2;
    public static final int MAX_CELLS=4_096;
    public static final int MAX_SOURCE_LENGTH=128;
    public static final double MAX_STORAGE_MM=100;

    private record RawCell(long id,long endSecond,double storageMm,Optional<Double> soilStorageMm,
                           Optional<Double> groundwaterStorageMm,Optional<Double> cumulativeDrainageInMm,
                           Optional<Double> cumulativeCapillaryReturnMm,Optional<Double> cumulativeDeepRechargeMm) {}
    private record Raw(int schema,boolean initialized,String sourceId,Optional<Long> soilPolicyId,
                       Optional<Long> groundwaterPolicyId,List<RawCell> cells) {}

    private static final Codec<RawCell> CELL_CODEC=RecordCodecBuilder.create(i->i.group(
        Codec.LONG.fieldOf("id").forGetter(RawCell::id),
        Codec.LONG.fieldOf("end_second").forGetter(RawCell::endSecond),
        Codec.DOUBLE.fieldOf("storage_mm").forGetter(RawCell::storageMm),
        Codec.DOUBLE.optionalFieldOf("soil_storage_mm").forGetter(RawCell::soilStorageMm),
        Codec.DOUBLE.optionalFieldOf("groundwater_storage_mm").forGetter(RawCell::groundwaterStorageMm),
        Codec.DOUBLE.optionalFieldOf("cumulative_drainage_in_mm").forGetter(RawCell::cumulativeDrainageInMm),
        Codec.DOUBLE.optionalFieldOf("cumulative_capillary_return_mm").forGetter(RawCell::cumulativeCapillaryReturnMm),
        Codec.DOUBLE.optionalFieldOf("cumulative_deep_recharge_mm").forGetter(RawCell::cumulativeDeepRechargeMm)
    ).apply(i,RawCell::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
        Codec.INT.fieldOf("schema").forGetter(Raw::schema),
        Codec.BOOL.fieldOf("initialized").forGetter(Raw::initialized),
        Codec.STRING.fieldOf("source_id").forGetter(Raw::sourceId),
        Codec.LONG.optionalFieldOf("soil_policy_id").forGetter(Raw::soilPolicyId),
        Codec.LONG.optionalFieldOf("groundwater_policy_id").forGetter(Raw::groundwaterPolicyId),
        CELL_CODEC.listOf(0,MAX_CELLS).fieldOf("cells").forGetter(Raw::cells)
    ).apply(i,Raw::new));

    public static final Codec<SurfaceWetnessSavedData> CODEC=RAW_CODEC.flatXmap(SurfaceWetnessSavedData::decode,
        data->DataResult.success(data.raw()));
    public static final SavedDataType<SurfaceWetnessSavedData> TYPE=new SavedDataType<>(
        Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_wetness"),
        SurfaceWetnessSavedData::new,CODEC,DataFixTypes.LEVEL);

    /** Cursor and shallow storage for one independently advanced sparse cell. */
    public record CellState(long endSecond,double storageMm) {
        public CellState {
            if(endSecond<0)throw new IllegalArgumentException("negative surface wetness cursor");
            validateStorage(storageMm);
        }
    }

    /** One source identity with independently advancing sparse cells. */
    public record Snapshot(String sourceId,Map<Long,CellState> cells) {
        public Snapshot {
            validateSource(sourceId);
            cells=canonicalCells(cells);
        }
    }

    private Snapshot snapshot;
    private SurfaceSoilWaterCheckpoint.Snapshot combined;
    public SurfaceWetnessSavedData() {}
    private SurfaceWetnessSavedData(Snapshot snapshot,SurfaceSoilWaterCheckpoint.Snapshot combined){this.snapshot=snapshot;this.combined=combined;}
    public boolean initialized(){return snapshot!=null;}
    public Snapshot snapshot(){return snapshot;}
    /** Present after the live service has installed atomic surface/root-zone/groundwater ownership. */
    public Optional<SurfaceSoilWaterCheckpoint.Snapshot> combinedSnapshot(){return Optional.ofNullable(combined);}

    /**
     * Installs one already-prepared combined payload after a compare-before-install check.
     * The live service uses this once when migrating a shallow-only save; no earlier infiltration or drainage is inferred.
     */
    public void installCombined(Snapshot expectedSurface,SurfaceSoilWaterCheckpoint.Snapshot prepared) {
        if(combined!=null)throw new IllegalStateException("combined surface/root-zone state is already installed");
        if(expectedSurface==null||prepared==null||!expectedSurface.equals(snapshot))
            throw new IllegalStateException("surface wetness changed before combined install");
        validateCombined(snapshot,prepared);combined=prepared;setDirty();
    }

    /**
     * Advances one already-installed combined snapshot after an exact compare barrier. The full pure transition is
     * evaluated before surface, root-zone, and groundwater terminal values are replaced together.
     */
    public SurfaceSoilWaterCheckpoint.Advance advanceCombined(
        SurfaceSoilWaterCheckpoint.Snapshot expectedCombined,SoilWaterRetentionLedger.Policy soilPolicy,
        ShallowGroundwaterBudget.Policy groundwaterPolicy,
        Map<Long,SurfaceWetnessBudget.Forcing> selected) {
        if(combined==null)throw new IllegalStateException("combined surface/root-zone state is not installed");
        if(expectedCombined==null||!combined.equals(expectedCombined))
            throw new IllegalStateException("combined surface/root-zone state changed before advance");
        var terminal=SurfaceSoilWaterCheckpoint.advance(expectedCombined,soilPolicy,groundwaterPolicy,selected);
        var terminalSurface=snapshotFrom(terminal.snapshot());validateCombined(terminalSurface,terminal.snapshot());
        snapshot=terminalSurface;combined=terminal.snapshot();setDirty();return terminal;
    }

    /** Compatibility overload using the live shallow-groundwater policy. */
    public SurfaceSoilWaterCheckpoint.Advance advanceCombined(
        SurfaceSoilWaterCheckpoint.Snapshot expectedCombined,SoilWaterRetentionLedger.Policy soilPolicy,
        Map<Long,SurfaceWetnessBudget.Forcing> selected) {
        return advanceCombined(expectedCombined,soilPolicy,ShallowGroundwaterBudget.Policy.shallow(),selected);
    }

    /** Adds one reconstructed shallow cell with zero root-zone and groundwater history. */
    public SurfaceSoilWaterCheckpoint.Snapshot admitCombined(
        SurfaceSoilWaterCheckpoint.Snapshot expectedCombined,SoilWaterRetentionLedger.Policy soilPolicy,
        ShallowGroundwaterBudget.Policy groundwaterPolicy,
        String sourceId,long cellId,long endSecond,double surfaceStorageMm) {
        if(combined==null)throw new IllegalStateException("combined surface/root-zone state is not installed");
        if(expectedCombined==null||!combined.equals(expectedCombined))
            throw new IllegalStateException("combined surface/root-zone state changed before admission");
        validateSource(sourceId);
        if(soilPolicy==null||groundwaterPolicy==null||combined.soilPolicyId()!=soilPolicy.id()
                ||combined.groundwaterPolicyId()!=groundwaterPolicy.id()||!combined.sourceId().equals(sourceId))
            throw new IllegalArgumentException("combined admission source or water policy changed");
        if(combined.cell(cellId)!=null)throw new IllegalArgumentException("combined water cell is already tracked: "+cellId);
        var cells=new ArrayList<>(combined.cells());
        cells.add(new SurfaceSoilWaterCheckpoint.Cell(cellId,endSecond,surfaceStorageMm,0));
        var terminal=new SurfaceSoilWaterCheckpoint.Snapshot(sourceId,soilPolicy.id(),groundwaterPolicy.id(),cells);
        var terminalSurface=snapshotFrom(terminal);validateCombined(terminalSurface,terminal);
        snapshot=terminalSurface;combined=terminal;setDirty();return terminal;
    }

    /** Compatibility overload using the live shallow-groundwater policy. */
    public SurfaceSoilWaterCheckpoint.Snapshot admitCombined(
        SurfaceSoilWaterCheckpoint.Snapshot expectedCombined,SoilWaterRetentionLedger.Policy soilPolicy,
        String sourceId,long cellId,long endSecond,double surfaceStorageMm) {
        return admitCombined(expectedCombined,soilPolicy,ShallowGroundwaterBudget.Policy.shallow(),sourceId,
            cellId,endSecond,surfaceStorageMm);
    }

    /** Establishes ownership and a cursor. This is storage only and does not credit any runoff ledger. */
    public void initialize(String sourceId,Map<Long,CellState> cells) {
        if(initialized())throw new IllegalStateException("surface wetness is already initialized");
        snapshot=new Snapshot(sourceId,cells);setDirty();
    }

    /** A new weather authority cannot inherit old surface water or cursors. No runoff is credited by this reset. */
    public void reanchor(String sourceId) {
        if(!initialized())throw new IllegalStateException("surface wetness is not initialized");
        validateSource(sourceId);
        if(snapshot.sourceId().equals(sourceId))return;
        snapshot=new Snapshot(sourceId,Map.of());combined=null;setDirty();
    }

    /**
     * Rewrites the persisted source identity in place when the router takes over authority (P3-8, PHASE3-TASKS section 4):
     * every cell, cursor, surface, root-zone and groundwater value is kept exactly, nothing is re-anchored or replayed.
     * Refuses unless the stored identity is {@code expectedOldId}, so a foreign identity can never be adopted.
     */
    public void rebind(String expectedOldId,String newId) {
        if(!initialized())throw new IllegalStateException("surface wetness is not initialized");
        validateSource(expectedOldId);validateSource(newId);
        if(!snapshot.sourceId().equals(expectedOldId))throw new IllegalArgumentException("surface wetness identity is not the expected one");
        if(expectedOldId.equals(newId))return;
        snapshot=new Snapshot(newId,snapshot.cells());
        if(combined!=null)combined=new SurfaceSoilWaterCheckpoint.Snapshot(newId,combined.soilPolicyId(),
            combined.groundwaterPolicyId(),combined.cells());
        setDirty();
    }

    /** Adds a newly admitted cell at an explicitly reconstructed cursor without changing existing cells. */
    public void track(String sourceId,long cellId,long endSecond,double storageMm) {
        requireShallowOnly();
        if(!initialized())throw new IllegalStateException("surface wetness is not initialized");
        validateSource(sourceId);
        if(!snapshot.sourceId().equals(sourceId))throw new IllegalArgumentException("surface wetness source changed");
        if(snapshot.cells().containsKey(cellId))throw new IllegalArgumentException("surface wetness cell is already tracked");
        var cells=new LinkedHashMap<>(snapshot.cells());cells.put(cellId,new CellState(endSecond,storageMm));
        snapshot=new Snapshot(sourceId,cells);setDirty();
    }

    /** Advances selected cells contiguously while retaining every unselected cell and its older cursor. */
    public void advance(String sourceId,long startSecond,long endSecond,Map<Long,Double> selectedCells) {
        requireShallowOnly();
        if(!initialized())throw new IllegalStateException("surface wetness is not initialized");
        validateSource(sourceId);
        if(!snapshot.sourceId().equals(sourceId))throw new IllegalArgumentException("surface wetness source changed");
        if(selectedCells==null||selectedCells.isEmpty())throw new IllegalArgumentException("no surface wetness cells selected");
        final long duration;
        try { duration=Math.subtractExact(endSecond,startSecond); }
        catch(ArithmeticException ex){throw new IllegalArgumentException("interval duration overflows",ex);}
        if(duration<=0||duration>SurfaceWetnessBudget.MAX_INTERVAL_SECONDS)
            throw new IllegalArgumentException("interval duration is outside wetness budget bounds");
        var cells=new LinkedHashMap<>(snapshot.cells());
        for(var entry:selectedCells.entrySet()) {
            var previous=cells.get(entry.getKey());
            if(previous==null)throw new IllegalArgumentException("surface wetness cell is not tracked: "+entry.getKey());
            if(previous.endSecond()!=startSecond)
                throw new IllegalArgumentException("interval does not begin at cell cursor: "+entry.getKey());
            cells.put(entry.getKey(),new CellState(endSecond,entry.getValue()));
        }
        snapshot=new Snapshot(sourceId,cells);setDirty();
    }

    /** Runs explicit source-bound budget forcings first, then atomically installs all terminal storages. No runoff owner is credited. */
    public Map<Long,SurfaceWetnessBudget.Result> advanceBudget(String sourceId,Map<Long,SurfaceWetnessBudget.Forcing> selected) {
        requireShallowOnly();
        if(!initialized())throw new IllegalStateException("surface wetness is not initialized");
        validateSource(sourceId);if(!snapshot.sourceId().equals(sourceId))throw new IllegalArgumentException("surface wetness source changed");
        if(selected==null||selected.isEmpty())throw new IllegalArgumentException("no surface wetness forcings selected");
        var results=new TreeMap<Long,SurfaceWetnessBudget.Result>();
        for(var entry:new TreeMap<>(selected).entrySet()) {
            var cell=snapshot.cells().get(entry.getKey());var forcing=entry.getValue();
            if(cell==null||forcing==null)throw new IllegalArgumentException("missing tracked wetness cell or forcing: "+entry.getKey());
            if(!forcing.sourceId().equals(sourceId))throw new IllegalArgumentException("wetness forcing source changed");
            var before=new SurfaceWetnessBudget.State(sourceId,cell.endSecond(),cell.storageMm());
            var result=SurfaceWetnessBudget.step(before,forcing);validateStorage(result.state().storageMm());results.put(entry.getKey(),result);
        }
        var cells=new LinkedHashMap<>(snapshot.cells());for(var entry:results.entrySet())cells.put(entry.getKey(),new CellState(entry.getValue().state().endSecond(),entry.getValue().state().storageMm()));
        snapshot=new Snapshot(sourceId,cells);setDirty();return Collections.unmodifiableMap(results);
    }

    private Raw raw() {
        if(snapshot==null)return new Raw(SCHEMA,false,"",Optional.empty(),Optional.empty(),List.of());
        return new Raw(SCHEMA,true,snapshot.sourceId(),combined==null?Optional.empty():Optional.of(combined.soilPolicyId()),
            combined==null?Optional.empty():Optional.of(combined.groundwaterPolicyId()),snapshot.cells().entrySet().stream()
            .map(e->{var cell=combined==null?null:combined.cell(e.getKey());return new RawCell(e.getKey(),e.getValue().endSecond(),
                e.getValue().storageMm(),cell==null?Optional.empty():Optional.of(cell.soilStorageMm()),
                cell==null?Optional.empty():Optional.of(cell.groundwaterStorageMm()),
                cell==null?Optional.empty():Optional.of(cell.cumulativeDrainageInMm()),
                cell==null?Optional.empty():Optional.of(cell.cumulativeCapillaryReturnMm()),
                cell==null?Optional.empty():Optional.of(cell.cumulativeDeepRechargeMm()));}).toList());
    }

    private static DataResult<SurfaceWetnessSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=LEGACY_SCHEMA&&raw.schema()!=SOIL_SCHEMA&&raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported surface wetness schema "+raw.schema());
            if(raw.schema()==LEGACY_SCHEMA&&(raw.soilPolicyId().isPresent()||raw.groundwaterPolicyId().isPresent()
                    ||raw.cells().stream().anyMatch(c->c.soilStorageMm().isPresent()||hasGroundwater(c))))
                throw new IllegalArgumentException("legacy surface wetness carries root-zone state");
            if(raw.schema()==SOIL_SCHEMA&&(raw.groundwaterPolicyId().isPresent()||raw.cells().stream().anyMatch(SurfaceWetnessSavedData::hasGroundwater)))
                throw new IllegalArgumentException("soil-only surface wetness carries groundwater state");
            if(!raw.initialized()) {
                if(!raw.sourceId().isEmpty()||raw.soilPolicyId().isPresent()||raw.groundwaterPolicyId().isPresent()||!raw.cells().isEmpty())
                    throw new IllegalArgumentException("uninitialized surface wetness carries state");
                return DataResult.success(new SurfaceWetnessSavedData());
            }
            validateSource(raw.sourceId());
            var cells=new LinkedHashMap<Long,CellState>();
            for(var cell:raw.cells()) {
                validateStorage(cell.storageMm());
                if(cells.putIfAbsent(cell.id(),new CellState(cell.endSecond(),cell.storageMm()))!=null)
                    throw new IllegalArgumentException("duplicate surface wetness cell "+cell.id());
            }
            var surface=new Snapshot(raw.sourceId(),cells);
            SurfaceSoilWaterCheckpoint.Snapshot combined=null;
            if(raw.soilPolicyId().isPresent()) {
                var combinedCells=new java.util.ArrayList<SurfaceSoilWaterCheckpoint.Cell>();
                long groundwaterPolicy=raw.schema()==SOIL_SCHEMA?ShallowGroundwaterBudget.Policy.shallow().id()
                    :raw.groundwaterPolicyId().orElseThrow(()->new IllegalArgumentException("combined state lacks groundwater policy"));
                for(var cell:raw.cells())combinedCells.add(raw.schema()==SOIL_SCHEMA
                    ?new SurfaceSoilWaterCheckpoint.Cell(cell.id(),cell.endSecond(),cell.storageMm(),
                        cell.soilStorageMm().orElseThrow(()->new IllegalArgumentException("combined cell lacks root-zone storage")))
                    :new SurfaceSoilWaterCheckpoint.Cell(cell.id(),cell.endSecond(),cell.storageMm(),
                        cell.soilStorageMm().orElseThrow(()->new IllegalArgumentException("combined cell lacks root-zone storage")),
                        required(cell.groundwaterStorageMm(),"groundwater storage"),required(cell.cumulativeDrainageInMm(),"drainage input"),
                        required(cell.cumulativeCapillaryReturnMm(),"capillary return"),required(cell.cumulativeDeepRechargeMm(),"deep recharge")));
                combined=new SurfaceSoilWaterCheckpoint.Snapshot(raw.sourceId(),raw.soilPolicyId().get(),groundwaterPolicy,combinedCells);
                validateCombined(surface,combined);
            } else if(raw.groundwaterPolicyId().isPresent()||raw.cells().stream().anyMatch(c->c.soilStorageMm().isPresent()||hasGroundwater(c)))
                throw new IllegalArgumentException("combined storage lacks water policies");
            return DataResult.success(new SurfaceWetnessSavedData(surface,combined));
        } catch(IllegalArgumentException e) {
            return DataResult.error(()->"invalid surface wetness data: "+e.getMessage());
        }
    }

    private static boolean hasGroundwater(RawCell cell) {
        return cell.groundwaterStorageMm().isPresent()||cell.cumulativeDrainageInMm().isPresent()
            ||cell.cumulativeCapillaryReturnMm().isPresent()||cell.cumulativeDeepRechargeMm().isPresent();
    }
    private static double required(Optional<Double> value,String name) {
        return value.orElseThrow(()->new IllegalArgumentException("combined cell lacks "+name));
    }

    private static Map<Long,CellState> canonicalCells(Map<Long,CellState> cells) {
        if(cells==null)throw new IllegalArgumentException("missing surface wetness cells");
        if(cells.size()>MAX_CELLS)throw new IllegalArgumentException("too many surface wetness cells");
        var sorted=new java.util.TreeMap<Long,CellState>();
        for(var entry:cells.entrySet()) {
            if(entry.getKey()==null||entry.getKey()<0||entry.getValue()==null)
                throw new IllegalArgumentException("null or negative surface wetness cell");
            sorted.put(entry.getKey(),entry.getValue());
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
    }
    private static void validateSource(String sourceId) {
        if(sourceId==null||sourceId.isBlank()||sourceId.length()>MAX_SOURCE_LENGTH)
            throw new IllegalArgumentException("surface wetness source must be nonblank and at most "+MAX_SOURCE_LENGTH+" characters");
    }
    private static void validateStorage(double storageMm) {
        if(!Double.isFinite(storageMm)||storageMm<0||storageMm>MAX_STORAGE_MM)
            throw new IllegalArgumentException("surface wetness storage must be in 0.."+MAX_STORAGE_MM+" mm");
    }
    private void requireShallowOnly(){if(combined!=null)throw new IllegalStateException("combined surface/root-zone state requires its atomic advancement service");}
    private static Snapshot snapshotFrom(SurfaceSoilWaterCheckpoint.Snapshot combined) {
        var cells=new LinkedHashMap<Long,CellState>();
        for(var cell:combined.cells())cells.put(cell.id(),new CellState(cell.endSecond(),cell.surfaceStorageMm()));
        return new Snapshot(combined.sourceId(),cells);
    }
    private static void validateCombined(Snapshot surface,SurfaceSoilWaterCheckpoint.Snapshot combined) {
        if(!surface.sourceId().equals(combined.sourceId())||surface.cells().size()!=combined.cells().size())throw new IllegalArgumentException("combined water source or shape differs from shallow state");
        for(var entry:surface.cells().entrySet()) {var cell=combined.cell(entry.getKey());var shallow=entry.getValue();if(cell==null||cell.endSecond()!=shallow.endSecond()||Double.compare(cell.surfaceStorageMm(),shallow.storageMm())!=0)throw new IllegalArgumentException("combined water does not exactly preserve shallow cell "+entry.getKey());}
    }
}
