package org.realisticworldgen.client.clouds.source;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtmosphereCloudSourceTests {
    @Test void cachedSlewCurveMatchesTheFullReferenceSolveExactly() {
        CumulusField field = new CumulusField(CumulusDrive.REFERENCE_SEED);
        int n = CumulusField.COVER_NODES;
        double previous = 0;
        for (int i = 0; i <= n; i++) {
            double cover = i / (double) n;
            double chance = Math.max(previous, field.birthChance(cover));
            assertEquals(chance, CumulusDrive.chance(cover), "reference node " + i);
            if (i > 0) {
                double midpoint = .5 * previous + .5 * chance;
                assertEquals(midpoint, CumulusDrive.chance((i - .5) / n), "interval " + i);
                if (chance > previous) assertEquals(cover, CumulusDrive.cover(chance), "inverse " + i);
            }
            previous = chance;
        }
    }

    @Test void unloadedTerrainKeepsBothSlabsAcrossTheTwoCellBlend() {
        var source = new AtmosphereCloudSource(new Feed(true));
        var view = new SceneSnapshot.View(0, 90, 0, 0, 6000, 4608, 4608, null, null, null);
        var scene = SceneSnapshot.capture(source, view, List.of(SkyTileGrid.tileOf(0, 3072, 0),
                SkyTileGrid.tileOf(0, 3840, 0)), GroundSnapshot.EMPTY, List.of());
        var stack = new LayerStack();
        // The near base is 200 and the far base is 250. A smoothstep over 1024 blocks moves <5 per 64-block node.
        double previous = 200;
        for (int x = 3072; x <= 4480; x += 64) {
            assertTrue(scene.layers(0, x, 0, stack));
            assertTrue(stack.lowBaseY >= previous && stack.lowBaseY - previous < 5, "base at x=" + x + ": " + stack.lowBaseY);
            assertEquals(60, stack.lowTopY - stack.lowBaseY, 1e-4);
            assertEquals(120, stack.midBaseY - stack.lowBaseY, 1e-4);
            assertEquals(40, stack.midTopY - stack.midBaseY, 1e-4);
            previous = stack.lowBaseY;
        }
        assertEquals(250, previous, 1e-4);
    }

    @Test void movingCameraKeepsTheBlendWhenThePacketRecentresAtTheSameTick() {
        var feed = new Feed(true);
        var source = new AtmosphereCloudSource(feed);
        var stack = new LayerStack();
        int packets = 0;
        for (int camX : new int[]{0, 512, 1024, 512, 0, -512}) {
            feed.window = new Window(camX);
            packets++;
            var view = new SceneSnapshot.View(camX, 90, 0, 1, 6000, 4608, 4608, null, null, null);
            int x = camX + 3584; // seven cells from the camera, halfway through the blend
            long samples = source.sampleCalls(), far = source.farReads();
            var scene = SceneSnapshot.capture(source, view, List.of(SkyTileGrid.tileOf(0, x, 0)),
                    GroundSnapshot.EMPTY, List.of());
            assertTrue(scene.layers(0, x, 0, stack));
            assertEquals(225, stack.lowBaseY);
            assertEquals(345, stack.midBaseY);
            assertEquals(.375f, scene.asSource(0).rainIntensity(x, 0));
            assertEquals(packets, feed.extentReads);
            assertTrue(source.sampleCalls() - samples <= 1 + 2 * 13 * 13);
            assertTrue(source.farReads() - far <= 2 * 13 * 13);
        }
    }

    @Test void oneBlockCameraCrossingPreservesMatchingDeckHeightsAtFixedWorldPoints() {
        var feed = new Feed(true);
        feed.farMeanY = 90; // same 200-block low base as the near sample
        var source = new AtmosphereCloudSource(feed);
        var stack = new LayerStack();
        for (int camX : new int[]{255, 256}) {
            feed.window = new Window(camX < 256 ? 0 : 512);
            var view = new SceneSnapshot.View(camX, 90, 0, 1, 6000, 4608, 4608, null, null, null);
            var scene = SceneSnapshot.capture(source, view, List.of(SkyTileGrid.tileOf(0, -3584, 0),
                    SkyTileGrid.tileOf(0, 4096, 0)), GroundSnapshot.EMPTY, List.of());
            for (int x : new int[]{-3584, 4096}) {
                assertTrue(scene.layers(0, x, 0, stack));
                assertEquals(200, stack.lowBaseY);
                assertEquals(320, stack.midBaseY);
                assertTrue(stack.lowCover > 0 && stack.midCover > 0);
            }
        }
    }

    @Test void nearSamplingEndsAtTheLastCentreOfASeventeenCellWindow() {
        var source = new AtmosphereCloudSource(new Feed(true));
        var stack = new LayerStack();
        for (int side : new int[]{-1, 1}) {
            for (int distance : new int[]{4096, 4160, 4352}) {
                source.layers(side * distance, 0, Double.NaN, stack);
                assertEquals(250, stack.lowBaseY);
                assertEquals(0, source.rainIntensity(0, side * distance));
            }
        }
        assertEquals(0, source.sampleCalls());
        assertEquals(12, source.farReads());
    }

    @Test void clearNodesReduceCoverWithoutPullingTheMeshDownToTheGroundSentinel() {
        var feed = new Feed(true);
        feed.clearFrom = 64;
        var view = new SceneSnapshot.View(0, 90, 0, 1, 6000, 512, 512, null, null, null);
        var scene = SceneSnapshot.capture(new AtmosphereCloudSource(feed), view, List.of(SkyTileGrid.tileOf(0, 0, 0)),
                GroundSnapshot.EMPTY, List.of());
        var stack = new LayerStack();
        assertTrue(scene.layers(0, 0, 32, stack));
        float full = stack.lowCover;
        for (int x = 1; x < 64; x++) {
            assertTrue(scene.layers(0, x, 32, stack));
            assertEquals(full * (1 - x / 64.0), stack.lowCover, 1e-6);
            assertEquals(LayerStack.STRATOCUMULUS, stack.lowType);
            assertEquals(200, DeckField.ofLayer(stack, 0, 0).baseY);
            assertEquals(320, DeckField.ofLayer(stack, 1, 0).baseY);
            assertEquals(480, DeckField.ofLayer(stack, 2, 0).baseY);
        }
        assertTrue(scene.layers(0, 64, 32, stack));
        assertEquals(0, stack.lowCover);
        assertEquals(CloudGeometry.SEA_Y, stack.lowBaseY);
        assertEquals(LayerStack.NONE, stack.lowType);
    }

    @Test void farColumnsStillClearKnownHighTerrain() {
        var source = new AtmosphereCloudSource(new Feed(true));
        var stack = new LayerStack();
        source.layers(4352, 0, 320, stack);
        assertEquals(320 + CloudGeometry.CLEARANCE, stack.lowBaseY);
        assertEquals(0, source.sampleCalls());
        assertEquals(1, source.farReads());
    }

    @Test void missingFarPacketKeepsNearRainAndCloudsAtTheEdge() {
        var source = new AtmosphereCloudSource(new Feed(false));
        var stack = new LayerStack();
        for (int x : new int[]{3072, 3584, 4096}) {
            source.layers(x, 0, Double.NaN, stack);
            assertEquals(200, stack.lowBaseY);
            assertEquals(.75f, source.rainIntensity(x, 0));
        }
        assertEquals(6, source.sampleCalls());
        assertEquals(4, source.farReads());
    }

    private record Window(int centreX) {}

    @Test void snowyColumnsRetainTheirPhaseEvenWhenLiquidRainIsZero() {
        var feed = new Feed(true);
        feed.snow = .65f;
        var source = new AtmosphereCloudSource(feed);
        var stack = new LayerStack();
        assertEquals(0, source.layersAndRain(0, 0, Double.NaN, stack));
        assertTrue(stack.snowing);
        source.layers(512, 512, 64, stack);
        assertTrue(stack.snowing);
        source.layers(8192, 8192, 64, stack);
        assertFalse(stack.snowing, "The far grid has no snow phase");
        feed.snow = .001f;
        source.layers(0, 0, 64, stack);
        assertFalse(stack.snowing, "Trace amounts should keep the fair-weather cadence");
    }

    private static final class Feed implements AtmosphereCloudSource.Feed {
        private float snow;
        private final boolean hasFar;
        private Window window = new Window(0);
        private int extentReads;
        private double clearFrom = Double.POSITIVE_INFINITY;
        private double farMeanY = 140;

        Feed(boolean hasFar) { this.hasFar = hasFar; }
        public boolean ready() { return true; }
        public long sourceId() { return 1; }
        public double tick() { return 1; }
        public double driftX() { return 0; }
        public double driftZ() { return 0; }
        public void cells(double x, double z, double radius, List<CellView> out) {}
        public void steering(double x, double z, double[] out) { out[0] = out[1] = 0; }

        public Window nearWindowIdentity() { return window; }

        public boolean nearExtent(double[] out) {
            extentReads++;
            out[0] = window.centreX() - 4352;
            out[1] = -4352;
            out[2] = window.centreX() + 4352;
            out[3] = 4352;
            out[4] = 512;
            return true;
        }

        public boolean sample(double x, double y, double z, double groundY, WeatherSample out) {
            out.cloudLow = out.cloudMid = out.cloudHigh = x < clearFrom ? 1 : 0;
            out.lowType = LayerStack.STRATOCUMULUS;
            out.lowBaseY = 200;
            out.lowTopY = 260;
            out.midBaseY = 320;
            out.midTopY = 360;
            out.highBaseY = 480;
            out.highTopY = 540;
            out.rainIntensity = snow > 0 ? 0 : .75f;
            out.snowIntensity = snow;
            return true;
        }

        public boolean farAt(double x, double z, double[] out) {
            if (!hasFar) return false;
            out[0] = out[2] = 1;
            out[1] = out[3] = 0;
            out[4] = 25;
            out[5] = farMeanY;
            return true;
        }
    }
}
