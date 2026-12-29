package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class BoundedWaterfallLocatorTests {
    @Test void nearIncludesTheReportedLipBlockAtTheMinimumRadiusFromEverySide() {
        var model=new PlanetModel(99,new PlanetConfig(4096,48,12,.5,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true));
        var fall=model.rivers.waterfall(1782);
        assertNotNull(fall);
        int x=-1499,z=1152;
        assertEquals(111,model.column(x,z).fallingWater());
        assertEquals(111,fall.top());
        var search=PlanetSites.kind("waterfall").search();
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            for(double distance:new double[]{15,16.01,16}) {
                double ox=x+.5+d[0]*distance,oz=z+.5+d[1]*distance;
                var result=search.find(new PlanetSites.Query(model,ox,oz,16,PlanetCommands.NEAR_LIMIT,Long.MAX_VALUE));
                assertTrue(result.complete());
                var target=result.hits().stream().filter(h->h.site().x()==x&&h.site().z()==z).findFirst();
                assertEquals(distance<=16,target.isPresent(),"origin "+ox+", "+oz);
                if(target.isPresent()) {
                    assertEquals(distance,target.get().distance());
                    assertEquals(fall.top()+1,target.get().site().y());
                }
            }
        }
    }
}
