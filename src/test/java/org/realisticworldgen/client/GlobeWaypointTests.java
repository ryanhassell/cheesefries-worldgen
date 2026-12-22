package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class GlobeWaypointTests {
    private static final String DIM = "test:map";

    private static MapRaster.Camera pose(boolean wrapped, double x, double z) {
        var camera = new MapCamera(wrapped ? MapProjection.wrapped(16384) : MapProjection.bounded(16384));
        camera.lookAt(x, z, false);
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    private static Waypoints.Waypoint pin(int x, int z) {
        return new Waypoints.Waypoint("Camp", DIM, x, z, -1);
    }

    @Test void stormAtTheMeridianOrPoleSelectsTheVisuallyClosestPin() {
        for (boolean wrap : new boolean[]{false, true}) for (int sign : new int[]{-1, 1}) {
            for (int size : new int[]{256, 512, 1024}) {
                checkNearest(wrap, size, sign * 8184, 0, pin(-sign * 8184, 0), pin(sign * 7952, 0));
                checkNearest(wrap, size, 0, sign * 8144, pin(1024, sign * 8144), pin(0, sign * 7968));
            }
        }
    }

    private void checkNearest(boolean wrap, int size, int x, int z, Waypoints.Waypoint close, Waypoints.Waypoint other) {
        var cam = pose(wrap, x, z);
        var storm = PlanetWeatherGlyphs.project(cam, size, x, z, cam.sea());
        assertEquals(1, storm[3]);
        var anchor = WrappedMap.screen(size, cam, close.x(), close.z());
        assertEquals(1, anchor[3]);
        assertTrue(Math.hypot(anchor[0] - storm[0], anchor[1] - storm[1]) < size * .003);
        var hidden = new Waypoints.Waypoint("Elsewhere", "test:other", x, z, -1);
        var pins = List.of(other, close, hidden);
        assertEquals(1, WrappedMap.nearestAt(pins, DIM, cam, size, storm[0], storm[1]));
    }

    @Test void hiddenCubeFaceAndEmptySpaceCannotRemoveAPin() {
        var front = pose(true, 0, 0);
        for (int sign : new int[]{-1, 1}) {
            var hidden = pin(sign * 2180, 0);
            assertEquals(0, WrappedMap.screen(1024, front, hidden.x(), 0)[3]);
            var mark = PlanetWeatherGlyphs.project(front, 1024, sign * 2016, 0, front.sea());
            assertEquals(1, mark[3]);
            assertNotNull(WrappedMap.pick(1024, front, mark[0], mark[1]));
            assertEquals(-1, WrappedMap.nearestAt(List.of(hidden), DIM, front, 1024, mark[0], mark[1]));
            assertEquals(-1, WrappedMap.nearestAt(List.of(pin(sign * 2016, 0)), DIM, front,
                    1024, 512 + sign * 282, 512));
        }
    }

    // A ridge just before the east fold extends beyond the old cube outline.
    // It also hides terrain that the front-face test by itself would accept.
    private static GlobeChart ridge(boolean wrap) {
        int n = 384;
        byte[] land = new byte[n * n];
        short[] heights = new short[n * n];
        for (int z = 186; z <= 197; z++) for (int x = 233; x <= 238; x++) {
            land[z * n + x] = 6;
            heights[z * n + x] = 383;
        }
        return new GlobeChart(16384, 63, wrap, n, land, heights, List.of());
    }

    @Test void raisedRimUsesTheSamePointForBannerLabelClickAndDeletion() {
        int size = 512;
        var cam = pose(true, 0, 0);
        var chart = ridge(true);
        // The raised terrace at 1920 projects beyond the bare cube. The old
        // 1968 anchor now falls behind its lip under the equiangular projection.
        var flag = pin(1920 + cam.side(), 0); // an old save with the adjacent copy
        var p = WrappedMap.screen(size, cam, flag.x(), flag.z(), chart);
        assertEquals(1, p[3]);
        assertEquals(397.264, p[0], 1e-6);
        assertNull(MapInteraction.pick(size, cam, p[0], p[1]));
        assertArrayEquals(new double[]{1920, 0}, MapInteraction.pick(size, cam, p[0], p[1], chart), 1e-6);
        assertEquals(0, WrappedMap.nearestAt(List.of(flag), DIM, cam, size, p[0], p[1], chart));
        assertEquals(-1, WrappedMap.nearestAt(List.of(flag), "test:other", cam, size, p[0], p[1], chart));
        var marker = new MapRaster.Marker(flag.x(), flag.z(), flag.color(), MapRaster.Marker.Shape.WAYPOINT, 0);
        var image = WrappedMap.render(size, cam, new MapRaster.Scene(List.of(), List.of(marker)), null, chart);
        int foot = ((int)Math.round(p[1]) - 1) * size + (int)Math.round(p[0]);
        assertEquals(MapIcons.OUTLINE, image[foot]);
    }

    @Test void aRidgeCanOccludeAMarkerOnTheFrontFace() {
        int size = 512;
        var cam = pose(false, 0, 0);
        var chart = ridge(false);
        var flag = pin(2040, 0);
        assertEquals(1, WrappedMap.screen(size, cam, flag.x(), flag.z())[3]);
        var p = WrappedMap.screen(size, cam, flag.x(), flag.z(), chart);
        assertEquals(0, p[3]);
        assertNotNull(MapInteraction.pick(size, cam, p[0], p[1], chart));
        assertEquals(-1, WrappedMap.nearestAt(List.of(flag), DIM, cam, size, p[0], p[1], chart));
        var hidden = new MapRaster.Marker(flag.x(), flag.z(), -1, MapRaster.Marker.Shape.OTHER, 0);
        assertArrayEquals(WrappedMap.render(size, cam, new MapRaster.Scene(List.of(), List.of()), null, chart),
                WrappedMap.render(size, cam, new MapRaster.Scene(List.of(), List.of(hidden)), null, chart));
    }

    @Test void incompatibleChartsPreserveFlatPickingAndCubeOcclusion() {
        var chart = ridge(true);
        var camera = new MapCamera(MapProjection.wrapped(16384));
        camera.lookAt(0, 0, false);
        var biome = MapRaster.Camera.of(camera, 63, MapRaster.Layer.BIOME, MapStyle.defaults(), 4);
        camera.setMode(MapCamera.Mode.REGION, false);
        var flat = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        for (var cam : List.of(flat, biome, pose(false, 0, 0))) {
            assertArrayEquals(WrappedMap.screen(512, cam, 2180, 0), WrappedMap.screen(512, cam, 2180, 0, chart));
            assertArrayEquals(MapInteraction.pick(512, cam, 370, 256), MapInteraction.pick(512, cam, 370, 256, chart));
        }
    }

    @Test void regionalDistanceRemainsInWorldCoordinates() {
        for (boolean wrap : new boolean[]{true, false}) {
            var cam = new MapCamera(wrap ? MapProjection.wrapped(16384) : MapProjection.bounded(16384));
            cam.setMode(MapCamera.Mode.REGION, false);
            cam.lookAt(8191, -8191, false);
            cam.zoomTo(256, false);
            var drawn = MapRaster.Camera.of(cam, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 0);
            var pins = List.of(pin(-8191, 8191), pin(8182, -8191));
            assertEquals(wrap ? 0 : 1, WrappedMap.nearestAt(pins, DIM, drawn, 1024, 512, 512));
        }
    }
}
