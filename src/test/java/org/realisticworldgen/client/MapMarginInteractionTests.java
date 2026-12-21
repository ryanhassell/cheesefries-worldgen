package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

import static org.junit.jupiter.api.Assertions.*;

class MapMarginInteractionTests {
    private static MapCamera flat(boolean wrap) {
        var c = new MapCamera(wrap ? MapProjection.wrapped(16384) : MapProjection.bounded(16384));
        c.lookAt(-3156.5, -2349.5, false);
        c.toggleView(false);
        return c;
    }

    private static MapRaster.Camera view(MapCamera c) {
        return MapRaster.Camera.of(c, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    @Test void boundedMarginsAreNotWaypointTargets() {
        var c = flat(false);
        var v = view(c);
        assertNull(MapInteraction.pick(1024, v, 48, 48));
        assertNull(MapInteraction.pick(1024, v, 0, 512));
        assertNull(MapInteraction.pick(1024, v, 512, 0));
        assertArrayEquals(new double[]{-3156.5, -2349.5}, MapInteraction.pick(1024, v, 512, 512), 1e-8);
        c.drag(-3000, -3000, 336, 1);
        v = view(c);
        assertNull(MapInteraction.pick(1024, v, 513, 511));
        assertNull(MapInteraction.pick(1024, v, 511, 513));
        assertArrayEquals(new double[]{8191,8191}, MapInteraction.pick(1024, v, 511.9375, 511.9375));
        var last = new MapInteraction.Center(8191, 8191);
        assertEquals(last, MapInteraction.center(v, c));
        assertEquals(last, MapInteraction.center(null, c));
        c.drag(3000, 3000, 336, 1);
        assertArrayEquals(new double[]{-8192,-8192}, MapInteraction.pick(1024, view(c), 512, 512));
    }

    @Test void zoomingIntoBlankSpaceKeepsTheValidAxisAnchored() {
        for (boolean ease : new boolean[]{true, false}) {
            for (double fx : new double[]{.05, .75}) for (double fy : new double[]{.05, .68}) {
                var c = flat(false);
                double x = fx < .1 ? .5 : fx, y = fy < .1 ? .5 : fy;
                var anchor = c.regionalWorld(x, y);
                MapInteraction.zoomAt(c, 4, 1, fx, fy, ease);
                for (int i = 0; i < 100; i++) {
                    c.update(1/60., ease);
                    assertArrayEquals(anchor, c.regionalWorld(x, y), 1e-7);
                }
                assertTrue(Math.abs(c.centerX()) + c.span() / 2 <= 8192);
                assertTrue(Math.abs(c.centerZ()) + c.span() / 2 <= 8192);
            }
        }
    }

    @Test void wrappedTerrainStillPicksAndZoomsAcrossBothSeams() {
        var c = flat(true);
        var raw = flat(true);
        var point = WrappedMap.pick(1024, view(c), 48, 48);
        assertArrayEquals(point, MapInteraction.pick(1024, view(c), 48, 48));
        MapInteraction.zoomAt(c, 4, 1, 48./1024, 48./1024, true);
        raw.zoomAt(4, 1, 48./1024, 48./1024, true);
        for (int i = 0; i < 80; i++) {
            c.update(1/60., true);
            raw.update(1/60., true);
            assertEquals(view(raw), view(c));
            assertArrayEquals(point, MapInteraction.pick(1024, view(c), 48, 48), 1e-7);
        }
    }

    @Test void boundedGlobeRimAndLastBlockAgree() {
        var c = new MapCamera(MapProjection.bounded(16384));
        c.lookAt(0, 8192, false);
        assertEquals(8191, MapInteraction.center(view(c), c).z());
        assertEquals(8191, (int)Math.floor(MapInteraction.pick(1024, view(c), 512, 512)[1]));
        assertNull(MapInteraction.pick(1024, view(c), 0, 0));
    }
}
