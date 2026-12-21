package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetBiomeSource.Named;
import org.realisticworldgen.planet.IceShelves;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class IceShelfSearchTests {
    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void skipDeepLandButKeepSeaAndSurfaceApron() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var base=marker();
        var ice=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.ICE_SHELVES,ice));
        var p=new PlanetModel(-8017371772679740918L,new PlanetConfig(
                4096,64,8,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        source.bind(p);
        var shelves=IceShelves.of(p);
        var field=IceShelves.class.getDeclaredField("layouts");
        field.setAccessible(true);
        var layouts=(Map<?,?>)field.get(shelves);

        assertTrue(shelves.touches(-784,1360));
        assertTrue(p.column(-774,1362).height()>63);
        assertSame(base,source.getNoiseBiome(-194,0,340,null));
        assertTrue(layouts.isEmpty(),"deep land started a shelf layout");

        // The corner is dry but the centre is exactly at sea level. Its shelf
        // owns the entire column, including the deep stronghold search quart.
        assertTrue(p.column(-776,1388).height()>63);
        assertEquals(63.0,p.column(-774,1390).height());
        assertSame(ice,source.getNoiseBiome(-194,0,347,null));
        assertFalse(layouts.isEmpty());
        assertTrue(shelves.claims(-774,2,1390));
        assertSame(ice,source.getNoiseBiome(-194,100,347,null));

        assertEquals(IceShelves.Part.APRON,shelves.at(-774,1362).part());
        assertFalse(shelves.claims(-774,2,1362));
        assertSame(base,source.getNoiseBiome(-194,16,340,null));
        assertSame(ice,source.getNoiseBiome(-194,17,340,null));
    }
}
