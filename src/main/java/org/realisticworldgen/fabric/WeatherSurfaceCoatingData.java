package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Persistent natural frost or glaze painted on exposed faces of an unchanged native block. */
public final class WeatherSurfaceCoatingData {
    /** A fully exposed 16x16 cliff through a tall world can exceed 4,096 hosts; admission stays chunk-local. */
    public static final int SCHEMA=1,MAX_HOSTS_PER_CHUNK=16384,SHARDS=64;
    private static final int LAYER_BITS=4,LAYER_MASK=0xf,PROGRESS_BITS=10,PROGRESS_MASK=0x3ff;
    private static final int USED_LAYER_BITS=Direction.values().length*LAYER_BITS;
    private static final int USED_PROGRESS_BITS=Direction.values().length*PROGRESS_BITS;

    public enum Kind {FROST,GLAZE}

    /** Per-host clocks. Face progress is six unsigned ten-bit remainders indexed by Direction.get3DDataValue(). */
    public record Timing(long lastObservedTick,long warmSinceTick,long faceExposureUnits) {
        public static final Timing NONE=new Timing(-1,-1,0);
        public Timing {
            if(lastObservedTick < -1||warmSinceTick < -1||faceExposureUnits<0
                    ||USED_PROGRESS_BITS<64&&faceExposureUnits>>>USED_PROGRESS_BITS!=0)
                throw new IllegalArgumentException("invalid surface-coating timing");
        }
        public int progress(Direction face) {
            Objects.requireNonNull(face,"face");
            return (int)(faceExposureUnits>>>progressShift(face)&PROGRESS_MASK);
        }
        public Timing withProgress(Direction face,int progress) {
            return new Timing(lastObservedTick,warmSinceTick,setProgress(faceExposureUnits,face,progress));
        }
        public Timing observed(long tick,long warmSince) {return new Timing(tick,warmSince,faceExposureUnits);}
    }

    /** One host may carry all six faces. Each face nibble is zero (bare) or a natural thickness from one to eight. */
    public record Entry(long position,BlockState host,Kind kind,int faceLayers,Timing timing) {
        public Entry {
            Objects.requireNonNull(host,"host");Objects.requireNonNull(kind,"kind");Objects.requireNonNull(timing,"timing");
            if(faceLayers<=0||USED_LAYER_BITS<32&&faceLayers>>>USED_LAYER_BITS!=0)
                throw new IllegalArgumentException("surface coating requires at least one valid face");
            for(var face:Direction.values())if((faceLayers>>>layerShift(face)&LAYER_MASK)>8)
                throw new IllegalArgumentException("surface coating face exceeds eight layers");
        }
        public int layers(Direction face) {
            Objects.requireNonNull(face,"face");
            return faceLayers>>>layerShift(face)&LAYER_MASK;
        }
        public int progress(Direction face){return timing.progress(face);}
        public int mask() {
            int mask=0;for(var face:Direction.values())if(layers(face)>0)mask|=1<<face.get3DDataValue();return mask;
        }
        public Entry withFace(Direction face,int layers,int progress) {
            int packed=setLayers(faceLayers,face,layers);
            if(packed==0)throw new IllegalArgumentException("use removal when the final coated face disappears");
            return new Entry(position,host,kind,packed,timing.withProgress(face,progress));
        }
        public Entry withoutFace(Direction face) {
            int packed=setLayers(faceLayers,face,0);
            if(packed==0)throw new IllegalArgumentException("use removal when the final coated face disappears");
            return new Entry(position,host,kind,packed,timing.withProgress(face,0));
        }
        public Entry withKind(Kind next){return new Entry(position,host,next,faceLayers,timing);}
        public Entry withTiming(Timing next){return new Entry(position,host,kind,faceLayers,next);}
    }

    /** Immutable sharded position index; changing one host copies one small shard, never the whole chunk map. */
    public static final class State {
        private final int schema;private final long revision;private final Map<Long,Entry>[] shards;private final int size;
        private volatile List<Entry> sortedEntries;

        public State(int schema,long revision,List<Entry> entries) {
            if(schema!=SCHEMA||revision<0||entries==null||entries.size()>MAX_HOSTS_PER_CHUNK)
                throw new IllegalArgumentException("invalid surface-coating state");
            @SuppressWarnings("unchecked") Map<Long,Entry>[] building=new Map[SHARDS];
            for(var entry:entries) {
                int index=shard(entry.position());
                if(building[index]==null)building[index]=new HashMap<>();
                if(building[index].putIfAbsent(entry.position(),entry)!=null)
                    throw new IllegalArgumentException("duplicate surface-coating position "+entry.position());
            }
            // Only this constructor owns the builders. Updates copy touched shards before writing.
            for(int n=0;n<SHARDS;n++)building[n]=building[n]==null?Map.of():Collections.unmodifiableMap(building[n]);
            this.schema=schema;this.revision=revision;this.shards=building;this.size=entries.size();
        }
        private State(int schema,long revision,Map<Long,Entry>[] shards,int size) {
            this.schema=schema;this.revision=revision;this.shards=shards;this.size=size;
        }
        public int schema(){return schema;} public long revision(){return revision;} public int size(){return size;}
        public Entry get(long position){return shards[shard(position)].get(position);}
        public boolean isEmpty(){return size==0;}
        public List<Entry> entries() {
            var cached=sortedEntries;if(cached!=null)return cached;
            var result=new ArrayList<Entry>(size);for(var shard:shards)result.addAll(shard.values());
            result.sort(Comparator.comparingLong(Entry::position));cached=Collections.unmodifiableList(result);
            sortedEntries=cached;return cached;
        }
        State update(Map<Long,Entry> replacements,java.util.Set<Long> removals,long nextRevision) {
            if(nextRevision<0||replacements==null||removals==null)throw new IllegalArgumentException("invalid coating update");
            var touched=new boolean[SHARDS];
            replacements.keySet().forEach(key->touched[shard(key)]=true);removals.forEach(key->touched[shard(key)]=true);
            var next=Arrays.copyOf(shards,SHARDS);int nextSize=size;
            for(int index=0;index<SHARDS;index++)if(touched[index]) {
                var mutable=new HashMap<>(shards[index]);
                for(long key:removals)if(shard(key)==index&&mutable.remove(key)!=null)nextSize--;
                for(var change:replacements.entrySet())if(shard(change.getKey())==index
                        &&mutable.put(change.getKey(),change.getValue())==null)nextSize++;
                next[index]=immutable(mutable);
            }
            if(nextSize>MAX_HOSTS_PER_CHUNK)throw new IllegalArgumentException("surface-coating chunk capacity exceeded");
            return new State(schema,nextRevision,next,nextSize);
        }
        int sharedShards(State other) {
            int shared=0;for(int n=0;n<SHARDS;n++)if(shards[n]==other.shards[n])shared++;return shared;
        }
        @Override public boolean equals(Object other){return this==other||other instanceof State that
                &&schema==that.schema&&revision==that.revision&&entries().equals(that.entries());}
        @Override public int hashCode(){return Objects.hash(schema,revision,entries());}
    }

    public static final State EMPTY=new State(SCHEMA,0,List.of());

    public static int setLayers(int packed,Direction face,int layers) {
        if(layers<0||layers>8)throw new IllegalArgumentException("face layers must be 0..8");
        int shift=layerShift(face),mask=LAYER_MASK<<shift;return packed&~mask|layers<<shift;
    }
    public static long setProgress(long packed,Direction face,int progress) {
        if(progress<0||progress>PROGRESS_MASK)throw new IllegalArgumentException("face progress must be 0..1023");
        int shift=progressShift(face);long mask=(long)PROGRESS_MASK<<shift;return packed&~mask|(long)progress<<shift;
    }
    private static int layerShift(Direction face){return face.get3DDataValue()*LAYER_BITS;}
    private static int progressShift(Direction face){return face.get3DDataValue()*PROGRESS_BITS;}
    private static int shard(long position){return (int)(mix(position)&(SHARDS-1));}
    private static long mix(long value){value^=value>>>33;value*=0xff51afd7ed558ccdl;value^=value>>>33;return value;}
    private static <K,V> Map<K,V> immutable(Map<K,V> source){return Collections.unmodifiableMap(new HashMap<>(source));}

    private static final Codec<Kind> KIND_CODEC=Codec.STRING.xmap(Kind::valueOf,Enum::name);
    private static final Codec<Timing> TIMING_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.optionalFieldOf("last_observed_tick",-1L).forGetter(Timing::lastObservedTick),
            Codec.LONG.optionalFieldOf("warm_since_tick",-1L).forGetter(Timing::warmSinceTick),
            Codec.LONG.optionalFieldOf("face_exposure_units",0L).forGetter(Timing::faceExposureUnits)
    ).apply(i,Timing::new));
    private static final Codec<Entry> ENTRY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(Entry::position),BlockState.CODEC.fieldOf("host").forGetter(Entry::host),
            KIND_CODEC.fieldOf("kind").forGetter(Entry::kind),Codec.INT.fieldOf("face_layers").forGetter(Entry::faceLayers),
            TIMING_CODEC.optionalFieldOf("timing",Timing.NONE).forGetter(Entry::timing)
    ).apply(i,Entry::new));
    private record Raw(int schema,long revision,List<Entry> entries){}
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),Codec.LONG.fieldOf("revision").forGetter(Raw::revision),
            ENTRY_CODEC.listOf(0,MAX_HOSTS_PER_CHUNK).fieldOf("entries").forGetter(Raw::entries)
    ).apply(i,Raw::new));
    public static final Codec<State> CODEC=RAW_CODEC.flatXmap(raw->{
        try{return DataResult.success(new State(raw.schema(),raw.revision(),raw.entries()));}
        catch(IllegalArgumentException e){return DataResult.error(()->"invalid weather surface coating: "+e.getMessage());}
    },state->DataResult.success(new Raw(state.schema(),state.revision(),state.entries())));

    public static final StreamCodec<RegistryFriendlyByteBuf,State> STREAM_CODEC=StreamCodec.of((buffer,state)->{
        buffer.writeVarInt(state.schema());buffer.writeVarLong(state.revision());buffer.writeVarInt(state.size());
        for(var entry:state.entries()) {
            buffer.writeLong(entry.position());buffer.writeVarInt(Block.getId(entry.host()));buffer.writeByte(entry.kind().ordinal());
            buffer.writeVarInt(entry.faceLayers());buffer.writeLong(entry.timing().lastObservedTick());
            buffer.writeLong(entry.timing().warmSinceTick());buffer.writeVarLong(entry.timing().faceExposureUnits());
        }
    },buffer->{
        int schema=buffer.readVarInt();long revision=buffer.readVarLong();int size=buffer.readVarInt();
        if(size<0||size>MAX_HOSTS_PER_CHUNK)throw new IllegalArgumentException("invalid surface-coating wire size "+size);
        var entries=new ArrayList<Entry>(size);var kinds=Kind.values();
        boolean ordered=true;long previous=Long.MIN_VALUE;
        for(int n=0;n<size;n++) {
            long position=buffer.readLong();BlockState host=Block.stateById(buffer.readVarInt());int kind=buffer.readUnsignedByte();
            if(host==null||kind>=kinds.length)throw new IllegalArgumentException("invalid surface-coating wire entry");
            int layers=buffer.readVarInt();var timing=new Timing(buffer.readLong(),buffer.readLong(),buffer.readVarLong());
            if(position<previous)ordered=false;
            previous=position;
            entries.add(new Entry(position,host,kinds[kind],layers,timing));
        }
        var state=new State(schema,revision,entries);
        // The sender already writes entries in position order. Reuse this private list so
        // the first client frame need not gather every shard and sort the same hosts again.
        // Older or unordered inputs still take the normal canonical sort in entries().
        if(ordered)state.sortedEntries=Collections.unmodifiableList(entries);
        return state;
    });

    private WeatherSurfaceCoatingData(){}
}
