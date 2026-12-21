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
import org.realisticworldgen.planet.LavaTubes;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Volcanoes;

import static org.junit.jupiter.api.Assertions.*;

class LavaTubeReachTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void distantRingDefersVentsButNearbySearchAndRealTubesRemain() throws Exception {
        var base=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var p=new PlanetModel(0L,new PlanetConfig(8192,32,16,.55,1.2,.35,63,PlanetConfig.Topology.BOUNDED,true));
        var lava=marker();
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.LAVA_TUBES,lava));
        source.bind(p);
        assertTrue(p.column(1920,3456).height()>100);
        for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++)
            assertSame(base,source.getNoiseBiome(480+dx,0,864+dz,null));
        assertFalse(p.landformsBuilt().contains("lava tubes"));

        // Same search depth inside the vent box, then the two actual passages.
        assertSame(base,source.getNoiseBiome(-378,0,-7,null));
        assertTrue(p.landformsBuilt().contains("lava tubes"));
        assertSame(lava,source.getNoiseBiome(-378,26,-7,null));
        assertSame(lava,source.getNoiseBiome(-387,25,9,null));

        // Check the model's own inclusive boxes, not just the centreline.
        for(var n:p.lavaTubes().networks())
            for(String bx:List.of("boundMinX","boundMaxX")) for(String bz:List.of("boundMinZ","boundMaxZ"))
                assertTrue(PlanetBiomeSource.TubeSearch.possible(p,bound(n,bx),bound(n,bz)));
    }

    private static int bound(LavaTubes.Network n,String name) throws Exception {
        var field=LavaTubes.Network.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(n);
    }

    private static PlanetBiomeSource.TubeSearch search(Volcanoes.Kind kind,double youth) {
        var e=new Volcanoes.Edifice(0,kind,Volcanoes.Setting.HOTSPOT,0,-665.5,665.5,1080,100,63,
                1,1,0,0,0,0,0,0,youth,0,false,0,0,0,7L);
        return new PlanetBiomeSource.TubeSearch(List.of(e));
    }

    @Test void inclusiveYouthAndBothSidesOfNegativeBinEdges() {
        for(var kind:List.of(Volcanoes.Kind.FIELD,Volcanoes.Kind.SHIELD)) {
            double threshold=kind==Volcanoes.Kind.FIELD?LavaTubes.FIELD_YOUTH:LavaTubes.SHIELD_YOUTH;
            assertFalse(search(kind,Math.nextDown(threshold)).contains(-512,512));
            var index=search(kind,threshold);
            // Worst per-axis displacement from the edifice: 540 + 18 + 1854 plus rounding.
            for(int dx:new int[]{-2414,-1,0,1,2414}) for(int dz:new int[]{-2414,-1,0,1,2414})
                assertTrue(index.contains(-666+dx,666+dz));
            assertFalse(index.contains(-4096,512));
            assertFalse(index.contains(-512,4096));
        }
        assertFalse(search(Volcanoes.Kind.STRATO,1).contains(-512,512));
    }
}
