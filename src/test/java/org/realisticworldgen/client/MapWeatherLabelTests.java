package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapLabels;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapWeatherLabelTests {
    private final List<MapLabels.Request> names = new ArrayList<>();
    private final MapLabels.Bounds bounds = new MapLabels.Bounds(40, 20, 320, 320);

    private MapLabels.Placed place() {
        var labels = MapLabels.place(names, bounds, text -> text.length() * 6);
        assertEquals(1, labels.size());
        return labels.getFirst();
    }

    @Test void movingStormKeepsItsArrowAndThePlayerName() {
        names.add(new MapLabels.Request(160, 120, "You", -1, 100, 6));
        var normal = place();
        for (int dx = 21; dx <= 46; dx++) {
            int x = 160 + dx;
            PlanetWeatherGlyphs.reserveLabels(names, new int[]{160, x}, new int[]{120, 120}, 1, 2);
            var label = place();
            assertEquals("You", label.text());
            assertTrue(label.x() + 18 + 1 <= x - 12 || label.x() - 1 >= x + 12
                    || label.y() + 9 + 1 <= 120 - 12 || label.y() - 1 >= 120 + 12);
            if (dx == 46) assertEquals(normal, label);
            names.subList(1, names.size()).clear();
        }
    }

    @Test void displacedVortexReservesItsCalloutAndSkipsThePlayerAndOldSlots() {
        int y = 20 + HazardMarker.calloutY(120, 100, 120, 100, 320);
        assertEquals(96, y);
        names.add(new MapLabels.Request(135, y, "Camp", -1, 50, 4));
        PlanetWeatherGlyphs.reserveLabels(names, new int[]{160, 160, 110}, new int[]{120, y, y}, 1, 2);
        assertEquals(2, names.size());
        assertTrue(place().x() < 135);
    }

    @Test void aWaypointUnderTheStormStillGetsItsName() {
        for (int offset = -12; offset <= 12; offset++) {
            names.clear();
            names.add(new MapLabels.Request(160.4, 120, "Camp", -1, 50, 4));
            int x = 160 + offset;
            PlanetWeatherGlyphs.reserveLabels(names, new int[]{x}, new int[]{120}, 0, 1);
            var label = place();
            assertEquals("Camp", label.text());
            assertTrue(label.x() + 24 + 1 <= x - 12 || label.x() - 1 >= x + 12);
        }
    }

    @Test void firstPressureMarkWithoutPlayerAndNextFrameWithNoWeather() {
        int[] x = {190}, y = {120};
        PlanetWeatherGlyphs.reserveLabels(names, x, y, 0, 1);
        assertTrue(names.isEmpty());
        names.add(new MapLabels.Request(160, 120, "Spawn", -1, 90, 4));
        PlanetWeatherGlyphs.reserveLabels(names, x, y, 0, 1);
        assertTrue(place().x() < 160);
        names.subList(1, names.size()).clear();
        PlanetWeatherGlyphs.reserveLabels(names, x, y, 0, 0);
        assertEquals(166, place().x());
    }
}
