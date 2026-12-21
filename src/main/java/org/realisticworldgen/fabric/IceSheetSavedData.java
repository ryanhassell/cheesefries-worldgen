package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;
import java.util.NavigableMap;
import java.util.TreeSet;
import java.util.TreeMap;

/** Durable ownership and temporal cursor for natural freezing-rain ice. */
public final class IceSheetSavedData extends SavedData {
    public static final int SCHEMA=2,MAX_SHEETS=1_048_576,MAX_SHEETS_PER_CHUNK=1_024,MAX_DORMANT_CHUNKS=8_192;
    public record Entry(long position,int layers,long nextGrowthTick,long warmSinceTick,long lastObservedTick) {
        public Entry {
            if(layers<1||layers>IceSheetPolicy.MAX_NATURAL_LAYERS||nextGrowthTick<0||warmSinceTick< -1||lastObservedTick< -1)
                throw new IllegalArgumentException("invalid natural ice entry");
        }
    }
    private record Dormant(long chunk,long lastObservedTick) {
        Dormant {if(lastObservedTick<0)throw new IllegalArgumentException("invalid dormant ice cursor");}
    }
    private record Raw(int schema,List<Entry> sheets,List<Dormant> dormant) {}
    // Check each row before its record constructor so SavedDataStorage can recover the valid list entries.
    private static final Codec<Long> TICK=Codec.LONG.validate(Codec.checkRange(0L,Long.MAX_VALUE));
    private static final Codec<Long> TICK_OR_UNSET=Codec.LONG.validate(Codec.checkRange(-1L,Long.MAX_VALUE));
    private static final Codec<Entry> ENTRY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(Entry::position),
            Codec.intRange(1,IceSheetPolicy.MAX_NATURAL_LAYERS).fieldOf("layers").forGetter(Entry::layers),
            TICK.fieldOf("next_growth_tick").forGetter(Entry::nextGrowthTick),
            TICK_OR_UNSET.fieldOf("warm_since_tick").forGetter(Entry::warmSinceTick),
            TICK_OR_UNSET.fieldOf("last_observed_tick").forGetter(Entry::lastObservedTick)
    ).apply(i,Entry::new));
    private static final Codec<Dormant> DORMANT_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("chunk").forGetter(Dormant::chunk),
            TICK.fieldOf("last_observed_tick").forGetter(Dormant::lastObservedTick)
    ).apply(i,Dormant::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            ENTRY_CODEC.listOf(0,MAX_SHEETS).fieldOf("sheets").forGetter(Raw::sheets),
            DORMANT_CODEC.listOf(0,MAX_DORMANT_CHUNKS).optionalFieldOf("dormant_chunks",List.of()).forGetter(Raw::dormant)
    ).apply(i,Raw::new));
    public static final Codec<IceSheetSavedData> CODEC=RAW_CODEC.flatXmap(IceSheetSavedData::decode,d->DataResult.success(d.raw()));
    public static final SavedDataType<IceSheetSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"freezing_rain_ice"),IceSheetSavedData::new,CODEC,DataFixTypes.LEVEL);
    private final TreeMap<Long,Entry> entries=new TreeMap<>();
    private final TreeMap<Long,TreeSet<Long>> positionsByChunk=new TreeMap<>();
    private final java.util.LinkedHashMap<Long,Long> dormantChunks=new java.util.LinkedHashMap<>();

    public NavigableMap<Long,Entry> entries(){return Collections.unmodifiableNavigableMap(new TreeMap<>(entries));}
    public Entry get(long position){return entries.get(position);}
    public boolean contains(long position){return entries.containsKey(position);}
    public List<Entry> nextEntriesAfter(long cursor,int limit) {
        if(limit<0)throw new IllegalArgumentException("invalid ice iteration limit");
        int wanted=Math.min(limit,entries.size());if(wanted==0)return List.of();
        var result=new ArrayList<Entry>(wanted);
        for(var entry:entries.tailMap(cursor,false).values()) {result.add(entry);if(result.size()==wanted)return List.copyOf(result);}
        for(var entry:entries.headMap(cursor,true).values()) {result.add(entry);if(result.size()==wanted)return List.copyOf(result);}
        return List.copyOf(result);
    }
    public boolean canOwn(long position){long chunk=chunk(position);var positions=positionsByChunk.get(chunk);
        return entries.containsKey(position)||entries.size()<MAX_SHEETS
                &&(positions==null||positions.size()<MAX_SHEETS_PER_CHUNK);}
    public boolean put(Entry entry) {
        if(entry==null)throw new IllegalArgumentException("ice entry required");
        if(!canOwn(entry.position()))return false;
        if(entry.equals(entries.get(entry.position())))return true;
        Entry prior=entries.put(entry.position(),entry);if(prior==null)
            positionsByChunk.computeIfAbsent(chunk(entry.position()),ignored->new TreeSet<>()).add(entry.position());
        setDirty();return true;
    }
    public boolean forget(long position){if(entries.remove(position)==null)return false;removeIndex(chunk(position),position);setDirty();return true;}
    public void discontinueAll() {
        boolean changed=false;
        for(var mapEntry:entries.entrySet()) {
            var entry=mapEntry.getValue();if(entry.lastObservedTick()<0&&entry.warmSinceTick()<0)continue;
            mapEntry.setValue(new Entry(entry.position(),entry.layers(),Long.MAX_VALUE,-1,-1));changed=true;
        }
        if(changed)setDirty();
    }
    public void releaseChunk(int chunkX,int chunkZ) {
        boolean changed=false;long key=net.minecraft.world.level.ChunkPos.pack(chunkX,chunkZ),latest=-1;
        var positions=positionsByChunk.remove(key);
        if(positions!=null)for(long position:positions) {var entry=entries.remove(position);
            if(entry!=null){latest=Math.max(latest,entry.lastObservedTick());changed=true;}}
        if(changed){if(latest>=0){dormantChunks.remove(key);dormantChunks.put(key,latest);
            while(dormantChunks.size()>MAX_DORMANT_CHUNKS)dormantChunks.remove(dormantChunks.keySet().iterator().next());}}
        if(changed)setDirty();
    }

    public OptionalLong dormantObserved(int chunkX,int chunkZ) {Long tick=dormantChunks.get(
            net.minecraft.world.level.ChunkPos.pack(chunkX,chunkZ));return tick==null?OptionalLong.empty():OptionalLong.of(tick);}
    public void finishReload(int chunkX,int chunkZ) {if(dormantChunks.remove(net.minecraft.world.level.ChunkPos.pack(chunkX,chunkZ))!=null)setDirty();}

    private void removeIndex(long chunk,long position){var positions=positionsByChunk.get(chunk);if(positions==null)return;
        positions.remove(position);if(positions.isEmpty())positionsByChunk.remove(chunk);}
    private static long chunk(long packed){var pos=net.minecraft.core.BlockPos.of(packed);return net.minecraft.world.level.ChunkPos.pack(pos.getX()>>4,pos.getZ()>>4);}

    private Raw raw(){var dormant=new ArrayList<Dormant>(dormantChunks.size());dormantChunks.forEach((key,tick)->dormant.add(new Dormant(key,tick)));
        return new Raw(SCHEMA,new ArrayList<>(entries.values()),dormant);}
    private static DataResult<IceSheetSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=1&&raw.schema()!=SCHEMA)throw new IllegalArgumentException("unsupported schema "+raw.schema());
            var data=new IceSheetSavedData();
            for(var entry:raw.sheets()) {if(data.entries.putIfAbsent(entry.position(),entry)!=null)
                throw new IllegalArgumentException("duplicate ice position");data.positionsByChunk.computeIfAbsent(
                        chunk(entry.position()),ignored->new TreeSet<>()).add(entry.position());}
            for(var dormant:raw.dormant())if(data.dormantChunks.putIfAbsent(dormant.chunk(),dormant.lastObservedTick())!=null)
                throw new IllegalArgumentException("duplicate dormant ice chunk");
            return DataResult.success(data);
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid freezing-rain ice: "+e.getMessage());}
    }
}
