package org.realisticworldgen.client;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.atlas.Waypoints.Waypoint;

import static org.junit.jupiter.api.Assertions.*;

class AtlasPinTests {
    private static final AtlasBook BOOK=AtlasBook.fit(560,310);
    private static final String DIM="minecraft:overworld";
    private static final MapRaster.Camera PAGE=page(false,0,0,256);

    private static MapRaster.Camera page(boolean wrap,double x,double z,double span) {
        var camera=new MapCamera(wrap?MapProjection.wrapped(4096):MapProjection.bounded(4096));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(x,z,false);
        camera.zoomTo(span,false);
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    private static int[] sheet() throws IOException {
        try(var stream=AtlasPinTests.class.getResourceAsStream("/assets/realistic_worldgen/textures/gui/atlas_wayfinders.png")) {
            assertNotNull(stream);
            var image=ImageIO.read(stream);
            return image.getRGB(0,0,64,16,null,0,64);
        }
    }

    private static Waypoint pin(int x,int z) {return new Waypoint("Camp",DIM,x,z,-1);}

    private static int hit(List<Waypoint> pins,MapRaster.Camera view,double x,double y,int[] strip) {
        return BOOK.pinAt(pins,DIM,view,BOOK.x()+x,BOOK.y()+y,strip);
    }

    @Test void topFlagClothWinsOverAnotherFootAfterWaypointReload() throws IOException {
        var strip=sheet();
        assertEquals(256,BOOK.size());
        // The second pin at (112,100) paints opaque cloth at the first pin's foot (122,90).
        assertNotEquals(0,strip[4*64+32+13]>>>24);
        var pins=Waypoints.parse(Waypoints.format(List.of(pin(-6,-38),pin(-16,-28))),message->fail(message));
        assertEquals(1,hit(pins,PAGE,122,90,strip));
        // The adjacent transparent cutout exposes the underlying flag.
        assertEquals(0,strip[2*64+32+13]>>>24);
        assertEquals(0,hit(pins,PAGE,122,88,strip));
    }

    @Test void edgeClampingAndSeamUseTheFlagThatWasActuallyDrawn() throws IOException {
        var strip=sheet();
        // Last visible column. The flag shifts left to fit the page.
        assertNotEquals(0,strip[64+32+3]>>>24);
        assertEquals(0,hit(List.of(pin(127,0)),PAGE,243.5,115.5,strip));
        assertEquals(0,hit(List.of(pin(-1929,0)),page(true,2040,0,256),243.5,115.5,strip));
        assertEquals(-1,hit(List.of(pin(128,0)),PAGE,255,128,strip));
        assertEquals(-1,hit(List.of(pin(127,0)),PAGE,256,128,strip));
        assertEquals(-1,hit(List.of(new Waypoint("Other","minecraft:the_nether",127,0,-1)),PAGE,243,115,strip));
        assertEquals(0,hit(List.of(pin(127,0)),PAGE,254,128,null));
    }

    @Test void aPinOmittedUnderTheCompassCannotBeDeletedFromBesideIt() throws IOException {
        int x=BOOK.compassX()-BOOK.radius()-BOOK.x(),y=BOOK.compassY()-BOOK.y();
        var hidden=pin(x-128,y-128);
        var strip=sheet();
        assertEquals(-1,hit(List.of(hidden),PAGE,x-1,y,strip));
        assertEquals(-1,hit(List.of(hidden),PAGE,x,y,strip));
        assertEquals(0,hit(List.of(pin(x-134,y-128),hidden),PAGE,x-1,y,strip));
    }

    @Test void negativeIceChunkKeepsItsPlayerPinAndSightingAcrossPanZoomAndReopen(@TempDir Path dir) throws IOException {
        var strip=sheet();
        var sight=new WildlifeMap.Sighting("otter","",DIM,-2039,-2042);
        var sample=new AtlasSample(-128,-128,63,63,0,0,"minecraft:frozen_river",
                0,0,0,0,0,0,0,0,0,0,AtlasSample.RIVER|AtlasSample.SNOW);
        var points=List.of(new AtlasStore.Cell(sample,1));
        var scene=new MapRaster.Scene(points,List.of());
        var ice=Map.of(AtlasShores.key(sample),new AtlasShores.Mask(-1L,-1L));
        int size=BOOK.size();
        for(boolean wrap:new boolean[]{false,true}) {
            Path world=dir.resolve(wrap?"wrap":"bounded");
            var file=WaypointFile.local(dir,world,847,message->fail(message));
            var start=page(wrap,-2041.75,-2041.25,384);
            var target=MapInteraction.pick(size,start,127,126);
            file.points().add(pin((int)Math.floor(target[0]),(int)Math.floor(target[1])));
            assertTrue(file.save());
            var reopened=WaypointFile.local(dir,world,847,message->fail(message)).points();
            assertEquals(List.of(pin(-2044,-2045)),reopened);
            var camera=new MapCamera(start.surface());
            camera.setMode(MapCamera.Mode.REGION,false);
            camera.lookAt(sight.x()+.5,sight.z()+.5,false);
            camera.zoomTo(384,false);
            MapInteraction.drag(camera,12.5,9.5,size,1);
            for(int span:new int[]{64,128,256,384,512}) {
                camera.zoomTo(span,false);
                var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
                var pixels=AtlasInk.survey(size,c,scene,ice);
                var pin=reopened.getFirst();
                for(var p:new double[][]{{-2041.75,-2041.25},{sight.x()+.5,sight.z()+.5},{pin.x(),pin.z()}}) {
                    var shown=WrappedMap.screen(size,c,p[0],p[1]);
                    assertTrue(shown[3]>0);
                    assertArrayEquals(p,MapInteraction.pick(size,c,shown[0],shown[1]),1e-9);
                    assertTrue((pixels[(int)shown[1]*size+(int)shown[0]]&AtlasInk.FROZEN)!=0);
                }
                var foot=WrappedMap.screen(size,c,pin.x(),pin.z());
                assertEquals(0,hit(reopened,c,foot[0],foot[1],strip));
            }
        }
    }

    @Test void proximityCannotDeleteAnOccludedFlagAtTheTopOfThePage(@TempDir Path dir) throws IOException {
        var strip=sheet();
        for(int span:new int[]{128,256,512,1024}) {
            var view=page(false,0,0,span);
            var bottom=pin(0,-span/2);
            var top=pin(0,-span/2+span/32);
            var path=dir.resolve("edge"+span);
            var file=WaypointFile.local(dir,path,847,message->fail(message));
            file.points().addAll(List.of(bottom,top));
            // Both sprite tops clamp to zero. Row zero is paper, row four is cloth.
            assertEquals(0,strip[32+3]>>>24);
            assertEquals(1,hit(file.points(),view,128,4,strip));
            int index=hit(file.points(),view,128,0,strip);
            assertEquals(1,index);
            file.points().remove(index);
            assertTrue(file.save());
            var remaining=WaypointFile.local(dir,path,847,message->fail(message)).points();
            assertEquals(List.of(bottom),remaining);
            assertEquals(0,hit(remaining,view,128,4,strip));
            // The top pin can occlude the lower one even outside the 4% proximity radius.
            assertEquals(-1,hit(List.of(bottom,pin(0,-span/2+span*3/64)),view,128,0,strip));
        }
    }
}
