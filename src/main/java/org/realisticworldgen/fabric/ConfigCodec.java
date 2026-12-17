package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.realisticworldgen.planet.PlanetConfig;

public final class ConfigCodec {
    private ConfigCodec() {}
    private record Values(int side,int resolution,int plates,double ocean,double relief,double erosion,int sea,String topology,boolean latitude,double rivers,double lakes) {}
    public static final Codec<PlanetConfig> CODEC=RecordCodecBuilder.<Values>create(i->i.group(
            Codec.intRange(4096,1048576).fieldOf("side").forGetter(Values::side),
            Codec.intRange(32,1024).fieldOf("resolution").forGetter(Values::resolution),
            Codec.intRange(8,96).fieldOf("plates").forGetter(Values::plates),
            Codec.doubleRange(.5,.9).fieldOf("ocean_fraction").forGetter(Values::ocean),
            Codec.doubleRange(.25,1.4).fieldOf("relief").forGetter(Values::relief),
            Codec.doubleRange(0,1).fieldOf("erosion").forGetter(Values::erosion),
            Codec.intRange(32,96).fieldOf("sea_level").forGetter(Values::sea),
            Codec.STRING.fieldOf("topology").forGetter(Values::topology),
            Codec.BOOL.fieldOf("latitude").forGetter(Values::latitude),
            Codec.doubleRange(.25,4).optionalFieldOf("river_density",1.0).forGetter(Values::rivers),
            Codec.doubleRange(0,3).optionalFieldOf("lake_frequency",.75).forGetter(Values::lakes)
    ).apply(i,Values::new)).comapFlatMap(v->{
        try {
            return DataResult.success(new PlanetConfig(v.side,v.resolution,v.plates,v.ocean,v.relief,v.erosion,v.sea,
                    PlanetConfig.Topology.valueOf(v.topology.toUpperCase(java.util.Locale.ROOT)),v.latitude,v.rivers,v.lakes));
        } catch(IllegalArgumentException e) { return DataResult.error(()->"Invalid planet configuration: "+e.getMessage()); }
    },v->new Values(v.side(),v.resolution(),v.plates(),v.oceanFraction(),v.relief(),v.erosion(),v.seaLevel(),v.topology().name(),v.latitude(),v.riverDensity(),v.lakeFrequency()));
}
