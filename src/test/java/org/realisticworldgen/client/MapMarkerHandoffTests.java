package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtlasPackets.PlayerMarker;
import org.realisticworldgen.fabric.AtlasPackets.View;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapMarkerHandoffTests {
    // On the equiangular faces these straddle the fold at -2048. Keep the old
    // 336-pixel label position and more than 62 pixels of visible movement.
    private static final PlayerMarker OLD = new PlayerMarker("Alex", -3029, 128);
    private static final PlayerMarker MOVED = new PlayerMarker("Alex", -1024, 128);

    private static View page(int token, boolean shared, PlayerMarker... players) {
        return new View(token, "minecraft:overworld", 16384, 0, 63, 4, false, shared, 8,
                100, 30, 0, 0, false, List.of(players), 0, true, List.of());
    }

    private static MapFramePolicy.Source frame(View atlas, MapCamera camera) {
        return new MapFramePolicy.Source(atlas, MapRaster.Camera.of(camera, 63,
                MapRaster.Layer.RELIEF, MapStyle.defaults(), 4), 0);
    }

    @Test void movingPlayerKeepsItsNameOnTheUploadedPinUntilTheNewFaceArrives() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        camera.lookAt(-2190.884, 0, false);
        var old = page(1, false, OLD);
        var displayed = frame(old, camera);
        var next = MapAtlasPages.raster(old, page(2, false, MOVED));
        var pins = MapAtlasPages.displayedMarkers(displayed, next);
        assertSame(old, pins);
        assertTrue(MapAtlasPages.stillTracked(pins, next, OLD));
        var anchor = pins.others().getFirst();
        var current = WrappedMap.screen(1024, displayed.camera(), anchor.x(), anchor.z());
        var premature = WrappedMap.screen(1024, displayed.camera(), MOVED.x(), MOVED.z());
        assertTrue(current[3] > 0 && premature[3] > 0);
        assertEquals(140.66, current[0] * 336 / 1024, .01);
        assertTrue(Math.abs(premature[0] - current[0]) * 336 / 1024 > 62);
        int face = camera.viewFace();
        camera.lookAt(-1905.116, 0, false);
        assertNotEquals(face, camera.viewFace());
        assertSame(MOVED, MapAtlasPages.displayedMarkers(frame(next, camera), next).others().getFirst());
    }

    @Test void firstAppearanceWaitsForInkButRevocationIsImmediate() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        var empty = page(1, false);
        var live = page(2, false, OLD);
        assertNull(MapAtlasPages.displayedMarkers(null, live));
        assertTrue(MapAtlasPages.displayedMarkers(frame(empty, camera), live).others().isEmpty());
        assertTrue(MapAtlasPages.stillTracked(live, live, OLD));
        assertFalse(MapAtlasPages.stillTracked(live, empty, OLD));
        var replacement = page(3, false, new PlayerMarker("Blair", OLD.x(), OLD.z()));
        assertFalse(MapAtlasPages.stillTracked(live, replacement, OLD));
        assertNull(MapAtlasPages.displayedMarkers(frame(live, camera), page(4, true, OLD)));
        assertNull(MapAtlasPages.displayedMarkers(frame(live, camera), null));
    }
}
