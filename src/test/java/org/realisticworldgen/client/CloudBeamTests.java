package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.ShadowMask;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import static org.junit.jupiter.api.Assertions.*;

class CloudBeamTests {
    private static ShadowMask.Hit beam(ShadowMask mask, double x) {
        return mask.first(x, 64, 4, 0, 1, 0, false, CloudRays.MIN_FAIR_TAU);
    }

    @Test void thinVeilAdmitsBeamsButStillCastsAShadow() {
        var mask = new ShadowMask();
        mask.clear(0, 0);
        mask.addDeck(-128, -128, 128, 128, 220, 260, .1);
        assertNull(beam(mask, 4));
        assertNotNull(mask.first(4, 64, 4, 0, 1, 0, false));
        assertTrue(mask.shade(4, 64, 4, 0, 1, 0) > 0);
    }

    @Test void denseBanksKeepTheirEdgesUnderHighHaze() {
        var mask = new ShadowMask();
        mask.clear(0, 0);
        mask.addDeck(-128, -128, 128, 128, 420, 450, .05);
        mask.addDeck(-128, -128, -8, 128, 160, 240, 1);
        mask.addDeck(8, -128, 128, 128, 160, 240, 1);
        assertNotNull(beam(mask, -12));
        assertNull(beam(mask, 4));
        assertNotNull(beam(mask, 12));
        mask.addDeck(-8, -128, 8, 128, 160, 240, 1);
        assertNotNull(beam(mask, 4));
    }

    @Test void stormStillBlocksAfterPassingThroughThinCloud() {
        var mask = new ShadowMask();
        mask.clear(0, 0);
        mask.addDeck(-128, -128, 128, 128, 120, 180, .05);
        mask.addStorm(StormVolume.of(new CloudCell(7L, CloudCell.KIND_THUNDER, CloudGeometry.STAGE_MATURE,
                0, 0, 0, 0, 300, .5, 20, .05, 0, 300, 600, 1000, 600, 1000, 200, 1, 0)));
        assertTrue(beam(mask, 4).y() >= 300);
        assertNull(mask.first(4, 64, 4, 0, 1, 0, true, CloudRays.MIN_FAIR_TAU));
    }
}
