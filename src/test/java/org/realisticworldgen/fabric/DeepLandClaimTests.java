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
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class DeepLandClaimTests {
    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void strongholdDepthLeavesLandBuildersColdButTheSurfaceStillConsultsThem() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var p=new PlanetModel(847L,new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var base=marker();
        var land=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.STONE_FORESTS,land,
                Named.OBSIDIAN_FLOWS,land,Named.THERMOKARST,land,Named.MUD_VOLCANOES,land,Named.PEAT_BOGS,land));
        source.bind(p);
        // Same submerged column in all cases. The quart centres are Y2, Y46 and Y50.
        for(int y:new int[]{0,11,12}) {
            assertSame(base,source.getNoiseBiome(128,y,96,null));
            for(String name:List.of("stoneForests","obsidianFlows","thermokarst","mudVolcanoes","peatBogs")) {
                // Reading a lazy getter here would itself initialise the inventory.
                var field=PlanetModel.class.getDeclaredField(name);
                field.setAccessible(true);
                assertEquals(y==12,field.get(p)!=null,name+" at quart "+y);
            }
        }
    }
}
