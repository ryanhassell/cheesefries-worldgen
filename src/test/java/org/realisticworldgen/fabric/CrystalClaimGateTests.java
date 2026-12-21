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

class CrystalClaimGateTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void dryRingDefersLayoutButOtherDepthsStillConsultIt() {
        var base=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var p=new PlanetModel(847L,new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.CRYSTAL_CAVES,marker()));
        source.bind(p);
        var corner=p.column(-832,-512);
        assertTrue(corner.height()>46);
        assertFalse(p.landformsBuilt().contains("crystal caves"));
        assertSame(base,source.selectCaveBiome(base,p,-832,0,-512,corner));
        assertFalse(p.landformsBuilt().contains("crystal caves"));
        source.selectCaveBiome(base,p,-832,4,-512,corner);
        assertTrue(p.landformsBuilt().contains("crystal caves"));
    }

    @Test void anAdjacentVentingCellMustStillReachTheSearch() throws Exception {
        var p=new PlanetModel(847L,new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        // Give the central cell a gypsum bed before the first lookup. Its jittered
        // chamber can overlap a quart in any of the eight neighbours.
        var g=p.grid;
        int centre=g.index(0,14,7);
        assertTrue(p.height(centre)>64&&p.fumaroles.district(0,g.u(centre),g.v(centre))>=0);
        var field=PlanetModel.class.getDeclaredField("sediment");
        field.setAccessible(true);
        var bed=(byte[])field.get(p);
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)
            bed[g.neighbor(centre,dx,dz)]=(byte)org.realisticworldgen.planet.Sediment.EVAPORITE.ordinal();
        long tiles=p.fineErosion().tilesComputed();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)
            assertTrue(PlanetBiomeSource.CrystalSearch.possible(p,-192+128*dx,-1088+128*dz));
        assertEquals(tiles,p.fineErosion().tilesComputed());
        assertFalse(p.landformsBuilt().contains("crystal caves"));
    }
}
