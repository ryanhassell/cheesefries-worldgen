package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.atlas.Waypoints.Waypoint;
import org.realisticworldgen.fabric.AtlasProspects;

import static org.junit.jupiter.api.Assertions.*;

class AtlasSealPinTests {
    private static final String DIM="minecraft:overworld";
    private static final AtlasBook BOOK=AtlasBook.fit(560,310);

    private static int[] sheet(String name) throws IOException {
        try(var in=AtlasSealPinTests.class.getResourceAsStream(
                "/assets/realistic_worldgen/textures/gui/atlas_"+name+".png")) {
            assertNotNull(in);
            var image=ImageIO.read(in);
            return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
        }
    }

    private static MapRaster.Camera page(boolean wrap,double x,double z,int span) {
        var camera=new MapCamera(wrap?MapProjection.wrapped(4096):MapProjection.bounded(4096));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(x,z,false);
        camera.zoomTo(span,false);
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    @Test void focusedChartCannotDeleteTheFlagBeneathIt(@TempDir Path root) throws IOException {
        var flags=sheet("wayfinders");
        var seals=sheet("oreseals");
        var minerals=new AtlasMinerals();
        minerals.bind(List.of(new AtlasProspects.Mark("copper",-2047,0)));
        var cam=page(true,-2046.5,.5,384);
        var chart=minerals.nextChart(DIM,false);
        assertNotNull(chart);
        assertEquals(chart,minerals.selectedChart(cam,DIM));
        var seat=AtlasMinerals.seat(BOOK,WrappedMap.screen(BOOK.size(),cam,chart.x()+.5,chart.z()+.5));
        assertNotNull(seat);
        var camp=new Waypoint("Camp",DIM,2043,-9,-1);
        var file=WaypointFile.local(root,root.resolve("flags"),847,message->fail(message));
        file.points().add(camp);
        assertTrue(file.save());
        var point=WrappedMap.screen(BOOK.size(),cam,camp.x(),camp.z());
        int x=BOOK.x()+(int)point[0],y=BOOK.y()+(int)point[1];
        int mx=BOOK.markerLeft(x,true)+7,my=BOOK.markerTop(y,true)+4;
        assertEquals(0,BOOK.pinAt(file.points(),DIM,cam,mx,my,flags));
        for(boolean hot:new boolean[]{false,true}) {
            minerals.clearFrame();
            minerals.stamp(seat.x(),seat.y(),AtlasMinerals.seal(chart.ore()),true,hot);
            var cover=minerals.cover(seals);
            assertTrue(cover.covers(mx,my));
            int hit=BOOK.pinAt(file.points(),DIM,cam,mx,my,flags,cover);
            assertEquals(-1,hit);
            // Blank paper below the stamp still falls inside the hidden flag's grab radius.
            assertFalse(cover.covers(x,y+9));
            assertEquals(0,BOOK.pinAt(file.points(),DIM,cam,x,y+9,flags));
            assertEquals(-1,BOOK.pinAt(file.points(),DIM,cam,x,y+9,flags,cover));
        }
        minerals.mode=AtlasMinerals.Mode.OFF;
        minerals.pending(null,null,cam,BOOK,DIM);
        assertNull(minerals.cover(seals));
        var saved=WaypointFile.local(root,root.resolve("flags"),847,message->fail(message)).points();
        assertEquals(List.of(camp),saved);
        assertEquals(0,BOOK.pinAt(saved,DIM,cam,mx,my,flags,minerals.cover(seals)));
    }

    @Test void chartLineAtEitherMarginProtectsTheFlagBelowTheLiftedSeal() throws IOException {
        var flags=sheet("wayfinders");
        var seals=sheet("oreseals");
        var minerals=new AtlasMinerals();
        minerals.bind(List.of(new AtlasProspects.Mark("copper",256,-256)));
        var chart=minerals.nextChart(DIM,false);
        for(boolean right:new boolean[]{false,true}) {
            var cam=page(false,right?131:382,-256,256);
            var point=WrappedMap.screen(BOOK.size(),cam,chart.x()+.5,chart.z()+.5);
            var seat=AtlasMinerals.seat(BOOK,point);
            int anchor=BOOK.x()+(int)point[0],row=BOOK.y()+(int)point[1];
            var pins=List.of(new Waypoint("Camp",DIM,right?246:257,-246,-1));
            int click=BOOK.x()+(right?247:7);
            minerals.clearFrame();
            var stamp=minerals.stamp(seat.x(),seat.y(),AtlasMinerals.seal(chart.ore()),true,true,anchor,row);
            assertEquals(stamp.top()+24,row);
            var cover=minerals.cover(seals);
            assertEquals(0,BOOK.pinAt(pins,DIM,cam,click,row,flags));
            assertEquals(-1,BOOK.pinAt(pins,DIM,cam,click,row,flags,cover));
            for(int x=BOOK.x();x<BOOK.x()+BOOK.size();x++)
                assertEquals(x>=Math.min(anchor,seat.x())&&x<=Math.max(anchor,seat.x()),cover.covers(x,row));
            assertEquals(0,BOOK.pinAt(pins,DIM,cam,click,row+1,flags,cover));
            minerals.clearFrame();
            // Heading avoidance moves a seal without drawing a line back to the player.
            minerals.stamp(seat.x(),seat.y(),AtlasMinerals.seal(chart.ore()),true,true,seat.x(),row);
            assertEquals(0,BOOK.pinAt(pins,DIM,cam,click,row,flags,minerals.cover(seals)));
        }
        minerals.bind(List.of());
        assertNull(minerals.cover(seals));
    }

    @Test void raisedSealLeavesExposedClothClickableAndOnlyChartsOwnTheX() throws IOException {
        var cam=page(false,0,0,256);
        var flags=sheet("wayfinders");
        var seals=sheet("oreseals");
        var minerals=new AtlasMinerals();
        var pins=List.of(new Waypoint("Flag",DIM,-15,-3,-1));
        int x=BOOK.x()+128,y=BOOK.y()+128;
        for(String ore:List.of("iron","copper","gold")) {
            minerals.clearFrame();
            var stamp=minerals.stamp(x,y,AtlasMinerals.seal(ore),true,true);
            assertEquals(y-13,stamp.top());
            var cover=minerals.cover(seals);
            assertTrue(cover.covers(x,y-13));
            assertFalse(cover.covers(x,y+11));
            // Cloth pixel (7,4) under the transparent upper-left corner of the seal.
            assertFalse(cover.covers(x-11,y-13));
            assertEquals(0,BOOK.pinAt(pins,DIM,cam,x-11,y-13,flags,cover));
            assertTrue(cover.covers(x+9,y+8));
            minerals.clearFrame();
            minerals.stamp(x,y,AtlasMinerals.seal(ore),false,true);
            assertFalse(minerals.cover(seals).covers(x+9,y+8));
            minerals.bind(List.of());
            assertNull(minerals.cover(seals));
        }
    }

    @Test void onlyTheExposedNeighbourCanBeRemovedOnBlankPaper(@TempDir Path root) throws IOException {
        var cam=page(false,.5,.5,256);
        var flags=sheet("wayfinders");
        var minerals=new AtlasMinerals();
        int x=BOOK.x()+128,y=BOOK.y()+128;
        minerals.stamp(x,y-11,AtlasMinerals.seal("iron"),true,false);
        var cover=minerals.cover(sheet("oreseals"));
        var visible=new Waypoint("Trail",DIM,-13,2,-1);
        var hidden=new Waypoint("Camp",DIM,-4,-6,-1);
        var file=WaypointFile.local(root,root.resolve("flags"),847,message->fail(message));
        file.points().addAll(List.of(visible,hidden));
        assertTrue(file.save());
        int mx=x-4,my=y+2;
        assertFalse(cover.covers(mx,my));
        assertEquals(1,BOOK.pinAt(file.points(),DIM,cam,mx,my,flags));
        int hit=BOOK.pinAt(file.points(),DIM,cam,mx,my,flags,cover);
        assertEquals(0,hit);
        assertEquals(visible,file.points().remove(hit));
        assertTrue(file.save());
        var saved=WaypointFile.local(root,root.resolve("flags"),847,message->fail(message)).points();
        assertEquals(List.of(hidden),saved);
        assertEquals(-1,BOOK.pinAt(saved,DIM,cam,mx,my,flags,cover));
    }
}
