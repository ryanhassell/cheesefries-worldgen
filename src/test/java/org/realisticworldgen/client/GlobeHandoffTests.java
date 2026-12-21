package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;

class GlobeHandoffTests {
    private final MapCamera camera = new MapCamera(MapProjection.bounded(16384));
    private final PlanetAtmosphereLayer sky = new PlanetAtmosphereLayer();
    private final State old = packet(1, 1000, 10);
    private final MapRaster.Camera held = pose();

    private static State packet(int token, long tick, int age) {
        byte[] layers = new byte[16 * 16 * 3];
        for (int i = 0; i < layers.length; i += 3) layers[i] = (byte)(token * 50);
        return new State(token, "test", tick, age, 0, 0, 16384, 16, layers, new byte[0], new byte[0]);
    }

    private MapRaster.Camera pose() {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    private MapRaster.Camera turn() {
        sky.receive(old, camera.surface(), 1);
        sky.uploaded(sky.prepare(held, old, 1));
        camera.drag(8, -2, 336, 1);
        return pose();
    }

    @Test void wholeGlobeRemainsAlignedWhenAReplyArrivesAfterPainting() {
        var target = turn();
        var projected = sky.prepare(target, old, 1);
        var next = packet(2, 1100, 10);
        sky.receive(next, camera.surface(), 2);
        assertTrue(sky.uploadable(projected, target, held, 3));
        assertFalse(sky.uploadable(projected, held, held, 3));
        assertFalse(sky.uploadable(projected, target, target, 3));
        sky.uploaded(projected);
        assertSame(old, sky.displayedAt(target));
        assertNull(sky.displayedAt(held));
        assertSame(next, sky.request(target, 4).data());
        var fresh = sky.prepare(target, next, 2);
        assertTrue(sky.uploadable(fresh, target, target, 4));
        sky.uploaded(fresh);
        assertSame(next, sky.displayedAt(target));
        assertFalse(sky.uploadable(projected, target, target, 5));
    }

    @Test void twoReplacementsKeepTheIntermediateSheetWithoutRewindingTime() {
        var target = turn();
        var middle = packet(2, 1050, 5);
        sky.receive(middle, camera.surface(), 2);
        var projected = sky.prepare(target, middle, 2);
        sky.receive(packet(3, 1100, 5), camera.surface(), 3);
        assertTrue(sky.uploadable(projected, target, held, 4));
        assertFalse(sky.uploadable(new PlanetAtmosphereLayer.Frame(packet(2, 1050, 80), target, 2, null),
                target, held, 4));
        assertFalse(sky.uploadable(new PlanetAtmosphereLayer.Frame(middle, target, 0, null), target, held, 4));
        sky.uploaded(projected);
        camera.drag(4, 1, 336, 1);
        var turned = pose();
        assertFalse(sky.uploadable(new PlanetAtmosphereLayer.Frame(old, turned, 1, null), turned, target, 5));
    }

    @Test void neverReviveExpiredResetOrCrossDimensionSheets() {
        var target = turn();
        var projected = sky.prepare(target, old, 1);
        sky.receive(packet(2, 1050, 10), camera.surface(), 2);
        assertFalse(sky.uploadable(projected, target, held, 15_000_000_001L));
        var foreign = new State(3, "other", 1050, 10, 0, 0, 16384, 16, new byte[16 * 16 * 3],
                new byte[0], new byte[0]);
        sky.receive(foreign, camera.surface(), 15_000_000_002L);
        assertFalse(sky.uploadable(projected, target, held, 15_000_000_003L));
        sky.reset();
        assertFalse(sky.uploadable(projected, target, held, 15_000_000_004L));
    }

    @Test void sleepAndProjectionChangesRetireThePendingSheet() {
        var target = turn();
        var projected = sky.prepare(target, old, 1);
        sky.receive(packet(2, 1100, 10), camera.surface(), 2);
        camera.toggleView(false);
        var flat = pose();
        assertFalse(sky.uploadable(new PlanetAtmosphereLayer.Frame(old, flat, 1, null), flat, held, 3));
        sky.receive(packet(3, 1300, 300), camera.surface(), 4);
        assertFalse(sky.uploadable(projected, target, held, 5));
    }

    @Test void replyBetweenPaintAndUploadDoesNotSkipTheMiddleOfATurn() {
        var middle = turn();
        var paired = sky.prepare(middle, old, 1);
        camera.drag(8, -2, 336, 1);
        var goal = pose();
        var fresh = packet(2, 1020, 10);
        sky.receive(fresh, camera.surface(), 2);

        assertFalse(sky.holdForReplacement(paired, held, goal, 3));
        assertTrue(sky.uploadable(paired, middle, held, 3));
        sky.uploaded(paired);
        assertSame(old, sky.displayedAt(middle));
        assertSame(fresh, sky.request(goal, 4).data());
    }

    @Test void aTurnCannotReleaseAnOlderObservationOrChangeZoomTiming() {
        var middle = turn();
        var paired = sky.prepare(middle, old, 1);
        sky.receive(packet(2, 1020, 10), camera.surface(), 2);
        var wrongClock = new PlanetAtmosphereLayer.Frame(old, middle, 0, null);
        assertTrue(sky.holdForReplacement(wrongClock, held, middle, 3));

        camera.zoom(1, 1, false);
        var zoomed = pose();
        assertNotEquals(middle.zoom(), zoomed.zoom());
        assertTrue(sky.holdForReplacement(paired, held, zoomed, 3));
        assertTrue(sky.holdForReplacement(sky.prepare(zoomed, old, 1), held, zoomed, 3));
        camera.toggleView(false);
        assertTrue(sky.holdForReplacement(paired, held, pose(), 3));
    }
}
