package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.SurfaceSnowBudget;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Durable, chunk-independent ownership ledger for surface snow SWE; it owns no vanilla snow blocks. */
public final class SurfaceSnowSavedData extends SavedData {
    public static final int SCHEMA=2,MAX_PERSISTED_CELLS=1_572_864;
    private record RawCell(int cell,long source,long tick,double stored,double snowfall,double melt,
                           Optional<Double> bulkDensity,Optional<Double> coldContent) {}
    private record Raw(int schema,List<RawCell> cells) {}
    private static final Codec<RawCell> CELL_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("cell").forGetter(RawCell::cell),Codec.LONG.fieldOf("source").forGetter(RawCell::source),
            Codec.LONG.fieldOf("tick").forGetter(RawCell::tick),Codec.DOUBLE.fieldOf("stored_swe_mm").forGetter(RawCell::stored),
            Codec.DOUBLE.fieldOf("snowfall_swe_mm").forGetter(RawCell::snowfall),
            Codec.DOUBLE.fieldOf("melt_mm").forGetter(RawCell::melt),
            Codec.DOUBLE.optionalFieldOf("bulk_density_kg_m3").forGetter(RawCell::bulkDensity),
            Codec.DOUBLE.optionalFieldOf("cold_content_mj_m2").forGetter(RawCell::coldContent)).apply(i,RawCell::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            CELL_CODEC.listOf().fieldOf("cells").forGetter(Raw::cells)).apply(i,Raw::new));
    public static final Codec<SurfaceSnowSavedData> CODEC=RAW_CODEC.flatXmap(SurfaceSnowSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<SurfaceSnowSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_snow"),
            SurfaceSnowSavedData::new,CODEC,DataFixTypes.LEVEL);

    private Map<Integer,SurfaceSnowBudget.State> cells=Map.of();
    public SurfaceSnowSavedData() {}
    private SurfaceSnowSavedData(Map<Integer,SurfaceSnowBudget.State> cells){this.cells=Map.copyOf(cells);}
    public Map<Integer,SurfaceSnowBudget.State> cells(){return cells;}

    /** Atomically replaces the complete validated ledger after pure budget advancement. */
    public void set(Map<Integer,SurfaceSnowBudget.State> cells) {
        this.cells=validated(cells);setDirty();
    }

    private Raw raw(){return new Raw(SCHEMA,cells.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e->{
        var s=e.getValue();return new RawCell(e.getKey(),s.sourceIdentity(),s.nextWeatherTick(),s.storedSweMm(),
                s.cumulativeSnowfallSweMm(),s.cumulativeMeltMm(),Optional.of(s.bulkDensityKgM3()),
                Optional.of(s.coldContentMJPerM2()));}).toList());}

    private static DataResult<SurfaceSnowSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=1&&raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported surface-snow schema "+raw.schema());
            if(raw.cells().size()>MAX_PERSISTED_CELLS)throw new IllegalArgumentException("surface-snow cell cap exceeded");
            var cells=new LinkedHashMap<Integer,SurfaceSnowBudget.State>();
            for(var c:raw.cells()) {
                if(raw.schema()==SCHEMA&&(c.bulkDensity().isEmpty()||c.coldContent().isEmpty()))
                    throw new IllegalArgumentException("schema 2 cell is missing snow thermodynamic state");
                double density=raw.schema()==1?(c.stored()>0?300:SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3):c.bulkDensity().orElseThrow();
                double cold=raw.schema()==1?0:c.coldContent().orElseThrow();
                if(c.cell()<0||cells.putIfAbsent(c.cell(),new SurfaceSnowBudget.State(c.source(),c.tick(),
                        c.stored(),c.snowfall(),c.melt(),density,cold))!=null)
                    throw new IllegalArgumentException("invalid or duplicate cell "+c.cell());
            }
            return DataResult.success(new SurfaceSnowSavedData(cells));
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid surface-snow data: "+e.getMessage());}
    }

    private static Map<Integer,SurfaceSnowBudget.State> validated(Map<Integer,SurfaceSnowBudget.State> input) {
        if(input==null)throw new IllegalArgumentException("missing surface-snow cells");
        if(input.size()>MAX_PERSISTED_CELLS)throw new IllegalArgumentException("surface-snow cell cap exceeded");
        var copy=new LinkedHashMap<Integer,SurfaceSnowBudget.State>();
        input.forEach((cell,state)->{if(cell==null||cell<0||state==null)throw new IllegalArgumentException("invalid surface-snow cell");copy.put(cell,state);});
        return Map.copyOf(copy);
    }
}
