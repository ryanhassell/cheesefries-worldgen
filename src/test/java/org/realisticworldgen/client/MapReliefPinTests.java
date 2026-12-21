package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class MapReliefPinTests {
    private static List<AtlasStore.Cell> plateau(int h) {
        var cells = new ArrayList<AtlasStore.Cell>();
        for (int z = -4; z < 4; z++) for (int x = -4; x < 4; x++)
            cells.add(new AtlasStore.Cell(new AtlasSample(x * 16, z * 16, h, h, 0xff158000, 0xff198900,
                    "minecraft:plains", .7f, .6f, 0, 0, 0, 0, 0, 0, 0, 0, 0), 256));
        return cells;
    }

    private static MapRaster.Marker pin(int x) {
        return new MapRaster.Marker(x, 0, 0xffff0088, MapRaster.Marker.Shape.WAYPOINT, 0);
    }

    @Test void selectablePlateauPinMatchesTheLowlandSpriteWithoutChangingTerrain() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        var c = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        for (int size : new int[]{256, 512, 1024}) {
            var low = plateau(63);
            var empty = MapRaster.render(size, c, new MapRaster.Scene(low, List.of()));
            var marked = MapRaster.render(size, c, new MapRaster.Scene(low, List.of(pin(0))));
            assertFalse(Arrays.equals(empty, marked));
            assertArrayEquals(marked, WrappedMap.render(size, c, new MapRaster.Scene(low, List.of(pin(0)))));
            var high = plateau(315);
            var expected = MapRaster.render(size, c, new MapRaster.Scene(high, List.of()));
            for (int i = 0; i < expected.length; i++) if (marked[i] != empty[i]) expected[i] = marked[i];
            assertArrayEquals(expected, WrappedMap.render(size, c, new MapRaster.Scene(high, List.of(pin(0)))));
            assertEquals(0, WrappedMap.nearestAt(List.of(new Waypoints.Waypoint("Pin", "test:map", 0, 0, -1)),
                    "test:map", c, size, size / 2., size / 2.));
        }
    }

    @Test void hiddenBannerDoesNotPaintThroughTheCubeOrReplaceSpawn() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        var c = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        var spawn = new MapRaster.Marker(0, 0, -1, MapRaster.Marker.Shape.SPAWN, 0);
        var clear = new MapRaster.Scene(List.of(), List.of(spawn));
        var hidden = new MapRaster.Scene(List.of(), List.of(pin(8191), spawn));
        assertArrayEquals(MapRaster.render(256, c, clear), WrappedMap.render(256, c, hidden));
    }

    @Test void rimAndCompassDoNotStealHoverFromOutsideTheMap() {
        assertTrue(PlanetWeatherGlyphs.hit(0, 120, 336, 7, 120));
        assertTrue(PlanetWeatherGlyphs.hit(335, 120, 336, 328, 120));
        assertFalse(PlanetWeatherGlyphs.hit(-1, 120, 336, 7, 120));
        assertFalse(PlanetWeatherGlyphs.hit(336, 120, 336, 328, 120));
        assertFalse(PlanetWeatherGlyphs.hit(120, -1, 336, 120, 7));
        assertFalse(PlanetWeatherGlyphs.hit(120, 336, 336, 120, 328));
        assertFalse(PlanetWeatherGlyphs.hit(318, 18, 336, 318, 18));
        assertFalse(PlanetWeatherGlyphs.hit(0, 120, 336, -1, 120));
    }
}
