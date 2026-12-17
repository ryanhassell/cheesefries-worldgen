package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.Icicles;
import org.realisticworldgen.planet.WeatherClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Durable ownership for live-weather icicles; unrecorded worldgen and player icicles are never adopted. */
public final class WeatherIcicleSavedData extends SavedData {
    public static final int SCHEMA=1,MAX_ICICLES=1_048_576;
    public record Entry(long root,BlockState host,WeatherClock.Source source,int length,
                        long nextGrowthTick,long lastObservedTick,double meltDegreeTicks,double lastSurfaceCelsius) {
        public Entry {
            if(host==null||source==null||length<1||length>Icicles.LONGEST||nextGrowthTick<0||lastObservedTick<0
                    ||!Double.isFinite(meltDegreeTicks)||meltDegreeTicks<0
                    ||meltDegreeTicks>=WeatherIciclePolicy.MELT_DEGREE_TICKS_PER_SEGMENT
                    ||!Double.isFinite(lastSurfaceCelsius))
                throw new IllegalArgumentException("invalid weather icicle entry");
        }
        WeatherIciclePolicy.State policyState() {
            return new WeatherIciclePolicy.State(length,nextGrowthTick,lastObservedTick,meltDegreeTicks);
        }
        Entry transition(WeatherIciclePolicy.Transition next,double surfaceCelsius) {
            if(next.removed())throw new IllegalArgumentException("removed icicle has no entry");
            return new Entry(root,host,source,next.length(),next.nextGrowthTick(),next.lastObservedTick(),
                    next.meltDegreeTicks(),surfaceCelsius);
        }
    }
    private record Raw(int schema,List<Entry> icicles) {}
    /** A payload from the era of operator weather commands also carries a {@code policy}: it is read and ignored, never written. */
    private static final Codec<WeatherClock.Source> SOURCE_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.optionalFieldOf("policy").forGetter(source->java.util.Optional.empty()),
            Codec.LONG.fieldOf("world").forGetter(WeatherClock.Source::worldInstanceId),
            Codec.LONG.fieldOf("dimension").forGetter(WeatherClock.Source::dimensionInstanceId),
            Codec.LONG.fieldOf("model").forGetter(WeatherClock.Source::modelFingerprint),
            Codec.LONG.fieldOf("generation").forGetter(WeatherClock.Source::modelGeneration)
    ).apply(i,(policy,world,dimension,model,generation)->new WeatherClock.Source(world,dimension,model,generation)));
    private static final Codec<Entry> ENTRY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("root").forGetter(Entry::root),BlockState.CODEC.fieldOf("host").forGetter(Entry::host),
            SOURCE_CODEC.fieldOf("source").forGetter(Entry::source),
            Codec.intRange(1,Icicles.LONGEST).fieldOf("length").forGetter(Entry::length),
            Codec.LONG.fieldOf("next_growth_tick").forGetter(Entry::nextGrowthTick),
            Codec.LONG.fieldOf("last_observed_tick").forGetter(Entry::lastObservedTick),
            Codec.DOUBLE.optionalFieldOf("melt_degree_ticks",0D).forGetter(Entry::meltDegreeTicks),
            Codec.DOUBLE.fieldOf("last_surface_celsius").forGetter(Entry::lastSurfaceCelsius)
    ).apply(i,Entry::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            ENTRY_CODEC.listOf(0,MAX_ICICLES).fieldOf("icicles").forGetter(Raw::icicles)
    ).apply(i,Raw::new));
    public static final Codec<WeatherIcicleSavedData> CODEC=RAW_CODEC.flatXmap(WeatherIcicleSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<WeatherIcicleSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"weather_icicles"),WeatherIcicleSavedData::new,CODEC,
            DataFixTypes.LEVEL);

    private final TreeMap<Long,Entry> entries=new TreeMap<>();
    private final Map<Long,TreeMap<Long,Entry>> byChunk=new HashMap<>();

    public Entry get(long root){return entries.get(root);}
    public List<Entry> inChunk(int chunkX,int chunkZ) {
        var values=byChunk.get(net.minecraft.world.level.ChunkPos.pack(chunkX,chunkZ));
        return values==null?List.of():List.copyOf(values.values());
    }
    public Map<Long,Entry> entries(){return Collections.unmodifiableMap(new TreeMap<>(entries));}
    public boolean canOwn(long root){return entries.containsKey(root)||entries.size()<MAX_ICICLES;}
    public boolean put(Entry entry) {
        if(entry==null)throw new IllegalArgumentException("weather icicle entry required");
        if(!canOwn(entry.root()))return false;
        var prior=entries.put(entry.root(),entry);if(entry.equals(prior))return true;
        long chunk=chunk(entry.root());var local=byChunk.computeIfAbsent(chunk,ignored->new TreeMap<>());local.put(entry.root(),entry);
        setDirty();return true;
    }
    public boolean forget(long root) {
        if(entries.remove(root)==null)return false;
        long chunk=chunk(root);var local=byChunk.get(chunk);if(local!=null){local.remove(root);if(local.isEmpty())byChunk.remove(chunk);}
        setDirty();return true;
    }

    private Raw raw(){return new Raw(SCHEMA,new ArrayList<>(entries.values()));}
    private static DataResult<WeatherIcicleSavedData> decode(Raw raw) {try {
        if(raw.schema()!=SCHEMA)throw new IllegalArgumentException("unsupported schema "+raw.schema());
        var data=new WeatherIcicleSavedData();
        for(var entry:raw.icicles()) {
            if(data.entries.putIfAbsent(entry.root(),entry)!=null)throw new IllegalArgumentException("duplicate icicle root");
            data.byChunk.computeIfAbsent(chunk(entry.root()),ignored->new TreeMap<>()).put(entry.root(),entry);
        }
        return DataResult.success(data);
    } catch(IllegalArgumentException invalid){return DataResult.error(()->"invalid weather icicles: "+invalid.getMessage());}}
    private static long chunk(long packed) {var pos=BlockPos.of(packed);return net.minecraft.world.level.ChunkPos.pack(pos.getX()>>4,pos.getZ()>>4);}
}
