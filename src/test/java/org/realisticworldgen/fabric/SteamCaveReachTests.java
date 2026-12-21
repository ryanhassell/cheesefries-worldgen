package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SteamCaves;

import static org.junit.jupiter.api.Assertions.*;

class SteamCaveReachTests {
    @Test void absentSourceSkipsGlobalValidationAcrossChunkBoundaries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var config=new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var model=new PlanetModel(847L,config);
        assertNull(model.derived(SteamCaves.class));
        for(int z=-16;z<=16;z+=16) for(int x=-16;x<=16;x+=16) {
            assertFalse(SteamCaves.mayTouch(model,x,z));
            assertNull(PlanetChunkGenerator.steamAt(model,x,z));
        }
        assertNull(model.derived(SteamCaves.class),"a rejected chunk must not build the steam index");
    }
}
