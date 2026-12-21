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

class SurfaceClaimDepthTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void strongholdDepthAndShallowSeabedLeaveSurfaceInventoriesCold() throws Exception {
        var planet=new PlanetModel(847L,new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var base=marker();
        var feature=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(
                Named.SULFUR_FLATS,feature,Named.TRAVERTINE_TERRACES,feature,Named.HOT_SPRINGS,feature,
                Named.GEYSER_BASINS,feature,Named.PATTERNED_GROUND,feature));
        source.bind(planet);
        var bed=planet.column(512,384);
        assertTrue(bed.height()>48&&bed.height()<63&&Double.isFinite(bed.water()));
        assertSame(base,source.getNoiseBiome(128,0,96,null));
        assertSame(base,source.getNoiseBiome(128,14,96,null));
        // Inspect publication without calling the getters that would build the inventories.
        for(String name:List.of("sulfurFlats","travertineTerraces","hotSprings","geyserBasins","patternedGround")) {
            var field=PlanetModel.class.getDeclaredField(name);
            field.setAccessible(true);
            assertNull(field.get(planet),name);
        }
    }

    @Test void dryVentBandIncludesBothEndpointsAtEverySeaLevel() {
        for(int sea:new int[]{32,63,96}) {
            int h=sea+5;
            var dry=sample(h,Double.NEGATIVE_INFINITY);
            assertTrue(PlanetBiomeSource.ventSurface(dry,h-8,sea));
            assertTrue(PlanetBiomeSource.ventSurface(dry,h+32,sea));
            assertFalse(PlanetBiomeSource.ventSurface(dry,h-9,sea));
            assertFalse(PlanetBiomeSource.ventSurface(dry,h+33,sea));
            assertFalse(PlanetBiomeSource.ventSurface(sample(h,h+1),h,sea));
            assertFalse(PlanetBiomeSource.ventSurface(sample(sea+4,Double.NEGATIVE_INFINITY),h,sea));
        }
    }

    private static PlanetModel.Sample sample(double h,double water) {
        return new PlanetModel.Sample(h,water,0,0,0,0,0,0,0,0,null,0,0,10,0,0,0,0,0,0,0,0);
    }
}
