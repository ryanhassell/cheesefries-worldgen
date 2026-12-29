package org.realisticworldgen.fabric.mob;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SodaLakes;

import static org.junit.jupiter.api.Assertions.*;

class PondWaterTests {
    @Test void sodaShallowsAreNotFreshPondsButTheRiverMouthStillIs() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var m=new PlanetModel(847,PlanetConfig.Size.SMALL.config(),step->{},true,true,true,true);
        SodaLakes.configureInletBeds(m,true);
        verify(m);
    }

    static void verify(PlanetModel m) {
        var soda=SodaLakes.of(m);
        for(int[] p:new int[][]{{-5024,-3824},{-4272,-3232},{-3400,4256}}) {
            int x=p[0],z=p[1];
            var s=m.column(x,z);
            assertEquals(2,(int)s.water()-s.top(63));
            assertTrue(MobSpawns.lakeEdgeClause(s,63));
            assertTrue(MobSpawns.Pond.PERCH.holds(MobSpawns.thermal(m,x,z)));
            assertTrue(soda.water(s,x,z));
            assertFalse(MobSpawns.pondColumn(m,x,z));
            assertFalse(MobSpawns.pondColumn(m,x,z,MobSpawns.Pond.PERCH));
        }
        // A shallow wooded freshwater shore remains part of the bluegill domain.
        assertFalse(soda.water(m.column(5255,-1738),5255,-1738));
        assertTrue(MobSpawns.pondColumn(m,5255,-1738,MobSpawns.Pond.BLUEGILL));
        // The incoming channel is fresh even inside the same lake footprint.
        int x=-5324,z=-3944;
        var s=m.column(x,z);
        assertTrue(soda.soda(m.lakeAt(x,z,s.height())));
        assertFalse(soda.water(s,x,z));
        assertTrue(MobSpawns.pondColumn(m,x,z,MobSpawns.Pond.PERCH));
        assertTrue(MobSpawns.pondColumn(m,x,z,MobSpawns.Pond.BLUEGILL));
    }
}
