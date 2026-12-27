package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;

import static org.junit.jupiter.api.Assertions.*;

class StyleCPackCalibrationTests {
    private static CumulusField field(StyleCScene.Pack pack) throws ReflectiveOperationException {
        var f = StyleCScene.Pack.class.getDeclaredField("field");
        f.setAccessible(true);
        return (CumulusField) f.get(pack);
    }

    private static StyleCScene.Pack pack(StyleCScene.Capture scene, long id, long seed, StyleCScene.Pack prior) {
        var capture = new StyleCScene.Capture(scene.layers, scene.low, scene.layerOriginX, scene.layerOriginZ,
                scene.cameraX, scene.cameraZ, scene.groundY, scene.tick, scene.groundShade, scene.rain,
                scene.cells, id, seed, true);
        capture.cameraY = scene.cameraY;
        return StyleCScene.pack(capture, 0, 0, scene.tick, 2048, null, prior);
    }

    @Test void sameFieldSurvivesWeatherChangesWithoutReusingCloudRecords() throws ReflectiveOperationException {
        var storm = StyleCScene.capture(new SceneFixtureSource(SceneFixtureSource.Scene.S4, true),
                14900, 90, -1500, 63, 0, 0);
        var deck = StyleCScene.capture(new SceneFixtureSource(SceneFixtureSource.Scene.S3, true),
                14900, 90, -1500, 63, 0, 0);
        var first = pack(storm, 1, 847, null);
        var rain = pack(deck, 1, 847, first);
        assertSame(field(first), field(rain));
        assertEquals(1, first.cells.size());
        assertTrue(first.stats.kept() > 0);
        assertTrue(rain.cells.isEmpty());
        assertEquals(0, rain.stats.kept());
        var again = pack(storm, 1, 847, rain);
        assertSame(field(first), field(again));
        // Give the reference the same previous deck (its skip flags still matter) but a cold field.
        var cold = pack(storm, 1, 847, pack(deck, 2, 847, null));
        assertArrayEquals(cold.records.data, again.records.data);
        assertEquals(cold.cells, again.cells);
    }

    @Test void bothGeometrySeedAndSourceIdentityGuardReuse() throws ReflectiveOperationException {
        var storm = StyleCScene.capture(new SceneFixtureSource(SceneFixtureSource.Scene.S4, true),
                14900, 90, -1500, 63, 0, 0);
        var first = pack(storm, 1, 847, null);
        var reseeded = pack(storm, 1, 12345, first);
        assertNotSame(field(first), field(reseeded));
        assertEquals(12345, field(reseeded).seed());
        var switched = pack(storm, 2, 12345, reseeded);
        assertNotSame(field(reseeded), field(switched));
        assertArrayEquals(reseeded.records.data, switched.records.data);
    }
}
