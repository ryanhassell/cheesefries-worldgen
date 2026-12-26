package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.StormWarningPolicy.*;

class StormContactTests {
    @Test void recedingCoreUsesGroundCentreAndWrappedDistanceEvenDuringFade() {
        var v = new VortexView();
        v.kind = KIND_BAND_TORNADO;
        v.touchdown = true;
        v.presence = 1;
        v.radius = 20;
        v.cx = 15;
        v.vx = 1;
        var views = List.of(v);
        var present = StormWarningService.scan(views, 1009, 0, 1024);
        assertNull(present.nearest());
        assertTrue(present.contact());
        assertFalse(StormWarningService.scan(views, 1008.99, 0, 1024).contact());
        v.presence = .05792f;
        assertTrue(StormWarningService.scan(views, 1009, 0, 1024).contact());
        v.presence = .05f;
        assertFalse(StormWarningService.scan(views, 1009, 0, 1024).contact());
        v.presence = 1;
        v.touchdown = false;
        assertFalse(StormWarningService.scan(views, 1009, 0, 1024).contact());
    }

    @Test void recedingFunnelCannotReplaceARealHurricaneReading() {
        var v = new VortexView();
        v.kind = KIND_TORNADO;
        v.touchdown = true;
        v.radius = 20;
        v.cx = 7;
        v.vx = 1;
        var h = new VortexView();
        h.kind = KIND_CYCLONE;
        h.x = 10000;
        h.vx = 1;
        h.vmax = 42;
        h.presence = v.presence = 1;
        var both = StormWarningService.scan(List.of(v, h), 0, 0, 0);
        assertTrue(both.contact());
        assertEquals(Kind.HURRICANE, both.nearest().kind());
        assertTrue(Double.isNaN(both.nearest().etaSeconds()));
    }
}
