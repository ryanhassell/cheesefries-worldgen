package org.realisticworldgen.client;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class MapInteractionTests {
    // Evaluate the chart angle from the ray components without calling the
    // renderer. The smaller of the other two coordinates is the transverse axis.
    private static double chartAxis(double component, double a, double b, double radius) {
        double u = component / radius, v = Math.min(Math.abs(a), Math.abs(b)) / radius;
        double x = u * u, y = v * v;
        double base = -22 + 9*x + 13*x*x + y*(40 - 46*x + 6*x*x) + 2*y*y*(1-x);
        double angle = u + u*y*(base/100 + (Math.sqrt(2)-1.2)*Math.pow(1-x,25));
        // Expanded angular correction in ten-thousandths of the half-width.
        double outer = 6670 + x*(7455 + 1075*x - 14761*y) + y*(4253*y - 10834);
        angle += u*x*(1-x)*Math.pow(y,3)*(1-y)*outer/10000;
        return Math.tan(angle * Math.PI / 4);
    }

    @Test void centerPinsAndLabelsUseTheDrawnBlockDuringRotation() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        camera.lookAt(1200.5, -2349.5, false);
        assertEquals(new MapInteraction.Center(1200, -2350), MapInteraction.center(null, camera));
        double pitch = camera.pitch();
        var buttons = new byte[15];
        for (int direction : new int[] {1, -1}) for (int tick = 0; tick < 120; tick++) {
            var drawn = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
            var pick = WrappedMap.pick(1024, drawn, 512, 512);
            camera.gamepad(new float[] {direction * .61f, 0, 0, 0, -1, -1}, buttons, buttons, .05, 1);
            var pin = MapInteraction.center(drawn, camera);
            assertEquals((int)Math.floor(pick[0]), pin.x());
            assertEquals((int)Math.floor(pick[1]), pin.z());
            // A horizontal spin preserves display pitch. Latitude varies across the face.
            assertEquals(pitch, camera.pitch());
            var ray = MapCamera.viewDirection(drawn.yaw(), pitch);
            double radius = Math.max(Math.abs(ray.x()), Math.max(Math.abs(ray.y()), Math.abs(ray.z())));
            double x = chartAxis(ray.x(), ray.y(), ray.z(), radius);
            double y = chartAxis(ray.y(), ray.z(), ray.x(), radius);
            double z = chartAxis(ray.z(), ray.x(), ray.y(), radius);
            assertEquals(Math.atan2(x, z) * drawn.side() / (2 * Math.PI), pick[0], 1e-8);
            assertEquals(-Math.atan2(y, Math.hypot(x, z)) * drawn.side() / Math.PI, pick[1], 1e-8);
            assertNotEquals((int)Math.floor(camera.centerX()), pin.x());
        }
    }

    @Test void foldedChartPickAndFlatViewKeepTheCorrectedLatitude() {
        // At the shared ray (1, 1/2, 1) both adjacent faces give the same latitude.
        int side = 16384;
        double latitude = Math.atan(chartAxis(.5, 1, 1, 1) / Math.sqrt(2));
        for (var surface : List.of(MapProjection.bounded(side), MapProjection.wrapped(side))) {
            var camera = new MapCamera(surface);
            MapInteraction.turn(camera, -Math.PI / 4, Math.atan(.5 / Math.sqrt(2)));
            for (int step = 0; step < 3; step++) {
                var view = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
                var pick = MapInteraction.pick(512, view, 256, 256);
                assertNotNull(pick);
                assertEquals(side / 8., pick[0], 1e-8);
                assertEquals(-latitude * side / Math.PI, pick[1], 1e-8);
                camera.toggleView(false);
            }
        }
    }

    @Test void regionalCenterUsesTheVisiblePreviewAcrossTheSeam() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        camera.setMode(MapCamera.Mode.REGION, false);
        camera.lookAt(-8191.5, -1.5, false);
        var drawn = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        camera.lookAt(8191.5, .5, false);
        assertEquals(new MapInteraction.Center(-8192, -2), MapInteraction.center(drawn, camera));
        assertEquals(new MapInteraction.Center(8191, 0), MapInteraction.center(null, camera));
    }

    @Test void centreTracksThePointerAtDifferentGuiScalesAndZooms() {
        for (int size : new int[] {196, 336, 768}) {
            for (double zoom : new double[] {.65, 1, 2}) {
                MapCamera camera = new MapCamera(MapProjection.bounded(16384));
                camera.zoomTo(MapCamera.SPAN_AT_UNIT_ZOOM * camera.side() / zoom, false);
                MapInteraction.drag(camera, 1, 0, size, 1);
                var frame = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 0);
                assertEquals(size * .5 + 1, MapRaster.screen(size, frame, 0, 0, 63)[0], .005);
                double yaw = camera.yaw();
                MapInteraction.drag(camera, size * .5, size * .125, size, .8);
                assertEquals(.4 / (MapCamera.GLOBE_SCALE * zoom), camera.yaw() - yaw, 1e-9);
                assertEquals(.1 / (MapCamera.GLOBE_SCALE * zoom), camera.pitch(), 1e-9);
            }
        }
    }

    @Test void regionalMotionRemainsAFractionOfTheVisibleSpan() {
        MapCamera camera = new MapCamera(MapProjection.bounded(16384));
        camera.setMode(MapCamera.Mode.REGION, false);
        camera.zoomTo(1024, false);
        MapInteraction.drag(camera, 84, -42, 336, 3);
        assertEquals(-256, camera.centerX(), 1e-9);
        assertEquals(128, camera.centerZ(), 1e-9);
    }

    private static AtlasStore.Cell cell(int x, int z, long count) {
        return new AtlasStore.Cell(new AtlasSample(x, z, 63, 63, 0, 0, "minecraft:plains",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), count);
    }

    @Test void sparseCellsAreSortedByFootprintEvenWhenRepresentativeChunksAreNot() {
        var left = cell(-3, -1, 16);
        var right = cell(4, -4, 2);
        var bottom = cell(6, 3, 16);
        var points = List.of(left, right, bottom);
        assertSame(left.sample(), MapInteraction.sample(points, 16384, 2, -.01, -.01));
        assertNull(MapInteraction.sample(points, 16384, 2, 0, -.01));
        assertSame(right.sample(), MapInteraction.sample(points, 16384, 2, 64, -64));
        assertNull(MapInteraction.sample(points, 16384, 2, 80, -64));
        assertSame(bottom.sample(), MapInteraction.sample(points, 16384, 2, 64, 0));
        assertNull(MapInteraction.sample(List.of(), 16384, 2, 64, 0));
        var whole = cell(0, 0, 1L << 32);
        assertSame(whole.sample(), MapInteraction.sample(List.of(whole), 1048576, 16, -1, 2));
    }

    @Test void fullAtlasHoverAndMissHaveLogarithmicCost() {
        var rowMajor = new ArrayList<AtlasStore.Cell>();
        for (int z = -32; z < 32; z++)
            for (int x = -32; x < 32; x++) rowMajor.add(cell(x, z, 1));
        var points = new AbstractList<AtlasStore.Cell>() {
            int reads;
            public int size() { return rowMajor.size(); }
            public AtlasStore.Cell get(int i) { reads++; return rowMajor.get(i); }
        };
        for (var cell : rowMajor) {
            points.reads = 0;
            var s = cell.sample();
            assertSame(s, MapInteraction.sample(points, 16384, 0, s.chunkX() * 16, s.chunkZ() * 16));
            assertTrue(points.reads <= 13);
        }
        points.reads = 0;
        assertNull(MapInteraction.sample(points, 16384, 0, 512, 512));
        assertTrue(points.reads <= 13);
    }
}
