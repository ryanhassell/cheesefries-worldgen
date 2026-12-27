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
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;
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
                boolean merged = full.nimbostratus
                        && (full.lowType == LayerStack.STRATUS || full.lowType == LayerStack.STRATOCUMULUS);
                float mid = merged ? Math.max(full.lowCover, full.midCover) : full.midCover;
                assertEquals(g == 0 ? full.lowCover : g == 1 ? mid : full.highCover, out.cover);
                assertEquals(deck.undersideY(x, z), out.baseY);
                assertEquals(deck.topY, out.topY);
                assertEquals(g == CloudSource.GROUP_HIGH || !full.nimbostratus, out.sculpted);
                assertEquals(g != CloudSource.GROUP_HIGH, out.precipitating);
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

    @Test void precipitationCarriesTheSampledBankWithoutClosingClearGaps() {
        for (int phase : new int[]{0, 1, 2}) {
            var cells = new CloudMap(102, 0, 0);
            cells.recentre(1, 0, 0);
            MapRules.pass(cells, 1, 0, 0, 0, 0, (g, l, x, z, out) -> false);
            MapRules.Target target = (g, l, x, z, out) -> {
                out.cover = x < 384 ? 1 : 0;
                out.baseY = 280;
                out.topY = 352;
                out.precipitating = phase == 1 || phase == 2 && z < 384;
                return true;
            };
            // A single pulse can leave isolated columns trapped under the 30 s cooldown.
            // Wait for the second pass, then admit only confirmed wet areas.
            var half = MapRules.pass(cells, 1, 0, 0, 0, 80, target);
            var end = MapRules.pass(cells, 1, 0, 0, 0, 160, target);
            assertEquals(0, half.flips());
            assertTrue(half.evaluated() + end.evaluated() >= 4096);
            assertTrue(end.evaluated() <= 4096);
            int wanted = phase == 1 ? 2048 : phase == 2 ? 1024 : 0;
            int count = 0;
            for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
                boolean present = MapLevels.isOn(cells.wordAt(1, 0, x, z));
                if (present) count++;
                if (x >= 32) assertFalse(present, "A precipitation flag filled a gap");
                if (phase == 1 && x < 32) assertTrue(present);
                if (phase == 2 && x < 32 && z < 32) assertTrue(present);
            }
            if (phase == 2) assertTrue(count >= wanted && count <= wanted + 32);
            else assertEquals(wanted, count);
            // Even a complete weather reversal must still respect the flip cooldown.
            assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 320, (g, l, x, z, out) -> false).flips());
        }
    }

    @Test void aSingleWetFrameCannotLockCloudFragmentsAcrossAClearSky() {
        var cells = new CloudMap(102, 0, 0);
        cells.recentre(1, 0, 0);
        MapRules.Target clear = (g, l, x, z, out) -> false;
        MapRules.Target wet = rain(1);
        MapRules.pass(cells, 1, 0, 0, 0, 0, clear);
        assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 40, rain(.003)).flips());
        assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 80, wet).flips());
        assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 80, wet).evaluated());
        for (int t = 120; t <= 760; t += 40) {
            assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, t, clear).flips());
        }
        assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 800, wet).flips());
        // A late observation can confirm the front even one tick beyond a full sampling cycle.
        assertEquals(4096, MapRules.pass(cells, 1, 0, 0, 0, 961, wet).flips());
    }

    @Test void oneOldObservationAndOneNewShowerDoNotConfirmABank() {
        var cells = new CloudMap(102, 0, 0);
        cells.recentre(1, 0, 0);
        MapRules.pass(cells, 1, 0, 0, 0, 0, (g, l, x, z, out) -> false);
        // Sparse enough to stay out of the existing catch-up rule, but locally closed.
        var rain = rain(1);
        MapRules.Target strip = (g, l, x, z, out) -> x < 120 && rain.sample(g, l, x, z, out);
        assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 60, strip).flips());
        assertEquals(0, MapRules.pass(cells, 1, 0, 0, 0, 520, strip).flips());
        assertEquals(640, MapRules.pass(cells, 1, 0, 0, 0, 580, strip).flips());
    }

    private static MapRules.Target rain(double cover) {
        return (g, l, x, z, out) -> {
            out.precipitating = true;
            out.cover = cover;
            out.baseY = 280;
            out.topY = 352;
            return true;
        };
    }

    @Test void snowNeverRequestsRainScudOrAcceleratesCirrus() {
        var view = new SceneSnapshot.View(0, 90, 0, 10, 6000, 8192, 8192, null, null, null);
        var keys = List.of(SkyTileGrid.tileOf(0, 0, 0), SkyTileGrid.tileOf(1, 0, 0), SkyTileGrid.tileOf(2, 0, 0));
        var snowy = SceneSnapshot.capture(new Sky(4, true), view, keys, GroundSnapshot.EMPTY, List.of());
        var clear = SceneSnapshot.capture(new Sky(4, false), view, keys, GroundSnapshot.EMPTY, List.of());
        var out = new MapRules.Sample();
        for (int g = 0; g < 3; g++) {
            // The k=4 layer has no cirrus, use a k=3 column for the high layer.
            double x = g == 2 ? 256 : 0;
            assertTrue(new MapTarget(snowy).sample(g, 0, x, 0, out));
            assertEquals(g != CloudSource.GROUP_HIGH, out.precipitating);
            assertFalse(out.scud);
            assertTrue(new MapTarget(clear).sample(g, 0, x, 0, out));
            assertFalse(out.precipitating);
        }
    }

    @Test void aDeepRainBankInheritsStratusButCannotSpreadToIsolatedMountainPuffs() {
        var view = new SceneSnapshot.View(0, 160, 0, 10, 6000, 8192, 8192, null, null, null);
        var keys = List.of(SkyTileGrid.tileOf(1, 0, 0));
        var column = new MapRules.Sample();
        for (int type : new int[]{LayerStack.CUMULUS, LayerStack.STRATUS, LayerStack.STRATOCUMULUS,
                                 LayerStack.FOG, LayerStack.NONE}) {
            var sky = new Sky(0, null, (byte) type);
            var frame = SceneSnapshot.capture(sky, view, keys, GroundSnapshot.EMPTY, List.of());
            assertTrue(new MapTarget(frame).sample(1, 0, 0, 0, column));
            assertEquals(type == LayerStack.STRATUS || type == LayerStack.STRATOCUMULUS ? 1 : .045,
                    column.cover, 1e-6, "low cloud type " + type);
        }
    }

    private record Sky(int offset, Boolean snowy, Byte profile) implements CloudSource {
        Sky(int offset, Boolean snowy) { this(offset, snowy, null); }
        Sky(int offset) { this(offset, null); }
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public double tick() { return 10 + offset; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) {}
        public float rainIntensity(double x, double z) { return snowy != null ? 0 : x < 0 || z > 320 ? .9f : .2f; }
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
            out.snowing = Boolean.TRUE.equals(snowy);
            out.highBaseY = 530 + k;
            out.highTopY = 610 + k;
            out.highCover = k == 4 ? 0 : .3f;
            if (profile != null) {
                out.lowType = profile;
                out.lowCover = 1;
                out.midCover = .045f;
                out.lowBaseY = out.midBaseY = 220;
                out.lowTopY = 246;
                out.midTopY = 321;
                out.nimbostratus = true;
            }
        }
    }
}
