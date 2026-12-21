package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetBiomeSource.Named;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class RingGateTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void lowDryValleysUseTheGasFloorAndWaterRules() {
        // Bottom 0 can reach ground just below 5. Rounding or using the quart middle changes this boundary.
        assertTrue(PlanetBiomeSource.possibleLimnicGas(0,4.99,Double.NEGATIVE_INFINITY));
        assertFalse(PlanetBiomeSource.possibleLimnicGas(0,5,Double.NaN));
        assertTrue(PlanetBiomeSource.possibleLimnicGas(-8,-3.5,-3.5));
        assertFalse(PlanetBiomeSource.possibleLimnicGas(-8,-3.5,-3.49));
    }

    @Test void deepRingSkipsGasLayoutButSurfaceStillChecksIt() throws Exception {
        var base=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var lakes=PlanetModel.class.getDeclaredField("limnicLakes");
        lakes.setAccessible(true);
        var p=new PlanetModel(847L,new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var gas=marker();
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.LIMNIC_GAS,gas,Named.FYNBOS,marker()));
        source.bind(p);
        var dry=p.column(-830,-510);
        var wet=p.column(-830,-766);
        assertTrue(dry.height()>64&&!(dry.water()>dry.height()));
        assertTrue(wet.water()>wet.height());
        assertNull(lakes.get(p));
        assertSame(base,source.getNoiseBiome(-208,0,-128,null));
        assertNull(lakes.get(p),"deep ring started the global gas layout");
        assertSame(base,source.getNoiseBiome(-208,0,-192,null));
        assertNull(lakes.get(p));
        int y=(int)Math.ceil(dry.height()/4);
        source.getNoiseBiome(-208,y,-128,null);
        assertNotNull(lakes.get(p),"surface must still use the authoritative layout");
    }
}
