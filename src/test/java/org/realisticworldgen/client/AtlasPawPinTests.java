package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.atlas.Waypoints.Waypoint;

import static org.junit.jupiter.api.Assertions.*;

class AtlasPawPinTests {
    private static final AtlasBook BOOK=AtlasBook.fit(560,310);
    private static final String DIM="minecraft:overworld";

    private static int[] sheet(String name) throws IOException {
        try(var in=AtlasPawPinTests.class.getResourceAsStream(
                "/assets/realistic_worldgen/textures/gui/atlas_"+name+".png")) {
            assertNotNull(in);
            var image=ImageIO.read(in);
            return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
        }
    }

    private static MapRaster.Camera frame(MapCamera camera) {
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),camera.atlasLevel());
    }

    @Test void selectedSightingHidesBothFlagsAcrossTheSeamUntilZoomSeparatesThem(@TempDir Path dir) throws IOException {
        var flags=sheet("wayfinders");
        var paw=sheet("paw");
        var paws=new AtlasWildlife.Paws();
        var camera=new MapCamera(MapProjection.wrapped(4096));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(-2047.5,.5,false);
        camera.zoomTo(384,false);
        var cam=frame(camera);
        int x=BOOK.x()+128,y=BOOK.y()+128;
        var first=new Waypoint("Trail",DIM,2043,11,-1);
        var last=new Waypoint("Camp",DIM,2043,11,-1);
        var file=WaypointFile.local(dir,dir.resolve("flags"),847,m->fail(m));
        file.points().addAll(List.of(first,last));
        assertTrue(file.save());
        paws.stamp(x,y,true);
        var mask=paws.cover(paw,null);
        assertEquals(1,BOOK.pinAt(file.points(),DIM,cam,x,y-4,flags));
        assertEquals(-1,BOOK.pinAt(file.points(),DIM,cam,x,y-4,flags,mask));
        assertFalse(mask.covers(x-4,y+12));
        assertEquals(1,BOOK.pinAt(file.points(),DIM,cam,x-4,y+12,flags));
        assertEquals(-1,BOOK.pinAt(file.points(),DIM,cam,x-4,y+12,flags,mask));

        camera.zoomTo(64,false);
        var near=frame(camera);
        var p=WrappedMap.screen(BOOK.size(),near,last.x(),last.z());
        int u=BOOK.markerLeft(BOOK.x()+(int)p[0],true)+7;
        int v=BOOK.markerTop(BOOK.y()+(int)p[1],true)+4;
        int hit=BOOK.pinAt(file.points(),DIM,near,u,v,flags,mask);
        assertEquals(1,hit);
        assertEquals(last,file.points().remove(hit));
        assertTrue(file.save());
        assertEquals(List.of(first),WaypointFile.local(dir,dir.resolve("flags"),847,m->fail(m)).points());
    }

    @Test void pawInkAndChartSealsCombineWithoutLosingTransparentCornersOrKeepingOldHits() throws IOException {
        var paws=new AtlasWildlife.Paws();
        var minerals=new AtlasMinerals();
        var paw=sheet("paw");
        var flags=sheet("wayfinders");
        var camera=new MapCamera(MapProjection.bounded(4096));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(0,0,false);
        camera.zoomTo(256,false);
        var cam=frame(camera);
        int x=BOOK.x()+128,y=BOOK.y()+128;
        var flagsHere=List.of(new Waypoint("Camp",DIM,-4,7,-1));
        paws.stamp(x,y,false);
        minerals.stamp(x+32,y,0,true,false);
        var seals=minerals.cover(sheet("oreseals"));
        var mask=paws.cover(paw,seals);
        assertTrue(mask.covers(x+32,y));
        assertEquals(0,BOOK.pinAt(flagsHere,DIM,cam,x,y-4,flags));
        assertEquals(-1,BOOK.pinAt(flagsHere,DIM,cam,x,y-4,flags,mask));
        assertEquals(0,BOOK.pinAt(flagsHere,DIM,cam,x+6,y-4,flags,mask));
        paws.clear();
        assertSame(seals,paws.cover(paw,seals));
        assertEquals(0,BOOK.pinAt(flagsHere,DIM,cam,x,y-4,flags,paws.cover(paw,seals)));
    }
}
