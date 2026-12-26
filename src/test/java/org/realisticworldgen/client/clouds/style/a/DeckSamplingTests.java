package org.realisticworldgen.client.clouds.style.a;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.map.MapRules;

import static org.junit.jupiter.api.Assertions.*;

class DeckSamplingTests {
    private static SceneSnapshot capture(int offset) {
        var keys = new ArrayList<SkyTileGrid.TileKey>();
        for (int group = 0; group < 3; group++) {
            for (int tx : new int[]{-1, 0, 7}) keys.add(new SkyTileGrid.TileKey(group, tx, 0));
        }
        var view = new SceneSnapshot.View(0, 90, 0, 10, 6000, 8192, 8192, null, null, null);
        return SceneSnapshot.capture(new Sky(offset), view, keys, GroundSnapshot.EMPTY, List.of());
    }

    @Test void deckTargetMatchesFullColumnAcrossGroupsTilesAndMissingNeighbours() {
        var scene = capture(0);
        var target = new MapTarget(scene);
        var out = new MapRules.Sample();
        var full = new LayerStack();
        int[] visible = new int[3];
        boolean wet = false, dry = false;
        for (var key : scene.tiles()) {
            var tile = scene.columns(key);
            int g = key.group();
            // Include exact edges, interpolation ties, sparse cover and the coarser far grid.
            for (int z = 0; z < 768; z += 16) for (int i = 0; i < 768; i += 16) {
                double x = tile.originX() + i;
                tile.sample(x, z, full);
                var deck = DeckField.ofLayer(full, g, 0);
                boolean allowed = g != CloudSource.GROUP_LOW || full.lowType == LayerStack.STRATUS
                        || full.lowType == LayerStack.STRATOCUMULUS;
                boolean present = target.sample(g, 0, x, z, out);
                assertEquals(allowed && deck.present, present);
                if (!present) continue;
                visible[g]++;
                assertEquals(g == 0 ? full.lowCover : g == 1 ? full.midCover : full.highCover, out.cover);
                assertEquals(deck.undersideY(x, z), out.baseY);
                assertEquals(deck.topY, out.topY);
                assertEquals(g == CloudSource.GROUP_HIGH || !full.nimbostratus, out.sculpted);
                assertEquals(tile.rain(x, z) > StyleATileMesher.SCUD_INTENSITY + 1e-3, out.scud);
                wet |= out.scud;
                dry |= !out.scud;
            }
            assertFalse(target.sample(g, 0, tile.originX(), -0.01, out));
            assertFalse(target.sample(g, 0, tile.originX(), 768, out));
        }
        for (int count : visible) assertTrue(count > 0);
        assertTrue(wet && dry);
    }

    @Test void deepDeckSuppressesLowOnlyInItsOwnSnapshot() {
        var old = new MapTarget(capture(0));
        var next = new MapTarget(capture(1));
        var out = new MapRules.Sample();
        assertFalse(old.sample(0, 0, 0, 0, out));
        assertTrue(next.sample(0, 0, 0, 0, out));
        assertTrue(old.sample(1, 0, 0, 0, out));
        assertFalse(out.sculpted);
        assertFalse(old.sample(0, 0, 0, 0, out));
    }

    private record Sky(int offset) implements CloudSource {
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public double tick() { return 10 + offset; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) {}
        public float rainIntensity(double x, double z) { return x < 0 || z > 320 ? .9f : .2f; }
        public void layers(double x, double z, double ground, LayerStack out) {
            int k = Math.floorMod((int) (x / 64 + z / 32) + offset, 5);
            out.lowType = k == 2 ? LayerStack.CUMULUS : LayerStack.STRATUS;
            out.lowBaseY = 110 + k;
            out.lowTopY = 180 + k;
            out.lowCover = k == 3 ? 0 : .6f;
            out.midBaseY = 210 + k;
            out.midTopY = 310 - k;
            out.midCover = k == 1 ? 0 : .8f;
            out.nimbostratus = k == 0;
            out.highBaseY = 530 + k;
            out.highTopY = 610 + k;
            out.highCover = k == 4 ? 0 : .3f;
        }
    }
}
