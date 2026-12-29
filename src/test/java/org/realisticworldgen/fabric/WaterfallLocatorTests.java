package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WaterfallLocatorTests {
    private final PlanetModel model=new PlanetModel(99,new PlanetConfig(
            4096,48,12,.5,1,.45,63,PlanetConfig.Topology.WRAPPED,true));

    private PlanetSites.Result near(double x,double z) {
        return PlanetSites.kind("waterfall").search().find(
                new PlanetSites.Query(model,x,z,16,3,Long.MAX_VALUE));
    }

    @Test void bothLocatorsReportTheLipUnderfootAndKeepItsReach() {
        var fall=model.rivers.waterfall(1742);
        assertNotNull(fall);
        assertEquals(32,fall.drop());
        for(int[] p:new int[][]{{-816,1061},{3280,1061},{-9008,5157}}) {
            int x=p[0],z=p[1];
            assertEquals(98,model.column(x,z).fallingWater());
            var direct=PlanetCommands.nearestWaterfall(model,x+.5,z+.5);
            assertNotNull(direct);
            assertSame(fall,direct.fall());
            assertEquals(x,direct.x());
            assertEquals(z,direct.z());
            var nearby=near(x+.5,z+.5).hits().getFirst();
            assertEquals(0,nearby.distance());
            assertEquals(x,nearby.site().x());
            assertEquals(z,nearby.site().z());
            assertEquals(fall.top()+1,nearby.site().y());
        }
    }

    @Test void rangeUsesTheReportedBlockEvenWhenTheContinuousLipIsFartherAway() {
        // Continuous X is -815.302..., but the destination's centre is -815.5.
        var result=near(-831.5,1061.5);
        assertTrue(result.complete());
        assertEquals(1,result.hits().size());
        var hit=result.hits().getFirst();
        assertEquals(-816,hit.site().x());
        assertEquals(1061,hit.site().z());
        assertEquals(16,hit.distance());
        assertTrue(near(-831.51,1061.5).hits().isEmpty());
    }
}
