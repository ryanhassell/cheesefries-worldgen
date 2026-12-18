package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.CaveRiverBackwaterOwnership;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary;
import org.realisticworldgen.planet.CaveRiverBackwaterState;
import org.realisticworldgen.planet.CaveRiverStages;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Per-level durable backwater payloads. Loading a body still requires its exact generated geometry authority. */
public final class CaveRiverBackwaterSavedData extends SavedData {
    public static final int SCHEMA=2;
    private static final int MAX_BODIES=100_000;
    private static final int MAX_CELLS_PER_BODY=540_000;

    private record RawCell(int x,int y,int z) {}
    private record RawReservoir(long planet,long body,long geometry,long clock,long tick,double storage,
                                double inflow,double outlet,double overflow) {}
    private record RawBody(long id,RawReservoir reservoir,List<RawCell> generated,List<RawCell> modified,
                           long graph,List<RawCell> flowing,List<RawCell> external) {}
    private record Raw(int schema,List<RawBody> bodies) {}

    private static final Codec<RawCell> CELL_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("x").forGetter(RawCell::x),
            Codec.INT.fieldOf("y").forGetter(RawCell::y),
            Codec.INT.fieldOf("z").forGetter(RawCell::z)
    ).apply(i,RawCell::new));
    private static final Codec<RawReservoir> RESERVOIR_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("planet").forGetter(RawReservoir::planet),
            Codec.LONG.fieldOf("body").forGetter(RawReservoir::body),
            Codec.LONG.fieldOf("geometry").forGetter(RawReservoir::geometry),
            Codec.LONG.fieldOf("clock").forGetter(RawReservoir::clock),
            Codec.LONG.fieldOf("tick").forGetter(RawReservoir::tick),
            Codec.DOUBLE.fieldOf("storage").forGetter(RawReservoir::storage),
            Codec.DOUBLE.fieldOf("inflow").forGetter(RawReservoir::inflow),
            Codec.DOUBLE.fieldOf("outlet").forGetter(RawReservoir::outlet),
            Codec.DOUBLE.fieldOf("overflow").forGetter(RawReservoir::overflow)
    ).apply(i,RawReservoir::new));
    private static final Codec<RawBody> BODY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("id").forGetter(RawBody::id),
            RESERVOIR_CODEC.fieldOf("reservoir").forGetter(RawBody::reservoir),
            CELL_CODEC.listOf().fieldOf("generated").forGetter(RawBody::generated),
            CELL_CODEC.listOf().fieldOf("modified").forGetter(RawBody::modified),
            Codec.LONG.fieldOf("flow_graph").forGetter(RawBody::graph),
            CELL_CODEC.listOf().fieldOf("flowing").forGetter(RawBody::flowing),
            CELL_CODEC.listOf().fieldOf("external").forGetter(RawBody::external)
    ).apply(i,RawBody::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            BODY_CODEC.listOf().fieldOf("bodies").forGetter(Raw::bodies)
    ).apply(i,Raw::new));

    public static final Codec<CaveRiverBackwaterSavedData> CODEC=RAW_CODEC.flatXmap(CaveRiverBackwaterSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<CaveRiverBackwaterSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"cave_river_backwater"),
            CaveRiverBackwaterSavedData::new,CODEC,DataFixTypes.LEVEL);

    private final Map<Long,CaveRiverBackwaterRuntimeBoundary.Persisted> bodies;
    public CaveRiverBackwaterSavedData(){bodies=new HashMap<>();}
    private CaveRiverBackwaterSavedData(Map<Long,CaveRiverBackwaterRuntimeBoundary.Persisted> loaded){bodies=new HashMap<>(loaded);}

    /** Returns no state for an unseen body; the caller must initialize it at a canonical weather tick. */
    public CaveRiverBackwaterRuntimeBoundary.Persisted get(long bodyId){return bodies.get(bodyId);}
    public int bodyCount(){return bodies.size();}

    /** Only saved water needs a guard before the geometry worker returns. */
    List<Long> wetBodies() {
        return bodies.entrySet().stream().filter(entry->!entry.getValue().ownership().generated().isEmpty()
                ||!entry.getValue().flow().snapshot().generatedFlow().isEmpty())
                .map(Map.Entry::getKey).sorted().toList();
    }

    /** Before graph validation the only permitted ownership change is permanent relinquishment.
     * No cell is ever claimed or written using the saved positions alone. */
    void relinquish(long id,CaveRiverStages.Cell cell) {
        var saved=bodies.get(id);
        if(saved==null)return;
        var sources=saved.ownership();
        var flow=saved.flow();
        var held=flow.snapshot();
        if(sources.generated().contains(cell)) {
            var generated=new HashSet<>(sources.generated());
            var modified=new HashSet<>(sources.playerModified());
            generated.remove(cell);
            modified.add(cell);
            sources=CaveRiverBackwaterOwnership.save(new CaveRiverBackwaterOwnership.Snapshot(
                    held.authority(),generated,modified));
        } else if(held.generatedFlow().contains(cell)) {
            var generated=new HashSet<>(held.generatedFlow());
            var external=new HashSet<>(held.externalTombstones());
            generated.remove(cell);
            external.add(cell);
            flow=new CaveRiverBackwaterFlowOwnership.Ledger(flow.graphFingerprint(),
                    new CaveRiverBackwaterFlowOwnership.Snapshot(held.authority(),generated,external));
        } else return;
        bodies.put(id,new CaveRiverBackwaterRuntimeBoundary.Persisted(saved.reservoir(),sources,flow));
        setDirty();
    }

    /** Call only after all loaded-chunk writes for a transaction have succeeded. */
    public void put(CaveRiverBackwaterRuntimeBoundary.Runtime runtime) {
        if(runtime==null)throw new IllegalArgumentException("missing backwater runtime");
        var saved=CaveRiverBackwaterRuntimeBoundary.save(runtime);
        long bodyId=runtime.reservoir().authority().bodyId();
        if(!bodies.containsKey(bodyId)&&bodies.size()>=MAX_BODIES)throw new IllegalArgumentException("too many backwater bodies");
        if((long)saved.ownership().generated().size()+saved.ownership().playerModified().size()
                +saved.flow().snapshot().generatedFlow().size()+saved.flow().snapshot().externalTombstones().size()>MAX_CELLS_PER_BODY)
            throw new IllegalArgumentException("too many owned cells");
        var previous=bodies.get(bodyId);
        if(previous!=null&&(!previous.flow().snapshot().authority().equals(saved.flow().snapshot().authority())
                ||previous.flow().graphFingerprint()!=saved.flow().graphFingerprint()))
            throw new IllegalArgumentException("backwater authority changed");
        bodies.put(bodyId,saved);
        setDirty();
    }

    private Raw raw() {
        var values=new ArrayList<RawBody>(bodies.size());
        bodies.entrySet().stream().sorted((a,b)->Long.compareUnsigned(a.getKey(),b.getKey())).forEach(entry->{
            var payload=entry.getValue();var state=payload.reservoir();var ownership=payload.ownership();
            values.add(new RawBody(entry.getKey(),new RawReservoir(state.planetFingerprint(),state.bodyId(),
                    state.geometryFingerprint(),state.clockId(),state.tick(),state.storage(),
                    state.cumulativeInflow(),state.cumulativeOutlet(),state.cumulativeOverflow()),
                    cells(ownership.generated()),cells(ownership.playerModified()),payload.flow().graphFingerprint(),
                    sorted(payload.flow().snapshot().generatedFlow()),sorted(payload.flow().snapshot().externalTombstones())));
        });
        return new Raw(SCHEMA,List.copyOf(values));
    }

    private static List<RawCell> sorted(Set<CaveRiverStages.Cell> cells) {
        return cells(cells.stream().sorted(java.util.Comparator.comparingInt(CaveRiverStages.Cell::x)
                .thenComparingInt(CaveRiverStages.Cell::y).thenComparingInt(CaveRiverStages.Cell::z)).toList());
    }
    private static List<RawCell> cells(List<CaveRiverStages.Cell> source) {
        return source.stream().map(c->new RawCell(c.x(),c.y(),c.z())).toList();
    }
    private static List<CaveRiverStages.Cell> cellsFrom(List<RawCell> source) {
        return source.stream().map(c->new CaveRiverStages.Cell(c.x(),c.y(),c.z())).toList();
    }
    private static DataResult<CaveRiverBackwaterSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)throw new IllegalArgumentException("unsupported schema "+raw.schema());
            if(raw.bodies().size()>MAX_BODIES)throw new IllegalArgumentException("too many bodies");
            var loaded=new HashMap<Long,CaveRiverBackwaterRuntimeBoundary.Persisted>();
            for(var body:raw.bodies()) {
                var source=body.reservoir();
                if(body.id()!=source.body())throw new IllegalArgumentException("body identity mismatch");
                if((long)body.generated().size()+body.modified().size()+body.flowing().size()+body.external().size()>MAX_CELLS_PER_BODY)
                    throw new IllegalArgumentException("too many owned cells");
                var generated=cellsFrom(body.generated());
                var modified=cellsFrom(body.modified());
                Set<CaveRiverStages.Cell> all=new HashSet<>(generated);
                if(all.size()!=generated.size())throw new IllegalArgumentException("duplicate generated cell");
                for(var cell:modified)if(!all.add(cell))throw new IllegalArgumentException("duplicate or overlapping owned cell");
                var flowing=cellsFrom(body.flowing());
                var external=cellsFrom(body.external());
                for(var group:List.of(flowing,external))for(var cell:group)
                    if(!all.add(cell))throw new IllegalArgumentException("duplicate or overlapping flow ownership");
                var authority=new CaveRiverBackwaterState.Authority(source.planet(),source.body(),source.geometry(),source.clock());
                new CaveRiverBackwaterState.State(authority,source.tick(),source.storage(),source.inflow(),source.outlet(),source.overflow());
                var reservoir=new CaveRiverBackwaterState.Saved(source.planet(),source.body(),source.geometry(),source.clock(),
                        source.tick(),source.storage(),source.inflow(),source.outlet(),source.overflow());
                var ownership=new CaveRiverBackwaterOwnership.Saved(source.planet(),source.body(),source.geometry(),source.clock(),
                        generated,modified);
                var flow=new CaveRiverBackwaterFlowOwnership.Ledger(body.graph(),
                        new CaveRiverBackwaterFlowOwnership.Snapshot(authority,Set.copyOf(flowing),Set.copyOf(external)));
                if(loaded.putIfAbsent(body.id(),new CaveRiverBackwaterRuntimeBoundary.Persisted(reservoir,ownership,flow))!=null)
                    throw new IllegalArgumentException("duplicate backwater body");
            }
            return DataResult.success(new CaveRiverBackwaterSavedData(loaded));
        } catch(IllegalArgumentException e) {
            return DataResult.error(()->"invalid cave backwater save: "+e.getMessage());
        }
    }
}
