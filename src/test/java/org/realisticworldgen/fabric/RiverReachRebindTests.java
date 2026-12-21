package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetBiomeSource.Named;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.riverform.RiverType;

import static org.junit.jupiter.api.Assertions.*;

class RiverReachRebindTests {
    @Test void sameQuartOnAnotherPlanetUsesItsOwnWaterClass() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var muddy=marker();
        var clear=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),marker()))));
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.MUDDY_RIVER,muddy,Named.CLEAR_RIVER,clear));
        var a=river(847,RiverType.WaterClass.MUDDY);
        var b=river(848,RiverType.WaterClass.CLEAR);
        source.bind(a);
        assertSame(muddy,source.getNoiseBiome(0,16,0,null));
        source.bind(b);
        assertSame(clear,source.getNoiseBiome(0,16,0,null));
        source.bind(a);
        assertSame(muddy,source.getNoiseBiome(0,16,0,null));
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    /** One wet quart with a uniform station table. No dependence on a seed's river placement. */
    private static PlanetModel river(long seed,RiverType.WaterClass colour) throws Exception {
        var p=new PlanetModel(seed,new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var stations=new RiverType[1][RiverTypes.STATIONS];
        Arrays.fill(stations[0],RiverType.GEOTHERMAL);
        var store=RiverTypes.ofStations(new int[]{1},stations);
        var water=RiverTypes.class.getDeclaredField("water");
        water.setAccessible(true);
        Arrays.fill((byte[])water.get(store),(byte)colour.ordinal());
        var types=PlanetModel.class.getDeclaredField("riverTypes");
        types.setAccessible(true);
        types.set(p,store);

        var wet=new PlanetModel.Sample(62,63,1,.5,.1,0,0,0,0,0,Sediment.SAND,0,0,.4,63,Double.NEGATIVE_INFINITY,0,0,0,0,0,0);
        var slots=ColumnCache.class.getDeclaredField("slots");
        slots.setAccessible(true);
        @SuppressWarnings("unchecked")
        var cache=(AtomicReferenceArray<Object>)slots.get(p.columnCache());
        var entry=Class.forName(ColumnCache.class.getName()+"$Entry").getDeclaredConstructor(long.class,PlanetModel.Sample.class,long.class);
        entry.setAccessible(true);
        for(long key:new long[]{0L,2L<<32|2L}) cache.set((int)Noise.mix(key)&(cache.length()-1),entry.newInstance(key,wet,1L));
        return p;
    }
}
