package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Durable ownership ledger. Only positions in this ledger may be removed by the puddle service. Schema 2 (SN-24a) stores
 * each puddle's depth in millimetres and the game tick it was last brought up to date; schema 1 (absolute dry timers) is
 * dropped without migration, and the orphaned blocks are removed when their chunks load.
 */
public final class RainPuddleSavedData extends SavedData {
    /** A full stable ledger is revisited in 64 ticks at eight entries per tick. */
    public static final int SCHEMA=2,MAX_PUDDLES=512;
    public record Entry(long position,float depthMm,long lastUpdateTick) {
        public Entry {
            if(lastUpdateTick<0||!Float.isFinite(depthMm)||depthMm<=0||depthMm>RainPuddlePolicy.MAX_DEPTH_MM)
                throw new IllegalArgumentException("invalid puddle depth");
        }
    }
    private record Raw(int schema,List<Entry> puddles) {}
    // Check each row before its record constructor so SavedDataStorage can recover the valid list entries.
    private static final Codec<Entry> ENTRY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(Entry::position),
            Codec.floatRange(Float.MIN_VALUE,(float)RainPuddlePolicy.MAX_DEPTH_MM).fieldOf("depth_mm").forGetter(Entry::depthMm),
            Codec.LONG.validate(Codec.checkRange(0L,Long.MAX_VALUE)).fieldOf("last_update_game_tick").forGetter(Entry::lastUpdateTick)
    ).apply(i,Entry::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            ENTRY_CODEC.listOf(0,MAX_PUDDLES).fieldOf("puddles").forGetter(Raw::puddles)
    ).apply(i,Raw::new));
    public static final Codec<RainPuddleSavedData> CODEC=RAW_CODEC.flatXmap(RainPuddleSavedData::decode,d->DataResult.success(d.raw()));
    public static final SavedDataType<RainPuddleSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"rain_puddles"),RainPuddleSavedData::new,CODEC,DataFixTypes.LEVEL);
    private final TreeMap<Long,Entry> entries=new TreeMap<>();

    public NavigableMap<Long,Entry> entries(){return java.util.Collections.unmodifiableNavigableMap(new TreeMap<>(entries));}
    /**
     * Records the puddle at {@code position} at {@code depthMm} (clamped to the maximum) as of {@code now}; a depth of zero
     * below {@link RainPuddlePolicy#GONE_MM} forgets it. Returns false when nothing changed or a new owner would exceed {@link #MAX_PUDDLES}.
     */
    public boolean set(long position,double depthMm,long now) {
        if(now<0||!Double.isFinite(depthMm))throw new IllegalArgumentException("invalid puddle observation");
        if(depthMm<RainPuddlePolicy.GONE_MM)return forget(position);
        var next=new Entry(position,(float)Math.min(depthMm,RainPuddlePolicy.MAX_DEPTH_MM),now);
        if(next.equals(entries.get(position)))return false;
        if(!entries.containsKey(position)&&entries.size()>=MAX_PUDDLES)return false;
        entries.put(position,next);setDirty();return true;
    }
    boolean isEmpty(){return entries.isEmpty();}

    /** Snapshot only the bounded slice being visited. The caller can retire entries as it goes. */
    List<Entry> nextEntriesAfter(long cursor,int limit) {
        if(limit<0)throw new IllegalArgumentException("invalid puddle iteration limit");
        int wanted=Math.min(limit,entries.size());if(wanted==0)return List.of();
        var result=new ArrayList<Entry>(wanted);
        for(var entry:entries.tailMap(cursor,false).values()) {result.add(entry);if(result.size()==wanted)return result;}
        for(var entry:entries.headMap(cursor,true).values()) {result.add(entry);if(result.size()==wanted)break;}
        return result;
    }

    /** The owner entry at {@code position}, or null. */
    public Entry get(long position){return entries.get(position);}
    public boolean forget(long position){if(entries.remove(position)==null)return false;setDirty();return true;}

    private Raw raw(){return new Raw(SCHEMA,new ArrayList<>(entries.values()));}
    private static DataResult<RainPuddleSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)throw new IllegalArgumentException("unsupported schema "+raw.schema());
            var data=new RainPuddleSavedData();
            for(var entry:raw.puddles())if(data.entries.putIfAbsent(entry.position(),entry)!=null)
                throw new IllegalArgumentException("duplicate puddle position");
            return DataResult.success(data);
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid rain puddles: "+e.getMessage());}
    }
}
