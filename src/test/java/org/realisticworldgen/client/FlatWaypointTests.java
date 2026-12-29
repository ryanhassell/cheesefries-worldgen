package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapIcons;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.atlas.Waypoints;
import org.realisticworldgen.atlas.Waypoints.Waypoint;

import static org.junit.jupiter.api.Assertions.*;

class FlatWaypointTests {
    private static final int SIZE=512;
    private static final String DIM="minecraft:overworld";
    private static final int RED=0xffe61631, TEAL=0xff00c7af;
    private static final MapProjection.Surface FLAT=MapProjection.bounded(4096);

    private static MapRaster.Camera page(MapProjection.Surface surface,int x,int z,int span) {
        var map=new MapCamera(surface);
        map.setMode(MapCamera.Mode.REGION,false);
        map.lookAt(x,z,false);
        map.zoomTo(span,false);
        return MapRaster.Camera.of(map,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    private static int[] paint(MapRaster.Camera camera,List<Waypoint> pins) {
        var markers=pins.stream().filter(p->DIM.equals(p.dimension())).map(p->
                new MapRaster.Marker(p.x(),p.z(),p.color(),MapRaster.Marker.Shape.WAYPOINT,0)).toList();
        return WrappedMap.render(SIZE,camera,new MapRaster.Scene(List.of(),markers));
    }

    @Test void deleteOnClothAtNegativeCoordinatesSurvivesMigrationAndReopen(@TempDir Path dir) throws IOException {
        var save=dir.resolve("level");
        var legacy=dir.resolve(Waypoints.worldKey("singleplayer:"+save.toAbsolutePath().normalize())+".txt");
        var first=new Waypoint("Inlet",DIM,-128,-128,RED);
        var second=new Waypoint("Dock",DIM,-128,-113,TEAL);
        var other=new Waypoint("Gate","minecraft:the_nether",-128,-113,RED);
        var original=Waypoints.format(List.of(first,second,other));
        Files.write(legacy,original);
        var file=WaypointFile.local(dir,save,847,message->fail(message));
        var camera=page(FLAT,0,0,SIZE);
        assertEquals(MapIcons.tone('b',TEAL),paint(camera,file.points())[128*SIZE+128]);
        int index=WrappedMap.nearestAt(file.points(),DIM,camera,SIZE,128.5,128.5);
        assertEquals(second,file.points().remove(index));
        assertTrue(file.save());
        WaypointFile.clearParsed();
        assertEquals(List.of(first,other),WaypointFile.local(dir,save,847,message->fail(message)).points());
        assertEquals(original,Files.readAllLines(legacy));
    }

    @Test void seamAndTurnedDownBannersFollowThePaintedPixel() {
        var wrap=page(MapProjection.wrapped(4096),2040,2040,SIZE);
        var pins=List.of(new Waypoint("West",DIM,-1928,2040,RED),new Waypoint("East",DIM,2168,-2041,TEAL));
        assertEquals(MapIcons.tone('b',TEAL),paint(wrap,pins)[256*SIZE+384]);
        assertEquals(1,WrappedMap.nearestAt(pins,DIM,wrap,SIZE,384.5,256.5));
        var flat=page(FLAT,0,0,SIZE);
        var top=List.of(new Waypoint("Road",DIM,-128,-244,RED),new Waypoint("Rim",DIM,-128,-256,TEAL));
        assertEquals(MapIcons.tone('b',TEAL),paint(flat,top)[12*SIZE+128]);
        assertEquals(1,WrappedMap.nearestAt(top,DIM,flat,SIZE,128.5,12.5));
    }

    @Test void proximitySkipsCompletelyObscuredFlagsButStillWorksNearAnExposedFoot() {
        var camera=page(FLAT,0,0,2048);
        var pins=List.of(new Waypoint("Inside",DIM,0,0,RED),new Waypoint("Outside",DIM,1,0,TEAL));
        assertArrayEquals(paint(camera,pins.subList(1,2)),paint(camera,pins));
        assertEquals(1,WrappedMap.nearestAt(pins,DIM,camera,SIZE,256,258));
        assertEquals(0,WrappedMap.nearestAt(pins.subList(0,1),DIM,camera,SIZE,256,258));
        assertEquals(-1,WrappedMap.nearestAt(pins,DIM,camera,SIZE,256,288));
    }

    @Test void zoomMovesTheClothAndPanCannotDeleteInAnUnpaintedStrip() {
        var bitmap=page(FLAT,0,0,SIZE);
        var zoom=page(FLAT,0,0,384);
        var pins=List.of(new Waypoint("Behind",DIM,0,0,RED),new Waypoint("Front",DIM,0,21,TEAL));
        assertEquals(MapIcons.tone('b',TEAL),paint(bitmap,pins)[256*SIZE+256]);
        assertEquals(1,WrappedMap.paintedAt(pins,DIM,bitmap,zoom,SIZE,256.5,256.5,null));
        var pan=page(FLAT,32,0,SIZE);
        var edge=List.of(new Waypoint("Bay",DIM,260,0,TEAL));
        assertArrayEquals(paint(bitmap,List.of()),paint(bitmap,edge));
        assertEquals(-1,WrappedMap.paintedAt(edge,DIM,bitmap,pan,SIZE,484,248,null));
        assertEquals(0,WrappedMap.paintedAt(edge,DIM,pan,pan,SIZE,484,248,null));
    }
}
