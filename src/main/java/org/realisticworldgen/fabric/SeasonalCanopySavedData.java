package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.SeasonalCanopyPhenology;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Prototype durable explicit ownership for reversible seasonal canopy projection. It never discovers or claims live
 * leaves. Its global cap makes it unsuitable for whole-planet enrollment; live use requires lossless per-chunk shards.
 */
public final class SeasonalCanopySavedData extends SavedData {
    public static final int SCHEMA=1,MAX_OWNED=65_536;
    public enum Leaf {OAK,BIRCH,DARK_OAK,RED_POPLAR,ORANGE_POPLAR,YELLOW_POPLAR}
    public record Entry(Leaf original,SeasonalCanopyPhenology.Appearance expected) {
        public Entry {if(original==null||expected==null)throw new IllegalArgumentException("invalid seasonal canopy owner");}
    }
    private record RawEntry(long position,String original,String expected) {}
    private record Raw(int schema,long modelFingerprint,List<RawEntry> entries) {}
    private static final Codec<RawEntry> ENTRY_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(RawEntry::position),Codec.STRING.fieldOf("original").forGetter(RawEntry::original),
            Codec.STRING.fieldOf("expected").forGetter(RawEntry::expected)).apply(i,RawEntry::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),Codec.LONG.fieldOf("model_fingerprint").forGetter(Raw::modelFingerprint),
            ENTRY_CODEC.listOf().fieldOf("entries").forGetter(Raw::entries)).apply(i,Raw::new));
    public static final Codec<SeasonalCanopySavedData> CODEC=RAW_CODEC.flatXmap(SeasonalCanopySavedData::decode,d->DataResult.success(d.raw()));
    public static final SavedDataType<SeasonalCanopySavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"seasonal_canopy"),SeasonalCanopySavedData::new,CODEC,DataFixTypes.LEVEL);

    private long modelFingerprint;private Map<Long,Entry> entries=Map.of();
    public SeasonalCanopySavedData() {}
    private SeasonalCanopySavedData(long modelFingerprint,Map<Long,Entry> entries){this.modelFingerprint=modelFingerprint;this.entries=validated(entries);}
    public long modelFingerprint(){return modelFingerprint;}
    public Map<Long,Entry> entries(){return entries;}

    /** Replaces the complete pre-authorized owner set; callers must enroll only leaves known to be world-generated. */
    void set(long modelFingerprint,Map<Long,Entry> entries) {
        if(modelFingerprint==0)throw new IllegalArgumentException("missing seasonal canopy model");
        this.modelFingerprint=modelFingerprint;this.entries=validated(entries);setDirty();
    }

    private Raw raw(){return new Raw(SCHEMA,modelFingerprint,entries.entrySet().stream().map(e->new RawEntry(e.getKey(),
            e.getValue().original().name(),e.getValue().expected().name())).toList());}
    private static DataResult<SeasonalCanopySavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA||raw.entries().size()>MAX_OWNED)throw new IllegalArgumentException("unsupported seasonal canopy data");
            if(raw.modelFingerprint()==0&&!raw.entries().isEmpty())throw new IllegalArgumentException("owners lack a model");
            var entries=new LinkedHashMap<Long,Entry>();
            for(var entry:raw.entries())if(entries.putIfAbsent(entry.position(),new Entry(Leaf.valueOf(entry.original()),
                    SeasonalCanopyPhenology.Appearance.valueOf(entry.expected())))!=null)
                throw new IllegalArgumentException("duplicate seasonal canopy position");
            return DataResult.success(new SeasonalCanopySavedData(raw.modelFingerprint(),entries));
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid seasonal canopy data: "+e.getMessage());}
    }
    private static Map<Long,Entry> validated(Map<Long,Entry> input) {
        if(input==null||input.size()>MAX_OWNED)throw new IllegalArgumentException("invalid seasonal canopy owner count");
        var copy=new LinkedHashMap<Long,Entry>();input.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e->{
            if(e.getKey()==null||e.getValue()==null)throw new IllegalArgumentException("invalid seasonal canopy owner");copy.put(e.getKey(),e.getValue());});
        return Collections.unmodifiableMap(copy);
    }
}
