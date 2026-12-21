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

class SaltClaimDepthTests {
    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void deepSearchSkipsTheGlobalSaltLayoutButKeepsPossibleSeaLevels() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var base=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var salt=PlanetModel.class.getDeclaredField("saltCaves");
        salt.setAccessible(true);
        for(int sea:new int[]{63,32}) {
            var p=new PlanetModel(847L,new PlanetConfig(4096,32,8,.7,1,.45,sea,PlanetConfig.Topology.BOUNDED,true));
            var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.SALT_CAVES,marker()));
            source.bind(p);
            // No other cave claim competes here. Verify the corner clears the existing roof gate.
            var corner=p.column(512,384);
            assertTrue(corner.height()>=26,"fixture height "+corner.height());
            assertNull(salt.get(p));
            assertSame(base,source.selectCaveBiome(base,p,512,0,384,corner));
            if(sea==63) {
                assertNull(salt.get(p),"Y2 cannot reach a default salt cave");
                assertSame(base,source.selectCaveBiome(base,p,512,12,384,corner));
                assertNull(salt.get(p),"Y14 remains below the conservative bound");
                assertSame(base,source.selectCaveBiome(base,p,512,16,384,corner));
            }
            // Y18 at default sea and Y2 at low sea must still consult the complete layout.
            assertNotNull(salt.get(p),"sea level "+sea);
        }
    }
}
