package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable, chunk-local weather cover laid over an unchanged native block state. */
public final class WeatherLoggedCoverData {
    public static final int SCHEMA=1,MAX_PER_CHUNK=4096;

    public enum Kind {SNOW,POWDER,PUDDLE,ICE}

    /** Optional service clocks. A value of {@code -1} means that the service does not use that clock. */
    public record Timing(long deadlineTick,long warmSinceTick,long lastObservedTick) {
        public static final Timing NONE=new Timing(-1,-1,-1);
        public Timing {
            if(deadlineTick < -1||warmSinceTick < -1||lastObservedTick < -1)
                throw new IllegalArgumentException("invalid weather-cover timing");
        }
    }

    public record Entry(long position,BlockState host,Kind kind,int layers,boolean natural,Timing timing) {
        public Entry {
            Objects.requireNonNull(host,"host");Objects.requireNonNull(kind,"kind");Objects.requireNonNull(timing,"timing");
            int maximum=switch(kind){case SNOW,POWDER->8;case PUDDLE->1;case ICE->16;};
            if(layers<1||layers>maximum||kind==Kind.PUDDLE&&layers!=1)
                throw new IllegalArgumentException("invalid "+kind+" cover layers "+layers);
        }
        public Entry withKind(Kind next,int nextLayers){return new Entry(position,host,next,nextLayers,natural,timing);}
        public Entry withLayers(int next){return new Entry(position,host,kind,next,natural,timing);}
        public Entry withNatural(boolean next){return new Entry(position,host,kind,layers,next,timing);}
        public Entry withTiming(Timing next){return new Entry(position,host,kind,layers,natural,next);}
    }

    /** List form is stable on disk/wire; the private index keeps collision lookups constant-time. */
    public static final class State {
        private final int schema;
        private final long revision;
        private final List<Entry> entries;
        private final Map<Long,Entry> byPosition;

        public State(int schema,long revision,List<Entry> entries) {
            if(schema!=SCHEMA||revision<0||entries==null||entries.size()>MAX_PER_CHUNK)
                throw new IllegalArgumentException("invalid weather-cover state");
            var sorted=new ArrayList<>(entries);sorted.sort(java.util.Comparator.comparingLong(Entry::position));
            var index=new LinkedHashMap<Long,Entry>();
            for(var entry:sorted)if(index.putIfAbsent(entry.position(),entry)!=null)
                throw new IllegalArgumentException("duplicate weather-cover position "+entry.position());
            this.schema=schema;this.revision=revision;this.entries=Collections.unmodifiableList(sorted);
            this.byPosition=Collections.unmodifiableMap(index);
        }
        public int schema(){return schema;}
        public long revision(){return revision;}
        public List<Entry> entries(){return entries;}
        public Entry get(long position){return byPosition.get(position);}
        public boolean isEmpty(){return entries.isEmpty();}
        @Override public boolean equals(Object other){return this==other||other instanceof State that&&schema==that.schema&&revision==that.revision&&entries.equals(that.entries);}
        @Override public int hashCode(){return Objects.hash(schema,revision,entries);}
        @Override public String toString(){return "State[schema="+schema+", revision="+revision+", entries="+entries+"]";}
    }

    public static final State EMPTY=new State(SCHEMA,0,List.of());

    private static final Codec<Kind> KIND_CODEC=Codec.STRING.xmap(Kind::valueOf,Enum::name);
    private static final Codec<Timing> TIMING_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.optionalFieldOf("deadline_tick",-1L).forGetter(Timing::deadlineTick),
            Codec.LONG.optionalFieldOf("warm_since_tick",-1L).forGetter(Timing::warmSinceTick),
            Codec.LONG.optionalFieldOf("last_observed_tick",-1L).forGetter(Timing::lastObservedTick)
    ).apply(i,Timing::new));
    private static final Codec<Entry> ENTRY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(Entry::position),
            BlockState.CODEC.fieldOf("host").forGetter(Entry::host),
            KIND_CODEC.fieldOf("kind").forGetter(Entry::kind),
            Codec.INT.fieldOf("layers").forGetter(Entry::layers),
            Codec.BOOL.fieldOf("natural").forGetter(Entry::natural),
            TIMING_CODEC.optionalFieldOf("timing",Timing.NONE).forGetter(Entry::timing)
    ).apply(i,Entry::new));
    private record Raw(int schema,long revision,List<Entry> entries) {}
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            Codec.LONG.fieldOf("revision").forGetter(Raw::revision),
            ENTRY_CODEC.listOf(0,MAX_PER_CHUNK).fieldOf("entries").forGetter(Raw::entries)
    ).apply(i,Raw::new));
    public static final Codec<State> CODEC=RAW_CODEC.flatXmap(raw->{
        try{return DataResult.success(new State(raw.schema(),raw.revision(),raw.entries()));}
        catch(IllegalArgumentException e){return DataResult.error(()->"invalid weather-logged cover: "+e.getMessage());}
    },state->DataResult.success(new Raw(state.schema(),state.revision(),state.entries())));

    /** Compact full-snapshot codec used by Fabric's tracked-chunk attachment synchronization. */
    public static final StreamCodec<RegistryFriendlyByteBuf,State> STREAM_CODEC=StreamCodec.of((buffer,state)->{
        buffer.writeVarInt(state.schema());buffer.writeVarLong(state.revision());buffer.writeVarInt(state.entries().size());
        for(var entry:state.entries()) {
            buffer.writeLong(entry.position());buffer.writeVarInt(Block.getId(entry.host()));
            buffer.writeByte(entry.kind().ordinal());buffer.writeByte(entry.layers());buffer.writeBoolean(entry.natural());
            buffer.writeLong(entry.timing().deadlineTick());buffer.writeLong(entry.timing().warmSinceTick());
            buffer.writeLong(entry.timing().lastObservedTick());
        }
    },buffer->{
        int schema=buffer.readVarInt();long revision=buffer.readVarLong();int size=buffer.readVarInt();
        if(size<0||size>MAX_PER_CHUNK)throw new IllegalArgumentException("invalid weather-cover wire size "+size);
        var entries=new ArrayList<Entry>(size);var kinds=Kind.values();
        for(int n=0;n<size;n++) {
            long position=buffer.readLong();BlockState host=Block.stateById(buffer.readVarInt());int ordinal=buffer.readUnsignedByte();
            if(host==null||ordinal>=kinds.length)throw new IllegalArgumentException("invalid weather-cover wire entry");
            int layers=buffer.readUnsignedByte();boolean natural=buffer.readBoolean();
            var timing=new Timing(buffer.readLong(),buffer.readLong(),buffer.readLong());
            entries.add(new Entry(position,host,kinds[ordinal],layers,natural,timing));
        }
        return new State(schema,revision,entries);
    });

    private WeatherLoggedCoverData() {}
}
