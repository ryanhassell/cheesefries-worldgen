package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class MapRadarInspectTests {
    private static final int SIDE=16384, N=32;

    private static MapRaster.Camera camera(boolean flat,boolean wrapped,double zoom) {
        return new MapRaster.Camera(flat,wrapped?Math.PI:0,0,zoom,0,0,SIDE,SIDE,63,
                MapRaster.Layer.RELIEF,MapStyle.defaults(),0,
                wrapped?MapProjection.wrapped(SIDE):MapProjection.bounded(SIDE));
    }

    private static State front(boolean east,int phase,int center,int span) {
        byte[] layers=new byte[N*N*3];
        for(int z=0;z<N;z++) for(int x=0;x<N;x++) {
            int index=(z*N+x)*3;
            if((x>=N/2)==east) {
                layers[index]=(byte)224;
                layers[index+2]=(byte)(48<<2|phase);
            } // Dry cells encode zero, including a zero (snow) phase.
        }
        return new State(1,"test",100,0,center,0,span,N,layers,new byte[0],new byte[0]);
    }

    @Test void aBlueRadarPixelUnderTheCursorCannotReadClearWhileTheNextAnswerWaits() {
        for(boolean wrapped:new boolean[]{false,true}) for(double zoom:new double[]{0,.95,2.1}) {
            var c=camera(zoom==0,wrapped,zoom==0?1:zoom);
            var packet=front(wrapped,RAIN,0,SIDE);
            var sky=new PlanetAtmosphereLayer();
            sky.receive(packet,c.surface(),0);
            var visible=PlanetAtmosphereLayer.paint(c,packet,0);
            var clear=new State(2,"test",140,0,0,0,SIDE,N,new byte[N*N*3],new byte[0],new byte[0]);
            sky.receive(clear,c.surface(),2_000_000_000L);
            assertSame(clear,sky.latest());
            int checked=0;
            for(int px=0;px<384;px++) {
                int abgr=visible.pixels()[192*384+px];
                if((abgr>>>24)<80||((abgr>>>16)&255)-(abgr&255)<80) continue;
                double[] point=WrappedMap.pick(384,visible.camera(),px+.5,192.5);
                assertTrue(visible.describe(point[0],point[1],"").contains("rain"));
                checked++;
            }
            assertTrue(checked>10);
            var replacement=PlanetAtmosphereLayer.paint(c,clear,2_000_000_000L);
            assertEquals("Clear sky",replacement.describe(wrapped?-8190:0,0,""));
        }
    }

    @Test void snowMassRespectsDryNeighboursAndLocalHazardsTakePriority() {
        var cam=camera(true,false,1);
        for(int phase:new int[]{RAIN,MIXED,SNOW}) {
            var sheet=PlanetAtmosphereLayer.paint(cam,front(false,phase,0,SIDE),0);
            String expected=phase==RAIN?"rain":phase==SNOW?"snow":"mix";
            assertTrue(sheet.describe(1,0,"").contains(expected));
            assertTrue(sheet.describe(1,0,"Hail 12 mm").startsWith("Hail 12 mm"));
            assertEquals("Clear sky",sheet.describe(4096,0,""));
            assertNull(sheet.describe(8192,0,""));
        }
    }

    @Test void partialSheetAcrossTheSeamNeverJoinsItsOwnOppositeEdges() {
        var sheet=PlanetAtmosphereLayer.paint(camera(true,true,1),front(false,RAIN,8128,1024),0);
        assertTrue(sheet.describe(7616,0,"").contains("rain"));
        assertNull(sheet.describe(7615,0,""));
        assertEquals("Clear sky",sheet.describe(-7809,0,""));
        assertNull(sheet.describe(-7744,0,""));
        assertEquals(sheet.describe(8200,0,""),sheet.describe(-8184,0,""));
    }

    @Test void aBoundedGlobeKeepsTheClosingMeridianAndSouthPoleInspectable() {
        var sheet=PlanetAtmosphereLayer.paint(camera(false,false,1),front(true,SNOW,0,SIDE),0);
        assertTrue(sheet.describe(8192,0,"").contains("snow"));
        assertNotNull(sheet.describe(1024,8192,""));
        assertNull(sheet.describe(8193,0,""));
    }
}
