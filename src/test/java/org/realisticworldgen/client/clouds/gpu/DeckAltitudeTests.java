package org.realisticworldgen.client.clouds.gpu;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.*;
import org.realisticworldgen.client.clouds.style.a.StyleABuild;
import org.realisticworldgen.client.clouds.style.a.StyleAPart;
import org.realisticworldgen.client.clouds.style.a.StyleATileMesher;
import org.realisticworldgen.client.clouds.style.b.StyleBTileMesher;

import static org.junit.jupiter.api.Assertions.*;

class DeckAltitudeTests {
    private static final long TILE = SkyTileGrid.id(new SkyTileGrid.TileKey(CloudSource.GROUP_MID, 0, 0));

    // Held weather, no drift. Only the camera moves relative to this small bank.
    private record Bank(int base) implements CloudSource {
        public long sourceId() { return 847; }
        public double tick() { return 100; }
        public boolean ready() { return true; }
        public boolean live() { return true; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) {}
        public float rainIntensity(double x, double z) { return 0; }
        public void layers(double x, double z, double y, LayerStack s) {
            s.clear(y);
            if (x < 0 || x > 96 || z < 330 || z > 440) return;
            s.midCover = 1;
            s.midBaseY = base;
            s.midTopY = base + 40;
            s.nimbostratus = true;
        }
    }

    @Test void puffyTracksClimbAndDescentAcrossTheThreeHundredBlockSwitch() {
        exercise(new StyleBTileMesher(), new Bank(304), -244, 416, 214, List.of(1, 0, 1));
    }

    @Test void evolvedLowDetailAlsoUsesHeightWhenRetiringFineGeometry() {
        var mesher = new StyleATileMesher();
        mesher.detail(.5, false);
        exercise(mesher, new Bank(724), -863, 1024, 386, List.of(1, 0, 1));
    }

    @Test void lowDetailCanReturnFromAnEmptyCoarseLevelWithoutAnyMapEdit() {
        var mesher = new StyleBTileMesher();
        mesher.detail(CloudOptionValues.CloudDetail.LOW);
        exercise(mesher, new Bank(304), -244, 416, 214, List.of(-1, 1, -1));
    }

    private void exercise(CloudWorker.Mesher<StyleABuild> mesher, Bank bank, int x, int range, int high, List<Integer> expected) {
        var levels = new ArrayList<Integer>();
        try (var worker = new CloudWorker<>(mesher, Runnable::run)) {
            for (int t = 0; t <= 320; t += 20) {
                // At Y=148 both decks are between their two hysteresis thresholds.
                int y = t < 80 || t >= 240 ? 64 : t < 120 || t >= 200 ? 148 : high;
                var view = new SceneSnapshot.View(x, y, 384, t, 6000, range, range, null, null, null);
                worker.cycle(bank, view, GroundSnapshot.EMPTY);
                for (int i = 0; i < 24; i++) {
                    worker.drain(result -> {
                        if (result.job().key() != TILE) return;
                        if (result.output().parts().isEmpty()) levels.add(-1);
                        for (var part : result.output().parts()) {
                            if (part.kind() == StyleAPart.DECK) levels.add(part.lod());
                        }
                    });
                    worker.topUp(bank, view, GroundSnapshot.EMPTY);
                }
                assertEquals(0, worker.failures());
                if (t == 100) assertEquals(expected.subList(0, 1), levels);
                if (t == 220) assertEquals(expected.subList(0, 2), levels);
            }
            assertEquals(expected, levels);
        }
    }
}
