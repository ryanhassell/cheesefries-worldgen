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
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class GlacierClaimDepthTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Holder<Biome> marker() {
        return Holder.direct(new Biome.BiomeBuilder().temperature(.7f).downfall(.2f)
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build()).build());
    }

    @Test void ringBelowTheHeadSkipsTheLayoutButSurfaceStillGetsIce() throws Exception {
        var base=marker();
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var p=new PlanetModel(1L,new PlanetConfig(4096,32,16,.5,1.4,.35,63,PlanetConfig.Topology.BOUNDED,true));
        var ice=marker();
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(Named.GLACIERS,ice));
        source.bind(p);
        var g=Glaciers.of(p);
        var t=g.tongues().getFirst();
        int qx=(int)t.headX()/4,qz=(int)t.headZ()/4;
        var field=Glaciers.class.getDeclaredField("layouts");
        field.setAccessible(true);
        var layouts=(Map<?,?>)field.get(g);
        assertTrue(layouts.isEmpty());
        for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++)
            assertSame(base,source.getNoiseBiome(qx+dx,0,qz+dz,null));
        assertTrue(layouts.isEmpty(),"stronghold search traced a valley for deep rock");

        // Trigger the real trace at surface height, then use its actual head. A new course
        // through the valley can move the ice away from the original seed's fixed quart.
        int hy=(int)Math.floor(p.column(qx*4+2,qz*4+2).height()/4);
        source.getNoiseBiome(qx,hy,qz,null);
        assertTrue(layouts.containsKey(t.id()));
        var layout=g.layout(t);
        int x=(int)Math.floor(layout.px[0]/4),z=(int)Math.floor(layout.pz[0]/4);
        int y=(int)Math.floor(layout.surface[0]/4);
        assertSame(ice,source.getNoiseBiome(x,y,z,null));
        assertTrue(g.claims(x*4+2,y*4+2,z*4+2));
        for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++)
            assertFalse(g.claims((qx+dx)*4+2,2,(qz+dz)*4+2));
    }

    @Test void retainTheLowestStreamAndRaftClaims() {
        assertFalse(PlanetBiomeSource.belowGlacier(2,63,12.4)); // 2.4 cut and 8 below
        assertFalse(PlanetBiomeSource.belowGlacier(2,63,13));
        assertFalse(PlanetBiomeSource.belowGlacier(43,63,100)); // keep the conservative draft margin
        assertTrue(PlanetBiomeSource.belowGlacier(2,32,14));
        for(int sea:new int[]{32,63,96}) for(int h=-48;h<=192;h++)
            for(int y=-62;y<=70;y+=4) {
                if(y>=h-2.4-8||y>=sea-(4*2.4+1.5)-8)
                    assertFalse(PlanetBiomeSource.belowGlacier(y,sea,h));
            }
    }
}
