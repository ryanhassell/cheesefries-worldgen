package org.realisticworldgen.client.clouds.map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CloudFormsTests {
    @Test void silhouettesCrossThePlanetSeamAndRepeatOnReload() {
        for (int g = 0; g < 3; g++) {
            int across = 0, along = 0, count = 0;
            for (int x = -2048; x < 2048; x += 16) for (int z = -2048; z < 2048; z += 16) {
                double a = timeIndependent(g, x, z);
                if ((x & 255) == 0) {
                    assertEquals(a, timeIndependent(g, x + 8192, z - 8192), 1e-10);
                    assertEquals(a, timeIndependent(g, x, z));
                }
                if (a < .2) count++;
                if ((a < .2) != (timeIndependent(g, x + 16, z) < .2)) along++;
                if ((a < .2) != (timeIndependent(g, x, z + 16) < .2)) across++;
            }
            assertTrue(count > 6000 && count < 21000);
            if (g == 2) assertTrue(across > 4 * along, "cirrus has long filaments");
            else assertTrue(across < 2 * along, "puffs have broad cores");
        }
    }

    private static double timeIndependent(int group, double x, double z) {
        return CloudForms.threshold(319, group, x, z, 8192, 8192);
    }

    @Test void deepTowersShallowRollsAndThinWisps() {
        double previous = Double.POSITIVE_INFINITY;
        for (int group = 0; group < 3; group++) {
            var s = new MapRules.Sample();
            s.cover = .2;
            s.baseY = 260;
            s.topY = 320;
            CloudForms.shape(s, group, .01);
            double depth = s.topY - s.baseY;
            if (group == 0) assertTrue(depth > 60);
            if (group == 2) assertTrue(depth < 15);
            assertTrue(depth < previous);
            previous = depth;
            s.baseY = 260;
            s.topY = 320;
            CloudForms.shape(s, group, .1999);
            assertTrue(s.topY > s.baseY && s.topY - s.baseY < depth * .5);
            assertTrue(s.baseY >= 260);
        }
    }
}
