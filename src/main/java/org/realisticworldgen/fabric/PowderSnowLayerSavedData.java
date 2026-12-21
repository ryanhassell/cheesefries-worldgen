package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.*;

/** Exact persisted ownership for weather-created powder columns; each list entry is one vertical block's layers. */
public final class PowderSnowLayerSavedData extends SavedData {
    static final int SCHEMA=2,LEGACY_MAX_COLUMNS=16_384,MAX_COLUMNS_PER_CHUNK=4_096,MAX_OWNED_BLOCKS_PER_CHUNK=65_536;
    /**
     * One logical surface column. Entry zero is at {@code anchor}; later entries begin at {@code stackOffset} and
     * continue upward. The offset is two for an intact tall plant and one for every other supported base.
     * {@code commandedTarget} is the absolute historical command depth still owed after a staggered first-cover write;
     * zero means this column carries no command debt.
     */
    public record Column(int cell,long sourceIdentity,int stackOffset,int baseCapacity,int commandedTarget,List<Integer> layers) {
        public Column(int cell,long sourceIdentity,int stackOffset,List<Integer> layers) {
            this(cell,sourceIdentity,stackOffset,stackOffset==2?16:8,0,layers);
        }
        public Column(int cell,long sourceIdentity,int stackOffset,int baseCapacity,List<Integer> layers) {
            this(cell,sourceIdentity,stackOffset,baseCapacity,0,layers);
        }
        public Column {
            if(cell<0||stackOffset<1||stackOffset>2||baseCapacity<1||baseCapacity>16
                    ||commandedTarget<0||commandedTarget>PowderSnowStormPolicy.MAX_TOTAL_LAYERS
                    ||layers==null||layers.isEmpty()||layers.size()>4)
                throw new IllegalArgumentException("invalid powder column");
            layers=List.copyOf(layers);
            for(int i=0;i<layers.size();i++) {
                int capacity=i==0?baseCapacity:8;
                if(layers.get(i)<1||layers.get(i)>capacity||i<layers.size()-1&&layers.get(i)!=capacity)
                throw new IllegalArgumentException("invalid powder column layers");
            }
            if(layers.stream().mapToInt(Integer::intValue).sum()>PowderSnowStormPolicy.MAX_TOTAL_LAYERS)
                throw new IllegalArgumentException("powder column exceeds bounded depth");
        }
        int totalLayers(){return layers.stream().mapToInt(Integer::intValue).sum();}
        BlockPos position(BlockPos anchor,int index){return index==0?anchor:anchor.above(stackOffset+index-1);}
        List<BlockPos> occupied(BlockPos anchor) {
            var positions=new ArrayList<BlockPos>(layers.size()+(stackOffset==2?1:0));positions.add(anchor);
            if(stackOffset==2)positions.add(anchor.above());
            for(int i=1;i<layers.size();i++)positions.add(position(anchor,i));
            return List.copyOf(positions);
        }
    }
    private record RawColumn(long base,int cell,long sourceIdentity,int stackOffset,int baseCapacity,int commandedTarget,List<Integer> layers) {}
    private record Raw(int schema,boolean initialized,long modelFingerprint,List<RawColumn> columns) {}
    private static final Codec<RawColumn> COLUMN_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("base").forGetter(RawColumn::base),Codec.INT.fieldOf("cell").forGetter(RawColumn::cell),
            Codec.LONG.fieldOf("source_identity").forGetter(RawColumn::sourceIdentity),
            Codec.INT.fieldOf("stack_offset").forGetter(RawColumn::stackOffset),
            Codec.INT.optionalFieldOf("base_capacity",0).forGetter(RawColumn::baseCapacity),
            Codec.INT.optionalFieldOf("commanded_target",0).forGetter(RawColumn::commandedTarget),
            Codec.INT.listOf(1,4).fieldOf("layers").forGetter(RawColumn::layers)).apply(i,RawColumn::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),Codec.BOOL.fieldOf("initialized").forGetter(Raw::initialized),
            Codec.LONG.fieldOf("model_fingerprint").forGetter(Raw::modelFingerprint),
            COLUMN_CODEC.listOf().fieldOf("columns").forGetter(Raw::columns)).apply(i,Raw::new));
    static final Codec<PowderSnowLayerSavedData> CODEC=RAW_CODEC.flatXmap(PowderSnowLayerSavedData::decode,d->DataResult.success(d.raw()));
    static final SavedDataType<PowderSnowLayerSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"powder_snow_layers"),
            PowderSnowLayerSavedData::new,CODEC,DataFixTypes.LEVEL);
    private boolean initialized;private long modelFingerprint;
    private final LinkedHashMap<Long,Column> columns=new LinkedHashMap<>();
    /** All three indexes change in the same server-thread mutation as {@link #columns}; no query scans global state. */
    private final transient Map<Long,Long> positionOwners=new HashMap<>();
    private final transient Map<Long,LinkedHashSet<Long>> chunkBases=new HashMap<>();
    private final transient Map<Long,Integer> chunkOwnedBlocks=new HashMap<>();

    public PowderSnowLayerSavedData() {}
    private PowderSnowLayerSavedData(long fingerprint,Map<Long,Column> columns){
        initialized=true;modelFingerprint=fingerprint;this.columns.putAll(columns);rebuildIndexes();
    }
    boolean compatible(long fingerprint){return !initialized||modelFingerprint==fingerprint;}
    Map<Long,Column> columns(){return Collections.unmodifiableMap(new LinkedHashMap<>(columns));}
    Column column(long fingerprint,long base){return initialized&&modelFingerprint==fingerprint?columns.get(base):null;}
    OptionalLong ownerBase(long fingerprint,long position) {
        if(!initialized||modelFingerprint!=fingerprint)return OptionalLong.empty();
        Long base=positionOwners.get(position);return base==null?OptionalLong.empty():OptionalLong.of(base);
    }
    boolean put(long fingerprint,long base,Column column) {
        if(column==null)throw new IllegalArgumentException("missing powder column");
        if(!initialized){initialized=true;modelFingerprint=fingerprint;}
        if(modelFingerprint!=fingerprint)return false;
        for(BlockPos p:column.occupied(BlockPos.of(base))) {
            long position=p.asLong();
            Long owner=positionOwners.get(position);
            if(owner!=null&&owner!=base)return false;
        }
        Column before=columns.get(base);if(column.equals(before))return true;
        long chunk=chunkKey(base);var bases=chunkBases.get(chunk);
        int columnsAfter=(bases==null?0:bases.size())+(before==null?1:0);
        int blocksAfter=chunkOwnedBlocks.getOrDefault(chunk,0)-(before==null?0:ownedCount(before))+ownedCount(column);
        // Old files could concentrate the former global allowance in one rebuilt chunk. Existing owners may still
        // change depth or retire; only a new base is refused once the current per-chunk admission bound is reached.
        if((before==null&&columnsAfter>MAX_COLUMNS_PER_CHUNK)||blocksAfter>MAX_OWNED_BLOCKS_PER_CHUNK)return false;
        if(before!=null)removePositionOwners(base,before);
        columns.put(base,column);addPositionOwners(base,column);
        chunkBases.computeIfAbsent(chunk,ignored->new LinkedHashSet<>()).add(base);
        chunkOwnedBlocks.put(chunk,blocksAfter);setDirty();return true;
    }
    boolean remove(long base){var removed=columns.remove(base);if(removed==null)return false;
        removePositionOwners(base,removed);long chunk=chunkKey(base);var bases=chunkBases.get(chunk);if(bases!=null){bases.remove(base);if(bases.isEmpty())chunkBases.remove(chunk);}
        int blocks=chunkOwnedBlocks.getOrDefault(chunk,0)-ownedCount(removed);if(blocks<=0)chunkOwnedBlocks.remove(chunk);else chunkOwnedBlocks.put(chunk,blocks);
        setDirty();return true;}
    List<Map.Entry<Long,Column>> inChunk(int cx,int cz) {
        var bases=chunkBases.get(chunkKey(cx,cz));if(bases==null)return List.of();
        var result=new ArrayList<Map.Entry<Long,Column>>(bases.size());
        for(long base:bases){var column=columns.get(base);if(column!=null)result.add(Map.entry(base,column));}
        return List.copyOf(result);
    }
    /** A finite audit of this chunk's bases. Read the live ownership record at each visit:
     *  an edit can remove a column or change its depth while other chunks are being serviced. */
    static final class Review {
        private final Iterator<Long> pending;

        private Review(Set<Long> bases) {
            pending=List.copyOf(bases).iterator();
        }

        boolean advance(PowderSnowLayerSavedData data,java.util.function.BiConsumer<Long,Column> check) {
            for(int n=0;n<64&&pending.hasNext();n++) {
                var base=pending.next();
                var current=data.columns.get(base);
                if(current!=null)check.accept(base,current);
            }
            return pending.hasNext();
        }
    }

    Review beginReview(int cx,int cz) {
        var bases=chunkBases.get(chunkKey(cx,cz));
        return bases==null||bases.isEmpty()?null:new Review(bases);
    }

    private static int ownedCount(Column column){return column.layers().size()+(column.stackOffset()==2?1:0);}
    private static long chunkKey(long base){BlockPos p=BlockPos.of(base);return chunkKey(p.getX()>>4,p.getZ()>>4);}
    private static long chunkKey(int cx,int cz){return (cx&0xffffffffL)|(cz&0xffffffffL)<<32;}
    private void addPositionOwners(long base,Column column){for(BlockPos p:column.occupied(BlockPos.of(base)))positionOwners.put(p.asLong(),base);}
    private void removePositionOwners(long base,Column column){for(BlockPos p:column.occupied(BlockPos.of(base)))positionOwners.remove(p.asLong(),base);}
    private void rebuildIndexes(){
        positionOwners.clear();chunkBases.clear();chunkOwnedBlocks.clear();
        for(var entry:columns.entrySet()){
            long base=entry.getKey(),chunk=chunkKey(base);Column column=entry.getValue();addPositionOwners(base,column);
            chunkBases.computeIfAbsent(chunk,ignored->new LinkedHashSet<>()).add(base);
            chunkOwnedBlocks.merge(chunk,ownedCount(column),Integer::sum);
        }
    }
    private Raw raw(){return new Raw(SCHEMA,initialized,initialized?modelFingerprint:0,columns.entrySet().stream()
            .sorted(Map.Entry.comparingByKey()).map(e->new RawColumn(e.getKey(),e.getValue().cell(),e.getValue().sourceIdentity(),
                    e.getValue().stackOffset(),e.getValue().baseCapacity(),e.getValue().commandedTarget(),e.getValue().layers())).toList());}
    private static DataResult<PowderSnowLayerSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=1&&raw.schema()!=SCHEMA)throw new IllegalArgumentException("unsupported powder layer schema "+raw.schema());
            if(!raw.initialized()){if(raw.modelFingerprint()!=0||!raw.columns().isEmpty())throw new IllegalArgumentException("uninitialized powder data carries state");return DataResult.success(new PowderSnowLayerSavedData());}
            var columns=new LinkedHashMap<Long,Column>();var chunkColumns=new HashMap<Long,Integer>();var chunkBlocks=new HashMap<Long,Integer>();
            var positions=new HashSet<Long>();
            for(var c:raw.columns()){int capacity=raw.schema()==1||c.baseCapacity()==0?(c.stackOffset()==2?16:8):c.baseCapacity();
                var column=new Column(c.cell(),c.sourceIdentity(),c.stackOffset(),capacity,c.commandedTarget(),c.layers());
                if(columns.putIfAbsent(c.base(),column)!=null)throw new IllegalArgumentException("duplicate powder base "+c.base());
                long chunk=chunkKey(c.base());
                if(chunkColumns.merge(chunk,1,Integer::sum)>LEGACY_MAX_COLUMNS)
                    throw new IllegalArgumentException("powder column cap exceeded in chunk "+chunk);
                if(chunkBlocks.merge(chunk,ownedCount(column),Integer::sum)>MAX_OWNED_BLOCKS_PER_CHUNK)
                    throw new IllegalArgumentException("powder block cap exceeded in chunk "+chunk);
                for(BlockPos p:column.occupied(BlockPos.of(c.base())))if(!positions.add(p.asLong()))
                    throw new IllegalArgumentException("overlapping powder ownership at "+p);}
            return DataResult.success(new PowderSnowLayerSavedData(raw.modelFingerprint(),columns));
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid powder layer data: "+e.getMessage());}
    }
}
