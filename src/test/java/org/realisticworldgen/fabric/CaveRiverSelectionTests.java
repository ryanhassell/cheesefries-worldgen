package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetBiomeSource.Named;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCaveHabitats;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverSelectionTests {
    @Test void onlyPresetsWithRiverCaveResultsBuildTheHabitatIndex() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var base=Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var planet=new PlanetModel(847,new PlanetConfig(4096,32,8,.55,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var sample=planet.column(-960,-496);
        long tiles=planet.fineErosion().tilesComputed();
        for(var source:List.of(new PlanetBiomeSource(climate,List.of()),
                new PlanetBiomeSource(climate,List.of(),Map.of(Named.HEATHER_MOOR,base)))) {
            source.bind(planet);
            assertSame(base,source.getNoiseBiome(-240,0,-124,null));
            assertNull(source.caveRiverBiome(planet,-960,64,-496,sample));
            assertNull(planet.derived(RiverCaveHabitats.class));
            assertEquals(tiles,planet.fineErosion().tilesComputed());
        }

        // A sub-biome alone can own a quart even with both fallback slots absent.
        var lake=new PlanetBiomeSource(climate,List.of(),Map.of(Named.GLOWWORM_LAKE,base)).unboundCopy();
        lake.bind(planet);
        lake.caveRiverBiome(planet,-960,64,-496,sample);
        assertNotNull(planet.derived(RiverCaveHabitats.class));
    }
}
