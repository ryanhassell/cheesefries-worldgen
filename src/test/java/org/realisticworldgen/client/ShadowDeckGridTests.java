package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.ShadowMask;

import static org.junit.jupiter.api.Assertions.*;

class ShadowDeckGridTests {
    private static final CloudSource DECK = new CloudSource() {
        public long sourceId() { return 37; }
        public double tick() { return 0; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double groundY, LayerStack out) {
            out.clear(groundY);
            out.lowType = LayerStack.STRATUS;
            out.lowBaseY = 160;
            out.lowTopY = 224;
            out.lowCover = (float) Math.clamp(.5 + .0004 * x + .0003 * z, .02, .98);
        }
        public void cells(double x, double z, double radius, List<CloudCell> cells) {}
        public void steeringWind(double x, double z, int group, double[] wind) { wind[0] = wind[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }
    };

    @Test void stationaryReceiversKeepTheirOpacityWhenTheCameraCrossesGridLines() {
        ShadowMask origin = new ShadowMask(), moved = new ShadowMask();
        origin.rebuild(DECK, null, 0, 0, 0, 0, 63);
        assertTrue(origin.tau(-96, 0) < origin.tau(96, 0));
        for (int i = -10; i <= 10; i++) {
            moved.rebuild(DECK, null, 0, 0, i * 8, -i * 8, 63);
            for (int z = -408; z <= 408; z += 24) {
                for (int x = -408; x <= 408; x += 24) {
                    assertEquals(origin.tau(x, z), moved.tau(x, z), 1e-7);
                }
            }
        }
    }

    @Test void partialColumnsAtEveryEdgeRemainCovered() {
        ShadowMask mask = new ShadowMask();
        for (int x = -64; x < 64; x += 8) {
            mask.rebuild(DECK, null, 0, 0, x, x - 8, 63);
            assertEquals(ShadowMask.SIDE * ShadowMask.SIDE, mask.cellsWithCloud());
        }
    }
}
