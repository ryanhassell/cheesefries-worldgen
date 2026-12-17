package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.gpu.CloudPixelNoise;

import static org.junit.jupiter.api.Assertions.*;

class CloudFadeRanksTests {
    @Test void everyThresholdIsUsedOnceAndComplementaryFadesMeetExactly() {
        boolean[] seen = new boolean[65536];
        for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
            float n = CloudPixelNoise.at(x, y);
            int rank = (int) (n * 65536);
            assertEquals(rank + .5f, n * 65536);
            assertFalse(seen[rank]);
            seen[rank] = true;
            assertEquals(n, CloudPixelNoise.at(x - 256, y + 256));
        }
    }

    @Test void noShortRepeatingStripesInTheHalfFade() {
        // Compare the mask with shifted copies. Skip immediate neighbours where blue noise is intentionally anticorrelated.
        for (int dy = 0; dy <= 8; dy++) for (int dx = -8; dx <= 8; dx++) {
            if (dx * dx + dy * dy < 4) continue;
            int same = 0;
            for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
                if ((CloudPixelNoise.at(x, y) < .5f) == (CloudPixelNoise.at(x + dx, y + dy) < .5f)) same++;
            }
            assertEquals(.5, same / 65536.0, .09, "correlated pixels at offset " + dx + ", " + dy);
        }
    }
}
