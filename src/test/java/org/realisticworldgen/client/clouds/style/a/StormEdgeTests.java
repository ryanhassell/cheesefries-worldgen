package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;

import static org.junit.jupiter.api.Assertions.*;

class StormEdgeTests {
    private static float strength(double rain) {
        return StyleABackend.stormEdge(CloudFrameValues.of(
                new CloudFrameValues.Inputs(7800, rain, 0, 0x2b2f3b, 4096, 143, 63, 4096, 1, 0, 8)));
    }

    @Test void dryAndLightCloudsKeepTheirUsualPass() {
        assertEquals(0, StyleABackend.stormEdge(null));
        assertEquals(0, strength(0));
        assertEquals(0, strength(.55));
        assertEquals(.5, strength(1));
        assertEquals(0, StyleABackend.edgeMix(StyleAPart.DECK, 0, .5f));
        assertEquals(0, StyleABackend.edgeMix(StyleAPart.FAIR, 512, .5f));
        assertEquals(0, StyleABackend.edgeMix(StyleAPart.CELL_CUMULUS, 512, .5f));
        float previous = 0;
        for (int i = 0; i <= 100; i++) {
            float mix = strength(i * .01);
            assertTrue(mix >= previous && mix - previous < .017);
            previous = mix;
        }
    }

    @Test void incomingAndOutgoingKeepTheSameRampAcrossTheWallSeam() {
        for (int kind : new int[]{StyleAPart.DECK, StyleAPart.STORM, StyleAPart.STORM_FOOT}) {
            for (float mix : new float[]{0, strength(.7), strength(.9), strength(1)}) {
                float amount = StyleABackend.edgeMix(kind, 512, mix);
                assertEquals(mix, amount);
                for (boolean outgoing : new boolean[]{false, true}) {
                    float green = outgoing ? -amount : 1 + amount;
                    assertEquals(outgoing, green < .5);
                    assertEquals(amount, Math.max(-green, green - 1), 1e-7);
                }
            }
        }
    }

    @Test void stormShoulderIsMonotoneAndKeepsNearAndFarLimits() {
        for (int chunks : new int[]{6, 16, 32}) {
            double end = CloudDistanceFade.fadeEnd(chunks);
            for (float mix : new float[]{strength(0), strength(.75), strength(1)}) {
                double previous = 1;
                for (int i = 0; i <= 1100; i++) {
                    double d = i * .001 * end;
                    double normal = CloudDistanceFade.opacity(d, end);
                    double t = Math.clamp((d - .2 * end) / (.8 * end), 0, 1);
                    double result = normal + mix * (1 - t * t * (3 - 2 * t) - normal);
                    assertTrue(result <= previous + 1e-12 && result >= 0 && result <= normal + 1e-12);
                    if (mix == 0 || i <= 200 || i >= 1000) assertEquals(normal, result, 1e-12);
                    previous = result;
                }
            }
        }
    }
}
