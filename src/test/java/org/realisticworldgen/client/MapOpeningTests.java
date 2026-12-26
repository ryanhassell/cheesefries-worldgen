package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.fabric.AtlasPackets;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapOpeningTests {
    private static SeasonWindow field(int side,boolean wraps) {
        // Opening must never sample climate cells to infer terrain.
        return new SeasonWindow(side,256,wraps,0,0,1,1,0,new SeasonLocal.Cell[1]);
    }

    private static MapCamera initial() {return new MapCamera(MapProjection.bounded(16384));}

    @Test void firstSurveyAlreadyCoversThePlanet() {
        for(int side:new int[]{16384,65536,262144,1048576}) for(boolean wraps:new boolean[]{false,true}) {
            var camera=MapAtlasPages.openingCamera(initial(),field(side,wraps));
            var window=MapSurveyWindow.forCamera(camera);
            assertEquals(side,64*(16<<window.level()));
            assertEquals(wraps,camera.surface().wrapsX());
            assertEquals(0,window.x());
            assertEquals(0,window.z());
            assertSame(camera,MapAtlasPages.adopt(camera,wraps?MapProjection.wrapped(side):MapProjection.bounded(side)));
            assertEquals(window,MapSurveyWindow.forCamera(camera));
        }
    }

    @Test void heldDragAndCoastSurviveFirstSurveyWithoutRegrabbing() {
        for(boolean released:new boolean[]{false,true}) {
            var pages=new MapAtlasPages();
            var camera=initial();
            String dimension="minecraft:overworld";
            assertTrue(pages.focusGlobeOnce(camera,dimension,0,0));
            pages.begin(null);
            var spin=new GlobeSpin();
            spin.grab(camera,null,0);
            spin.drag(camera,54,0,400,1,50_000_000L);
            if(released) spin.release(50_000_000L,true);

            var reply=pages.finish(null,new AtlasPackets.View(12,dimension,16384,0,63,4,false,false,
                    0,0,0,0,0,false,List.of(),0,true,List.of()));
            var confirmed=MapAtlasPages.adopt(camera,MapProjection.bounded(reply.side()));
            // Model the cancellation performed by rebuildWidgets -> init, without a Minecraft screen.
            MapAtlasPages.refreshGlobeControls(camera,confirmed,false,reply.topology(),spin::cancel);
            assertFalse(pages.focusGlobeOnce(confirmed,reply.dimension(),0,0));
            assertEquals(.5,confirmed.yaw(),1e-9);
            if(!released) {
                assertTrue(spin.held());
                spin.drag(confirmed,54,0,400,1,100_000_000L);
                assertEquals(1,confirmed.yaw(),1e-9);
                spin.release(100_000_000L,true);
            }
            assertTrue(spin.spinning());
            double yaw=confirmed.yaw();
            spin.advance(confirmed,125_000_000L,true);
            assertTrue(confirmed.yaw()>yaw);
        }
    }

    @Test void rebuildOnlyForChangedGeometryOrDisplayedFaceLabels() {
        var camera=initial();
        var wrapped=MapAtlasPages.adopt(camera,MapProjection.wrapped(16384));
        int[] calls={0};
        Runnable rebuild=()->calls[0]++;
        MapAtlasPages.refreshGlobeControls(camera,camera,true,2,rebuild);
        MapAtlasPages.refreshGlobeControls(wrapped,wrapped,false,1,rebuild);
        assertEquals(0,calls[0]);
        MapAtlasPages.refreshGlobeControls(camera,camera,false,2,rebuild);
        MapAtlasPages.refreshGlobeControls(camera,camera,true,0,rebuild);
        MapAtlasPages.refreshGlobeControls(camera,wrapped,false,1,rebuild);
        assertEquals(3,calls[0]);
    }

    @Test void matchingFirstSurveyLeavesTheTurnAndUnfinishedZoomAlone() {
        var pages=new MapAtlasPages();
        var camera=MapAtlasPages.openingCamera(initial(),field(16384,false));
        pages.focusGlobeOnce(camera,"minecraft:overworld",0,0);
        MapInteraction.drag(camera,108,0,400,1);
        camera.zoom(2,1,true);
        camera.update(.02,true);
        double x=camera.centerX(),yaw=camera.yaw(),span=camera.span(),target=camera.targetSpan();
        // One radian turns past the fold onto the west face. The centre ray
        // is cot(1) face half-widths from its midpoint, towards the origin.
        assertEquals(1,yaw,1e-12);
        assertEquals(-camera.side()/4.0+camera.side()/(8*Math.tan(1)),x,1e-8);
        assertEquals(-2781,Math.floor(x));
        assertEquals(0,camera.centerZ(),1e-9);
        assertTrue(target<span);

        var confirmed=MapAtlasPages.adopt(camera,MapProjection.bounded(16384));
        pages.focusGlobeOnce(confirmed,"minecraft:overworld",0,0);
        assertEquals(yaw,confirmed.yaw());
        assertEquals(x,confirmed.centerX());
        assertEquals(span,confirmed.span());
        assertEquals(target,confirmed.targetSpan());
        confirmed.update(.02,true);
        assertTrue(confirmed.span()<span&&confirmed.span()>target);
    }

    @Test void openingAndCorrectedOrChangedWorldsFocusButRefreshLeavesExplicitRecenterAlone() {
        var pages=new MapAtlasPages();
        var camera=initial();
        pages.focusGlobeOnce(camera,"first",512,-1024);
        assertEquals(512,camera.centerX(),1e-6);
        assertEquals(-1024,camera.centerZ(),1e-6);
        camera.lookAt(-400,500,false);
        pages.focusGlobeOnce(camera,"first",512,-1024);
        assertEquals(-400,camera.centerX(),1e-6);
        assertTrue(pages.focusGlobeOnce(camera,"second",1200,600));
        assertEquals(1200,camera.centerX(),1e-6);
        var corrected=MapAtlasPages.adopt(camera,MapProjection.wrapped(65536));
        pages.focusGlobeOnce(corrected,"second",20382,-17039);
        assertEquals(20382,corrected.centerX(),1e-6);
        assertEquals(-17039,corrected.centerZ(),1e-6);
    }

    @Test void wheelInputDuringDeliverySurvivesFirstPlayerCentering() {
        var camera=MapAtlasPages.openingCamera(initial(),field(65536,true));
        camera.zoom(2,1,true);
        double target=camera.targetSpan();
        assertTrue(target<camera.span());
        var confirmed=MapAtlasPages.adopt(camera,MapProjection.wrapped(65536));
        // No player was available during init. The survey supplies the first chance to focus.
        new MapAtlasPages().focusGlobeOnce(confirmed,"minecraft:overworld",20382,-17039);
        assertEquals(target,confirmed.span());
        assertEquals(20382,confirmed.centerX(),1e-6);
        assertEquals(-17039,confirmed.centerZ(),1e-6);
        assertEquals(6,MapSurveyWindow.forCamera(confirmed).level());
    }

    @Test void loadingPocketKeepsADistantCornerAndTheDragBeforeItsFirstSurvey() {
        String dimension="minecraft:overworld";
        for(int side:new int[]{16384,65536,262144,1048576}) for(int sign:new int[]{-1,1}) {
            var camera=MapAtlasPages.openingCamera(initial(),null,new MapAtlasReopen(),dimension);
            double x=sign*(side*.5-7.75),z=sign*(side*.5-9.25);
            camera.setMode(MapCamera.Mode.REGION,false);
            camera.lookAt(x,z,false);
            camera.zoomTo(384,false);
            var request=MapSurveyWindow.forCamera(camera);
            assertEquals(0,request.level());
            assertEquals((int)Math.floor(x),request.x());
            assertEquals((int)Math.floor(z),request.z());
            camera.drag(12,-16,384,1);
            camera.zoomTo(256,false);
            for(boolean wrap:new boolean[]{false,true}) {
                var surface=wrap?MapProjection.wrapped(side):MapProjection.bounded(side);
                var confirmed=MapAtlasPages.adopt(camera,surface);
                confirmed.setMode(MapCamera.Mode.REGION,false);
                confirmed.lookAt(camera.centerX(),camera.centerZ(),false);
                confirmed.zoomTo(camera.targetSpan(),false);
                var expected=new MapCamera(surface);
                expected.setMode(MapCamera.Mode.REGION,false);
                expected.lookAt(x-12,z+16,false);
                assertEquals(expected.centerX(),confirmed.centerX());
                assertEquals(expected.centerZ(),confirmed.centerZ());
                assertEquals(256,confirmed.span());
                var next=MapSurveyWindow.forCamera(confirmed).retain(confirmed,request);
                assertEquals(request.key(true,dimension,side,wrap),next.key(true,dimension,side,wrap));
            }
        }
    }

    @Test void onlySameDimensionReopensCanReuseTheConfirmedGeometryBeforeSeasons() {
        String dimension="minecraft:overworld";
        var slot=new MapAtlasReopen();
        var point=new org.realisticworldgen.atlas.AtlasStore.Cell(new org.realisticworldgen.atlas.AtlasSample(
                -2048,2047,64,54,0,0,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,0),1);
        var prior=new AtlasPackets.View(1,dimension,65536,1,63,0,false,false,513,
                -32760,32760,0,0,false,List.of(),4,true,java.util.Collections.nCopies(513,point));
        slot.prepare(prior,Runnable::run);
        var opened=MapAtlasPages.openingCamera(initial(),null,slot,dimension);
        assertEquals(MapProjection.wrapped(65536),opened.surface());
        assertNull(slot.surface("minecraft:the_nether"));
        assertEquals(MapProjection.bounded(16384),
                MapAtlasPages.openingCamera(initial(),field(16384,false),slot,dimension).surface());
        slot.clear();
        assertNull(slot.surface(dimension));
    }

    @Test void noFieldOrStaleGeometryCannotOverrideServer() {
        var fallback=initial();
        assertSame(fallback,MapAtlasPages.openingCamera(fallback,null));
        assertSame(fallback,MapAtlasPages.openingCamera(fallback,field(65537,true)));
        var stale=MapAtlasPages.openingCamera(fallback,field(262144,true));
        var actual=MapAtlasPages.adopt(stale,MapProjection.bounded(65536));
        assertEquals(MapProjection.bounded(65536),actual.surface());
        assertEquals(6,MapSurveyWindow.forCamera(actual).level());
        assertEquals(MapProjection.wrapped(65536),MapAtlasPages.adopt(actual,MapProjection.wrapped(65536)).surface());
    }
}
