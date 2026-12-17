package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.realisticworldgen.planet.SurfaceSnowOwnershipMigration;

/** Durable identity and sparse positions for weather-owned {@link SurfaceSnowBlock} visual markers. */
public final class SurfaceSnowMarkerSavedData extends SavedData {
    public static final int SCHEMA=2;

    public record Cell(long sourceIdentity,Map<Long,Integer> markers) {
        public Cell {markers=validatedMarkers(markers);}
    }
    public record State(long modelFingerprint,Map<Integer,Cell> cells) {
        public State {cells=validatedCells(cells);}
    }
    private record RawMarker(int cell,long sourceIdentity,long position,int layers) {}
    private record Raw(int schema,boolean initialized,long modelFingerprint,List<RawMarker> markers) {}
    private static final Codec<RawMarker> MARKER_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("cell").forGetter(RawMarker::cell),
            Codec.LONG.fieldOf("source_identity").forGetter(RawMarker::sourceIdentity),
            Codec.LONG.fieldOf("position").forGetter(RawMarker::position),
            Codec.INT.fieldOf("layers").forGetter(RawMarker::layers)).apply(i,RawMarker::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            Codec.BOOL.fieldOf("initialized").forGetter(Raw::initialized),
            Codec.LONG.fieldOf("model_fingerprint").forGetter(Raw::modelFingerprint),
            MARKER_CODEC.listOf().fieldOf("markers").forGetter(Raw::markers)).apply(i,Raw::new));
    public static final Codec<SurfaceSnowMarkerSavedData> CODEC=RAW_CODEC.flatXmap(SurfaceSnowMarkerSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<SurfaceSnowMarkerSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_snow_markers"),
            SurfaceSnowMarkerSavedData::new,CODEC,DataFixTypes.LEVEL);

    private State state;
    private boolean persistedCodecOrigin;
    private Map<Long,Integer> positionOwners;
    private Map<Long,java.util.Set<Long>> chunkPositions;
    record OwnedMarker(int cell,long position,long sourceIdentity,int layers) {}
    private static final class VerifiedCells extends java.util.AbstractMap<Integer,Cell> {
        private static final int SHARDS=64;
        private final Map<Integer,Cell>[] shards;private final int size;
        @SuppressWarnings("unchecked") VerifiedCells(Map<Integer,Cell> cells){
            var mutable=(Map<Integer,Cell>[])new Map<?,?>[SHARDS];java.util.Arrays.setAll(mutable,ignored->new LinkedHashMap<>());
            cells.forEach((cell,value)->mutable[shard(cell)].put(cell,value));
            shards=(Map<Integer,Cell>[])new Map<?,?>[SHARDS];
            for(int i=0;i<SHARDS;i++)shards[i]=Collections.unmodifiableMap(new LinkedHashMap<>(mutable[i]));size=cells.size();
        }
        private VerifiedCells(Map<Integer,Cell>[] shards,int size){this.shards=shards;this.size=size;}
        VerifiedCells changed(Map<Integer,Cell> upserts,java.util.Set<Integer> removals) {
            var next=shards.clone();var dirty=new java.util.HashMap<Integer,Map<Integer,Cell>>();int count=size;
            for(int cell:removals) {var map=dirty.computeIfAbsent(shard(cell),i->new LinkedHashMap<>(shards[i]));if(map.remove(cell)!=null)count--;}
            for(var entry:upserts.entrySet()) {int cell=entry.getKey();var map=dirty.computeIfAbsent(shard(cell),i->new LinkedHashMap<>(shards[i]));if(map.put(cell,entry.getValue())==null)count++;}
            dirty.forEach((i,map)->next[i]=Collections.unmodifiableMap(new LinkedHashMap<>(map)));return new VerifiedCells(next,count);
        }
        @Override public java.util.Set<Entry<Integer,Cell>> entrySet(){return new java.util.AbstractSet<>() {
            @Override public int size(){return size;}
            @Override public java.util.Iterator<Entry<Integer,Cell>> iterator(){return new java.util.Iterator<>() {
                int shard;java.util.Iterator<Entry<Integer,Cell>> entries=java.util.Collections.emptyIterator();
                @Override public boolean hasNext(){while(!entries.hasNext()&&shard<SHARDS)entries=shards[shard++].entrySet().iterator();return entries.hasNext();}
                @Override public Entry<Integer,Cell> next(){if(!hasNext())throw new java.util.NoSuchElementException();return entries.next();}
            };}
        };}
        @Override public Cell get(Object key){return key instanceof Integer cell?shards[shard(cell)].get(cell):null;}
        @Override public int size(){return size;}
        private static int shard(int cell){return Integer.hashCode(cell)&(SHARDS-1);}
    }
    public SurfaceSnowMarkerSavedData() {}
    private SurfaceSnowMarkerSavedData(State state){this.state=state;}
    public boolean initialized(){return state!=null;}
    public State state(){return state;}
    boolean persistedCodecOrigin(){return persistedCodecOrigin;}

    /** Returns one cell's markers only when both model and cell-specific budget identity match. */
    public Map<Long,Integer> compatibleMarkers(int cell,long modelFingerprint,long sourceIdentity) {
        if(state==null||state.modelFingerprint()!=modelFingerprint)return Map.of();
        var saved=state.cells().get(cell);
        return saved!=null&&saved.sourceIdentity()==sourceIdentity?saved.markers():Map.of();
    }

    /** Exact persisted owner lookup independent of current model geometry; used only to retire stale provenance. */
    public java.util.OptionalInt ownerCell(long position) {
        if(state==null)return java.util.OptionalInt.empty();
        index();
        var owner=positionOwners.get(position);return owner==null?java.util.OptionalInt.empty():java.util.OptionalInt.of(owner);
    }

    /** Atomically replaces the complete marker snapshot; this does not place or remove blocks. */
    public void set(State state) {
        if(state==null)throw new IllegalArgumentException("missing surface-snow marker state");
        this.state=state;positionOwners=null;chunkPositions=null;persistedCodecOrigin=false;setDirty();
    }

    static Map<Long,Integer> editMarkers(Cell cell){return SnowMarkerMap.edit(cell==null?Map.of():cell.markers());}

    private void index() {
        if(positionOwners!=null)return;
        positionOwners=new java.util.HashMap<>();chunkPositions=new java.util.HashMap<>();
        if(state!=null)state.cells().forEach((cell,value)->value.markers().keySet().forEach(pos->{
            positionOwners.put(pos,cell);chunkPositions.computeIfAbsent(SnowMarkerMap.chunk(pos),ignored->new java.util.HashSet<>()).add(pos);
        }));
    }
    List<OwnedMarker> inChunk(int cx,int cz) {
        index();var positions=chunkPositions.get(net.minecraft.world.level.ChunkPos.pack(cx,cz));
        if(positions==null)return List.of();var result=new java.util.ArrayList<OwnedMarker>(positions.size());
        for(long pos:positions){int cell=positionOwners.get(pos);var owner=state.cells().get(cell);result.add(new OwnedMarker(cell,pos,owner.sourceIdentity(),owner.markers().get(pos)));}
        return List.copyOf(result);
    }

    /** Validates only changed ownership; untouched chunk pages and indexes survive a normal weather tick. */
    void setChangedCells(long fingerprint,Map<Integer,Cell> nextCells) {
        if(state==null||state.modelFingerprint()!=fingerprint){set(new State(fingerprint,nextCells));return;}
        index();var touched=new java.util.HashSet<Long>();var next=new LinkedHashMap<Integer,Cell>();
        for(var entry:nextCells.entrySet()) {
            if(entry.getKey()==null||entry.getKey()<0||entry.getValue()==null)throw new IllegalArgumentException("invalid surface-snow marker cell");
            if(!entry.getValue().markers().isEmpty())next.put(entry.getKey(),entry.getValue());
            Cell old=state.cells().get(entry.getKey());if(old==entry.getValue()||old!=null&&old.markers()==entry.getValue().markers())continue;
            var map=(SnowMarkerMap)entry.getValue().markers();
            if(old!=null&&map.parentIdentity==((SnowMarkerMap)old.markers()).identity)touched.addAll(map.changed);
            else {if(old!=null)touched.addAll(old.markers().keySet());touched.addAll(map.keySet());}
        }
        state.cells().forEach((cell,old)->{if(!next.containsKey(cell))touched.addAll(old.markers().keySet());});
        var additions=new java.util.HashMap<Long,Integer>();
        for(var entry:next.entrySet()) {
            Cell old=state.cells().get(entry.getKey());if(old==entry.getValue()||old!=null&&old.markers()==entry.getValue().markers())continue;
            var map=(SnowMarkerMap)entry.getValue().markers();
            Iterable<Long> candidates=old!=null&&map.parentIdentity==((SnowMarkerMap)old.markers()).identity?map.changed:map.keySet();
            for(long pos:candidates)if(map.containsKey(pos)) {
                Integer collision=additions.putIfAbsent(pos,entry.getKey());
                if(collision!=null&&!collision.equals(entry.getKey()))throw new IllegalArgumentException("marker position owned by multiple cells: "+pos);
                Integer owner=positionOwners.get(pos);
                if(owner!=null&&!owner.equals(entry.getKey())) {
                    Cell retained=next.get(owner);
                    if(retained!=null&&retained.markers().containsKey(pos))throw new IllegalArgumentException("marker position owned by multiple cells: "+pos);
                }
            }
        }
        for(long pos:touched) {
            Integer owner=additions.get(pos);
            if(owner==null) {
                Integer oldOwner=positionOwners.get(pos);Cell retained=oldOwner==null?null:next.get(oldOwner);
                if(retained!=null&&retained.markers().containsKey(pos))owner=oldOwner;
            }
            if(owner==null) {
                positionOwners.remove(pos);long chunk=SnowMarkerMap.chunk(pos);var positions=chunkPositions.get(chunk);
                if(positions!=null){positions.remove(pos);if(positions.isEmpty())chunkPositions.remove(chunk);}
            } else {positionOwners.put(pos,owner);chunkPositions.computeIfAbsent(SnowMarkerMap.chunk(pos),ignored->new java.util.HashSet<>()).add(pos);}
        }
        state=new State(fingerprint,new VerifiedCells(next));persistedCodecOrigin=false;setDirty();
    }

    /** Applies one projection tick's changed-cell delta without copying or scanning the global cell/marker snapshot. */
    void applyChanges(long fingerprint,SurfaceSnowMarkerBatch.Changes changes) {
        if(changes==null)throw new IllegalArgumentException("missing surface-snow marker changes");
        if(state==null||state.modelFingerprint()!=fingerprint) {
            if(!changes.removals().isEmpty())throw new IllegalArgumentException("cannot remove from an uninitialized marker snapshot");
            set(new State(fingerprint,changes.upserts()));return;
        }
        if(changes.upserts().isEmpty()&&changes.removals().isEmpty())return;
        index();
        for(int cell:changes.removals())if(cell<0)throw new IllegalArgumentException("invalid surface-snow marker cell");
        for(var entry:changes.upserts().entrySet())if(entry.getKey()<0||entry.getValue()==null||entry.getValue().markers().isEmpty())
            throw new IllegalArgumentException("invalid surface-snow marker cell");
        var current=(VerifiedCells)state.cells();var next=current.changed(changes.upserts(),changes.removals());
        var touched=new java.util.HashSet<Long>();
        var modified=new java.util.HashSet<Integer>(changes.removals());modified.addAll(changes.upserts().keySet());
        for(int cell:modified) {
            Cell old=current.get(cell),updated=next.get(cell);
            if(old==updated||old!=null&&updated!=null&&old.markers()==updated.markers())continue;
            if(old!=null&&updated!=null&&updated.markers() instanceof SnowMarkerMap map
                    &&old.markers() instanceof SnowMarkerMap prior&&map.parentIdentity==prior.identity)touched.addAll(map.changed);
            else {if(old!=null)touched.addAll(old.markers().keySet());if(updated!=null)touched.addAll(updated.markers().keySet());}
        }
        var additions=new java.util.HashMap<Long,Integer>();
        for(int cell:changes.upserts().keySet()) {
            Cell old=current.get(cell),updated=next.get(cell);var map=(SnowMarkerMap)updated.markers();
            Iterable<Long> candidates=old!=null&&old.markers() instanceof SnowMarkerMap prior
                    &&map.parentIdentity==prior.identity?map.changed:map.keySet();
            for(long pos:candidates)if(map.containsKey(pos)) {
                Integer collision=additions.putIfAbsent(pos,cell);
                if(collision!=null&&collision!=cell)throw new IllegalArgumentException("marker position owned by multiple cells: "+pos);
                Integer owner=positionOwners.get(pos);
                if(owner!=null&&owner!=cell) {Cell retained=next.get(owner);
                    if(retained!=null&&retained.markers().containsKey(pos))throw new IllegalArgumentException("marker position owned by multiple cells: "+pos);
                }
            }
        }
        for(long pos:touched) {
            Integer owner=additions.get(pos);
            if(owner==null) {Integer oldOwner=positionOwners.get(pos);Cell retained=oldOwner==null?null:next.get(oldOwner);
                if(retained!=null&&retained.markers().containsKey(pos))owner=oldOwner;}
            if(owner==null) {positionOwners.remove(pos);long chunk=SnowMarkerMap.chunk(pos);var positions=chunkPositions.get(chunk);
                if(positions!=null){positions.remove(pos);if(positions.isEmpty())chunkPositions.remove(chunk);}}
            else {positionOwners.put(pos,owner);chunkPositions.computeIfAbsent(SnowMarkerMap.chunk(pos),ignored->new java.util.HashSet<>()).add(pos);}
        }
        state=new State(fingerprint,next);persistedCodecOrigin=false;setDirty();
    }

    /** Pure day-boundary identity transaction; positions/layers are preserved and no world blocks are touched. */
    static State rebind(State existing,SurfaceSnowOwnershipMigration.Snapshot migration) {
        if(existing==null||migration==null||existing.modelFingerprint()!=migration.physical().source().modelFingerprint())
            throw new IllegalArgumentException("marker migration authority mismatch");
        var rebound=new LinkedHashMap<Integer,Cell>();
        for(var entry:migration.visualMarkers().entrySet()) {
            int cell=entry.getKey();var saved=existing.cells().get(cell);
            if(saved==null||!saved.markers().equals(entry.getValue().layers()))
                throw new IllegalArgumentException("marker migration content mismatch for cell "+cell);
            long oldSource=SurfaceSnowOwnershipMigration.sparseCellSource(migration,cell);
            long newSource=migration.physical().state(cell).sourceIdentity();
            if(saved.sourceIdentity()!=oldSource&&saved.sourceIdentity()!=newSource)
                throw new IllegalArgumentException("marker migration source mismatch for cell "+cell);
            rebound.put(cell,new Cell(newSource,saved.markers()));
        }
        if(existing.cells().size()!=rebound.size())throw new IllegalArgumentException("marker migration omits owned cells");
        return new State(existing.modelFingerprint(),rebound);
    }

    private Raw raw() {
        if(state==null)return new Raw(SCHEMA,false,0,List.of());
        return new Raw(SCHEMA,true,state.modelFingerprint(),state.cells().entrySet().stream()
                .flatMap(c->c.getValue().markers().entrySet().stream().map(e->new RawMarker(
                        c.getKey(),c.getValue().sourceIdentity(),e.getKey(),e.getValue())))
                .sorted(java.util.Comparator.comparingInt(RawMarker::cell).thenComparingLong(RawMarker::position)).toList());
    }

    private static DataResult<SurfaceSnowMarkerSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported surface-snow marker schema "+raw.schema());
            if(!raw.initialized()) {
                if(raw.modelFingerprint()!=0||!raw.markers().isEmpty())
                    throw new IllegalArgumentException("uninitialized surface-snow markers carry state");
                return DataResult.success(new SurfaceSnowMarkerSavedData());
            }
            var sources=new LinkedHashMap<Integer,Long>();var markers=new LinkedHashMap<Integer,LinkedHashMap<Long,Integer>>();
            var ownedPositions=new java.util.HashSet<Long>();
            for(var marker:raw.markers()) {
                if(marker.cell()<0||marker.layers()<1||marker.layers()>8)
                    throw new IllegalArgumentException("invalid marker at "+marker.position());
                var priorSource=sources.putIfAbsent(marker.cell(),marker.sourceIdentity());
                if(priorSource!=null&&priorSource!=marker.sourceIdentity())
                    throw new IllegalArgumentException("conflicting source for cell "+marker.cell());
                if(markers.computeIfAbsent(marker.cell(),ignored->new LinkedHashMap<>())
                        .putIfAbsent(marker.position(),marker.layers())!=null)
                    throw new IllegalArgumentException("duplicate marker at "+marker.position()+" in cell "+marker.cell());
                if(!ownedPositions.add(marker.position()))
                    throw new IllegalArgumentException("marker position owned by multiple cells: "+marker.position());
            }
            var cells=new LinkedHashMap<Integer,Cell>();
            markers.forEach((cell,positions)->cells.put(cell,new Cell(sources.get(cell),positions)));
            var decoded=new SurfaceSnowMarkerSavedData(new State(raw.modelFingerprint(),cells));
            decoded.persistedCodecOrigin=true;return DataResult.success(decoded);
        } catch(IllegalArgumentException e) {
            return DataResult.error(()->"invalid surface-snow marker data: "+e.getMessage());
        }
    }

    private static Map<Long,Integer> validatedMarkers(Map<Long,Integer> input) {
        return SnowMarkerMap.copyOf(input);
    }

    private static Map<Integer,Cell> validatedCells(Map<Integer,Cell> input) {
        if(input==null)throw new IllegalArgumentException("missing surface-snow marker cells");
        if(input instanceof VerifiedCells)return input;
        var copy=new LinkedHashMap<Integer,Cell>();var ownedPositions=new java.util.HashSet<Long>();
        for(var e:input.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            if(e.getKey()==null||e.getKey()<0||e.getValue()==null)
                throw new IllegalArgumentException("invalid surface-snow marker cell");
            for(long position:e.getValue().markers().keySet())if(!ownedPositions.add(position))
                throw new IllegalArgumentException("marker position owned by multiple cells: "+position);
            if(!e.getValue().markers().isEmpty())copy.put(e.getKey(),e.getValue());
        }
        return new VerifiedCells(copy);
    }
}
