package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;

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

    @Test void wheelInputDuringDeliverySurvivesFirstPlayerCentering() {
        var camera=MapAtlasPages.openingCamera(initial(),field(65536,true));
        camera.zoom(2,1,true);
        double target=camera.targetSpan();
        assertTrue(target<camera.span());
        var confirmed=MapAtlasPages.adopt(camera,MapProjection.wrapped(65536));
        confirmed.lookAt(20382,-17039,false);
        assertEquals(target,confirmed.span());
        assertEquals(20382,confirmed.centerX(),1e-6);
        assertEquals(-17039,confirmed.centerZ(),1e-6);
        assertEquals(6,MapSurveyWindow.forCamera(confirmed).level());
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
