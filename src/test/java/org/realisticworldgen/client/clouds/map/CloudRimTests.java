package org.realisticworldgen.client.clouds.map;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.DeckField;

import static org.junit.jupiter.api.Assertions.*;

class CloudRimTests {
    @Test void lowBankTurnsUpBeforeTheLipAndKeepsItsOriginalTop() {
        for (double cover : new double[]{.12, .28, .60, .95, 1}) {
            double previous = 320;
            for (int i = 0; i <= 100; i++) {
                var s = new MapRules.Sample();
                s.cover = cover;
                s.baseY = 320;
                s.topY = 380;
                double core = 1 - i / 100.;
                CloudForms.shape(s, CloudSource.GROUP_LOW, cover * (1 - core * core));
                double original = 320 + 8 * (1 - core);
                assertEquals(original + 6 + 72 * core, s.topY, 1e-8);
                assertTrue(s.baseY >= previous && s.baseY <= 328);
                assertTrue(s.topY >= s.baseY + 6 - 1e-8);
                if (i == 50 && cover <= .28) assertTrue(s.baseY >= original + 2, "flat shoulder");
                if (cover == 1 || i == 0 || i == 100) assertEquals(original, s.baseY, 1e-8);
                previous = s.baseY;
            }
        }
    }

    @Test void twoTilesRetainTheirFootprintAndMeetAcrossTheBoundary() {
        var map = new CloudMap(319, 0, 0);
        var deck = DeckField.of(320, 378, true, 0);
        map.recentre(0, 0, 0);
        MapRules.Target target = (group, level, x, z, out) -> {
            out.cover = .28;
            out.sculpted = true;
            out.baseY = deck.undersideY(x, z);
            out.topY = deck.topY;
            return true;
        };
        for (int tx = 0; tx < 2; tx++) MapRules.pass(map, 0, 0, tx, 0, 7800, target);
        int n = CloudMap.tileCells(0), seams = 0;
        for (int i = 0; i < 2 * n; i++) {
            for (int j = 0; j < n; j++) {
                double th = CloudForms.threshold(319, 0, map.centreX(0, i), map.centreZ(0, j), 0, 0);
                int w = map.wordAt(0, 0, i, j);
                assertEquals(th < .28, MapLevels.isOn(w));
                if (!MapLevels.isOn(w) || i == 0) continue;
                int other = map.wordAt(0, 0, i - 1, j);
                if (!MapLevels.isOn(other)) continue;
                assertTrue(Math.max(MapLevels.base(w), MapLevels.base(other)) < Math.min(MapLevels.top(w), MapLevels.top(other)));
                if (i == n) seams++;
            }
        }
        assertTrue(seams > 0);
        var before = map.copyTile(0, 0, 0, 0);
        MapRules.pass(map, 0, 0, 0, 0, 7800, target);
        assertEquals(before, map.copyTile(0, 0, 0, 0));
    }
}
