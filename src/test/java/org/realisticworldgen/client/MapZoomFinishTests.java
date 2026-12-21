package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.Source;
import org.realisticworldgen.client.MapFramePolicy.ZoomFinish;

import static org.junit.jupiter.api.Assertions.*;

class MapZoomFinishTests {
    private static final long MS = 1_000_000;
    private final Object atlas = new Object();

    private Source source(MapCamera camera) {
        return new Source(atlas, MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4), 1);
    }

    @Test void slowWorkerSkipsOnlyTheFinalFractionOfAnEasedZoom() {
        for (boolean regional : new boolean[]{false, true}) {
            for (int direction : new int[]{-1, 1}) {
                var c = new MapCamera(MapProjection.wrapped(16384));
                if (regional) {
                    c.toggleView(false);
                    c.zoomTo(1600, false);
                    c.lookAt(8180, -8180, false);
                }
                var old = source(c);
                var finish = new ZoomFinish();
                c.zoomAt(direction, 1, .75, .25, true);
                finish.input(c, true, MS);
                c.update(.4, true);
                assertFalse(finish.defer(c, source(c), old, 145*MS, 401*MS));
                c.update(.07, true);
                var penultimate = source(c);
                assertTrue(finish.defer(c, penultimate, old, 145*MS, 471*MS));
                c.update(.025, true);
                var exact = source(c);
                assertEquals(c.targetSpan(), c.span());
                assertFalse(finish.defer(c, exact, old, 145*MS, 496*MS));
                assertFalse(penultimate.usable(exact, old, c.moving()));
                assertTrue(exact.usable(exact, old, c.moving()));
            }
        }
    }

    @Test void neverDelayFreshInputFastWorkersOrChangedSources() {
        var c = new MapCamera(MapProjection.bounded(16384));
        var old = source(c);
        var finish = new ZoomFinish();
        c.zoom(1, 1, true);
        finish.input(c, true, MS);
        c.update(.47, true);
        var wanted = source(c);
        assertFalse(finish.defer(c, wanted, null, 95*MS, 471*MS));
        assertFalse(finish.defer(c, wanted, old, 42*MS, 471*MS));
        assertFalse(finish.defer(c, wanted, new Source(new Object(), old.camera(), 1), 95*MS, 471*MS));
        assertFalse(finish.defer(c, wanted, new Source(atlas, old.camera(), 2), 95*MS, 471*MS));
        assertTrue(finish.defer(c, wanted, old, 95*MS, 471*MS));
        // A client tick can see the unadvanced span just before the exact draw.
        assertTrue(finish.defer(c, wanted, old, 95*MS, 513*MS));
        assertFalse(finish.defer(c, wanted, old, 95*MS, 554*MS));
        finish.input(c, true, 555*MS);
        assertFalse(finish.defer(c, wanted, old, 95*MS, 556*MS));
        finish.input(c, false, 557*MS);
        assertFalse(finish.defer(c, wanted, old, 95*MS, 700*MS));
    }
}
