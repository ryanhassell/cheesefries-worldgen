package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets;

import static org.junit.jupiter.api.Assertions.*;

class GlobeSkyHoverTests {
    private static final int SIDE=32768, GRID=128, SKY=384;

    // A high ridge just inside the eastern fold and a weather front across its flank.
    private static GlobeChart ridge(boolean wrap) {
        int n=384;
        var land=new byte[n*n];
        var height=new short[n*n];
        for(int z=0;z<n;z++) for(int x=0;x<n;x++) {
            double d=Math.hypot((x-231.5)/12,(z-191.5)/32);
            int rise=(int)(260*Math.clamp(1.45-d,0,1));
            height[z*n+x]=(short)(75+rise);
            land[z*n+x]=(byte)(rise>84?6:1);
        }
        return new GlobeChart(SIDE,63,wrap,n,land,height,List.of());
    }

    private static MapRaster.Camera view(boolean wrap) {
        var camera=new MapCamera(wrap?MapProjection.wrapped(SIDE):MapProjection.bounded(SIDE));
        camera.lookAt(-.035*SIDE,0,false);
        camera.zoomTo(camera.span()/1.35,false);
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),5);
    }

    private static PlanetAtmosphereLayer.Frame front(MapRaster.Camera cam,boolean east) {
        byte[] data=new byte[GRID*GRID*3];
        for(int i=0;i<GRID*GRID;i++) if((i%GRID>=78)==east) {
            data[i*3]=(byte)224;
            data[i*3+2]=(byte)(48<<2|AtmosphereMapPackets.RAIN);
        }
        var state=new AtmosphereMapPackets.State(1,"test",500,0,0,0,SIDE,GRID,data,new byte[0],new byte[0]);
        return PlanetAtmosphereLayer.paint(cam,state,10);
    }

    private static String inspect(PlanetAtmosphereLayer.Frame sheet,GlobeChart chart,int x,int y,String phase) {
        // Odd GUI coordinates on a 768-wide map hit exact weather texel centres.
        var cam=sheet.camera();
        int size=MapFramePolicy.resolution(768);
        double scale=768./size, px=(2*x+1)/scale, py=(2*y+1)/scale;
        var terrain=MapInteraction.pick(size,cam,px,py,chart);
        assertNotNull(terrain);
        var hover=PlanetMapScreen.Hover.at(size,cam,px,py,chart);
        assertArrayEquals(terrain,hover.terrain(),0);
        return hover.conditions(sheet,phase);
    }

    @Test void turnedRidgeKeepsItsGroundCoordinatesButReadsTheVisibleRainBank() {
        for(boolean wrap:new boolean[]{false,true}) {
            var cam=view(wrap);
            var chart=ridge(wrap);
            var rain=front(cam,true);
            int abgr=rain.pixels()[191*SKY+349];
            assertTrue((abgr>>>24)>=80&&((abgr>>>16)&255)-(abgr&255)>80);
            var ground=MapInteraction.pick(SKY,cam,349.5,191.5,chart);
            var sky=MapInteraction.pick(SKY,cam,349.5,191.5);
            assertTrue(sky[0]-ground[0]>200);
            assertEquals("Clear sky",rain.describe(ground[0],ground[1],""));
            String visible=rain.describe(sky[0],sky[1],"");
            assertTrue(visible.contains("rain"));
            assertEquals(visible,inspect(rain,chart,349,191,""));
            assertEquals(visible,inspect(rain,null,349,191,""));
            assertTrue(inspect(rain,chart,349,191,"Freezing rain").startsWith("Freezing rain"));
        }
    }

    @Test void drySideOfTheFrontCannotBorrowRainFromTheRaisedGround() {
        var cam=view(false);
        var chart=ridge(false);
        var dry=front(cam,false);
        assertEquals(0,dry.pixels()[191*SKY+358]);
        var ground=MapInteraction.pick(SKY,cam,358.5,191.5,chart);
        assertTrue(dry.describe(ground[0],ground[1],"").contains("rain"));
        assertEquals("Clear sky",inspect(dry,chart,358,191,""));
    }

    @Test void projectingSummitBeyondTheSkySheetKeepsOnlyLocalWarnings() {
        var cam=view(true);
        var chart=ridge(true);
        var rain=front(cam,true);
        assertNull(MapInteraction.pick(SKY,cam,368.5,191.5));
        assertEquals(0,rain.pixels()[191*SKY+368]);
        var ground=MapInteraction.pick(SKY,cam,368.5,191.5,chart);
        assertTrue(rain.describe(ground[0],ground[1],"").contains("rain"));
        assertEquals("Hail 9 mm",inspect(rain,chart,368,191,"Hail 9 mm"));
        assertNull(inspect(rain,chart,368,191,""));
    }
}
