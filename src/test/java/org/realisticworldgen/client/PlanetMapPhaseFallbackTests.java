package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.AtmosphereMapPackets;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapPhaseFallbackTests {
    @Test void onlyTheAvailableLocalReadingSurvivesAnAbsentRadar() {
        double[] point={12,0};
        for(String phase:new String[]{"Freezing rain","Rain","Snow","Sleet","Hail 9 mm"})
            assertEquals(phase,PlanetMapScreen.skyAt(null,point,phase));
        assertNull(PlanetMapScreen.skyAt(null,point,""));
        assertNull(PlanetMapScreen.skyAt(null,null,"Freezing rain"));
    }

    @Test void regionalEdgeKeepsTheLocalPhaseWithoutInventingCloudCover() {
        var cam=new MapRaster.Camera(true,0,0,1,0,0,4096,16384,63,
                MapRaster.Layer.RELIEF,MapStyle.defaults(),0,MapProjection.bounded(16384));
        var packet=new AtmosphereMapPackets.State(1,"test",100,0,0,0,2048,32,
                new byte[32*32*3],new byte[0],new byte[0]);
        assertTrue(PlanetAtmosphereLayer.visible(packet,cam,0,1));
        var sheet=PlanetAtmosphereLayer.paint(cam,packet,0);
        double[] outside={1500,0};
        assertNull(sheet.describe(outside[0],outside[1],"Freezing rain"));
        assertNull(PlanetMapScreen.skyAt(sheet,outside,""));
        assertEquals("Freezing rain",PlanetMapScreen.skyAt(sheet,outside,"Freezing rain"));
        for(String phase:new String[]{"","Freezing rain"}) {
            String reading=sheet.describe(0,0,phase);
            assertNotNull(reading);
            assertEquals(reading,PlanetMapScreen.skyAt(sheet,new double[]{0,0},phase));
        }
    }
}
