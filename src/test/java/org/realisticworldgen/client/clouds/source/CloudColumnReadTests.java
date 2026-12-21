package org.realisticworldgen.client.clouds.source;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CloudColumnReadTests {
    @Test void oneReadPerUnknownTileNodeAcrossDecodedWindowChange() {
        var feed = new NaturalRecenterTests.RollOver();
        var source = feed.source();
        for (int frame = 0; frame < 2; frame++) {
            if (frame == 1) feed.move();
            var v = new SceneSnapshot.View(.5, 90, 256, (long) feed.tick(), 6000, 4608, 4608, null, null, null);
            var builder = new SceneSnapshot.TileColumns.Builder(source, v, SkyTileGrid.tileOf(0, 0, 0),
                    GroundSnapshot.EMPTY, new LayerStack());
            long before = source.sampleCalls();
            while (!builder.done()) builder.advance(52);
            var tile = builder.finish();
            assertEquals(13 * 13, source.sampleCalls() - before);
            assertEquals(0, source.farReads());
            assertTrue(tile.node(0, 0, new LayerStack()).lowCover > 0);
        }
    }

    @Test void knownGroundEvenAtSeaLevelRequiresASeparateRainRead() {
        var source = new AtmosphereCloudSource(new Feed());
        var stack = new LayerStack();
        for (double ground : new double[]{63, 187}) {
            long before = source.sampleCalls();
            assertEquals(.75f, source.layersAndRain(0, 0, ground, stack));
            assertEquals(ground + 20, stack.lowBaseY);
            assertEquals(2, source.sampleCalls() - before);
        }
    }

    @Test void offLatticeCumulusUsesRainAtTheQueryInsteadOfItsLastSlewNode() {
        var feed = new Feed();
        feed.cumulus = true;
        var source = new AtmosphereCloudSource(feed);
        assertEquals(.75f, source.layersAndRain(7, 11, Double.NaN, new LayerStack()));
        assertTrue(source.slewNodes() > 1);
        assertEquals(1 + source.slewNodes(), source.sampleCalls());
    }

    @Test void failureDoesNotBorrowThePreviousSampleAndOverlapKeepsTheOriginalBlend() {
        var feed = new Feed();
        var source = new AtmosphereCloudSource(feed);
        var stack = new LayerStack();
        assertEquals(.75f, source.layersAndRain(16, 16, Double.NaN, stack));
        feed.failNext = true;
        feed.rain = .25f;
        assertEquals(.25f, source.layersAndRain(16, 16, Double.NaN, stack));
        assertEquals(0, stack.lowCover);
        for (boolean far : new boolean[]{true, false}) {
            feed.hasFar = far;
            for (int x : new int[]{-4608, -3584, 3584, 4608}) {
                float expected = source.rainIntensity(x, 0);
                long reads = source.farReads();
                assertEquals(expected, source.layersAndRain(x, 0, Double.NaN, stack));
                assertEquals(1, source.farReads() - reads);
            }
        }
    }

    private static final class Feed implements AtmosphereCloudSource.Feed {
        boolean failNext, hasFar, cumulus;
        float rain = .75f;
        public boolean ready() { return true; }
        public double tick() { return 42; }
        public long sourceId() { return 847; }
        public double driftX() { return 0; }
        public double driftZ() { return 0; }
        public void cells(double x, double z, double radius, List<CellView> out) {}
        public void steering(double x, double z, double[] out) {}
        public boolean nearExtent(double[] out) {
            out[0] = out[1] = -4352;
            out[2] = out[3] = 4352;
            out[4] = 512;
            return true;
        }
        public boolean sample(double x, double y, double z, double ground, WeatherSample out) {
            if (failNext) {
                failNext = false;
                return false;
            }
            out.lowType = cumulus ? LayerStack.CUMULUS : LayerStack.STRATOCUMULUS;
            out.lowBaseY = (float) y + 20;
            out.lowTopY = (float) y + 60;
            out.cloudLow = .7f;
            out.rainIntensity = Double.isNaN(ground) && y == 63 ? rain : 0;
            if (cumulus && (x != 7 || z != 11)) out.rainIntensity = 0;
            return true;
        }
        public boolean farAt(double x, double z, double[] out) {
            out[3] = .002;
            return hasFar;
        }
        public double farHealth() { return .5; }
    }
}
