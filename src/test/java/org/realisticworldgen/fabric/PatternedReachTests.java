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

class PatternedReachTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void distantSearchDefersInventoryAndKeepsBothFieldClaims() {
        var base=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var p=new PlanetModel(-8017371772679740918L,new PlanetConfig(4096,32,16,.55,.65,.35,63,PlanetConfig.Topology.BOUNDED,true));
        var frost=marker();
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.PATTERNED_GROUND,frost));
        source.bind(p);
        for(int z=-4;z<=4;z++) for(int x=-4;x<=4;x++) assertSame(base,source.getNoiseBiome(x,16,z,null));
        assertFalse(p.landformsBuilt().contains("patterned ground"));

        assertSame(frost,source.getNoiseBiome(-209,23,-321,null));
        assertSame(frost,source.getNoiseBiome(6,17,387,null));
        var pg=p.patternedGround();
        assertEquals(2,pg.fields().size());
        // Include the loose bins used by both the pingo mask and the block pass.
        for(var field:pg.fields()) {
            int x0=(int)Math.floor(field.x())&~15,z0=(int)Math.floor(field.z())&~15;
            for(int dz=-384;dz<=384;dz+=16) for(int dx=-384;dx<=384;dx+=16) {
                int x=x0+dx,z=z0+dz;
                if(pg.touches(x,z)) assertTrue(PatternedReach.possible(p,x,z));
            }
        }
    }
}
