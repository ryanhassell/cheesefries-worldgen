package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class GlobeReadingTests {
    private final MapCamera camera=new MapCamera(MapProjection.bounded(16384));
    private final PlanetAtmosphereLayer sky=new PlanetAtmosphereLayer();

    private MapRaster.Camera pose() {
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4);
    }

    private State packet(int token,int span,int cloud) {
        byte[] layers=new byte[16*16*3];
        for(int i=0;i<layers.length;i+=3) layers[i]=(byte)cloud;
        return new State(token,"test",token,0,0,0,span,16,layers,new byte[0],new byte[0]);
    }

    @Test void firstReplyAndReplacementAreSelectedAfterTerrainCompletes() {
        var view=pose();
        var displayed=sky.displayedAt(view);
        assertNull(sky.globeReading(view,"test",displayed,1));
        var first=packet(1,16384,50);
        sky.receive(first,camera.surface(),2);
        assertSame(first,sky.globeReading(view,"test",displayed,3).data());
        var next=packet(2,16384,200);
        sky.receive(next,camera.surface(),4);
        var selected=sky.globeReading(view,"test",first,5);
        assertSame(next,selected.data());
        assertEquals(4,selected.received());
        assertNull(sky.globeReading(view,"test",next,6));
        var latest=PlanetAtmosphereLayer.paint(view,selected.data(),selected.received());
        assertFalse(Arrays.equals(PlanetAtmosphereLayer.paint(view,first,2).pixels(),latest.pixels()));
        assertArrayEquals(PlanetAtmosphereLayer.paint(view,next,4).pixels(),latest.pixels());
        camera.drag(6,1,336,1);
        assertFalse(latest.aligned(pose()));
    }

    @Test void regionalArrivalDoesNotRenewAnExpiredOverviewOrCrossDimensions() {
        var full=packet(1,16384,120);
        sky.receive(full,camera.surface(),5);
        sky.receive(packet(2,512,190),camera.surface(),50);
        assertNull(sky.globeReading(pose(),"other",null,60));
        assertSame(full,sky.globeReading(pose(),"test",null,60).data());
        assertNull(sky.globeReading(pose(),"test",null,15_000_000_005L));
        camera.setMode(MapCamera.Mode.REGION,false);
        assertNull(sky.globeReading(pose(),"test",null,70));
        sky.reset();
        camera.setMode(MapCamera.Mode.GLOBE,false);
        assertNull(sky.globeReading(pose(),"test",null,80));
    }
}
