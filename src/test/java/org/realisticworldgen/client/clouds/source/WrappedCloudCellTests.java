package org.realisticworldgen.client.clouds.source;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WrappedCloudCellTests {
    private static final class Feed implements AtmosphereCloudSource.Feed {
        final CellView cell = new CellView();
        double side;
        int pulls;

        public boolean ready() { return true; }
        public long sourceId() { return 17; }
        public double tick() { return 1000; }
        public double driftX() { return 0; }
        public double driftZ() { return 0; }
        public boolean nearExtent(double[] out) { return false; }
        public boolean wrapSides(double[] out) {
            if (side == 0) return false;
            out[0] = out[1] = side;
            return true;
        }
        public void cells(double x, double z, double radius, List<CellView> out) {
            pulls++;
            out.add(cell);
        }
        public void steering(double x, double z, double[] out) { fail("unnecessary steering sample"); }
        public boolean farAt(double x, double z, double[] out) { return fail("unnecessary far sample"); }
        public boolean sample(double x, double y, double z, double ground, WeatherSample out) {
            return fail("unnecessary column sample");
        }
    }

    @Test void crossingEveryEdgeAndCornerKeepsOneContinuousTower() {
        var feed = new Feed();
        var source = new AtmosphereCloudSource(feed);
        var out = new ArrayList<CloudCell>();
        feed.cell.id = 42;
        feed.cell.r = 1200;
        feed.cell.kind = CloudCell.KIND_SUPERCELL;
        feed.cell.vx = 8;
        for (int half : new int[]{8192, 32768}) {
            feed.side = 2 * half;
            for (int sx = -1; sx <= 1; sx++) {
                for (int sz = -1; sz <= 1; sz++) {
                    if (sx == 0 && sz == 0) continue;
                    for (int i = -2; i <= 2; i++) {
                        int x = sx * (half + i), z = sz * (half + i);
                        int canonicalX = Math.floorMod(x + half, 2 * half) - half;
                        int canonicalZ = Math.floorMod(z + half, 2 * half) - half;
                        feed.cell.x = canonicalX;
                        feed.cell.z = canonicalZ;
                        out.clear();
                        source.cells(sx * (half - 100), sz * (half - 100), 26_000, out);
                        assertEquals(1, out.size());
                        CloudCell rendered = out.getFirst();
                        assertEquals(x, rendered.x());
                        assertEquals(z, rendered.z());
                        assertEquals(42, rendered.id());
                        assertEquals(1200, rendered.r());
                        assertEquals(8, rendered.vx());
                        assertEquals(canonicalX, feed.cell.x);
                        assertEquals(canonicalZ, feed.cell.z);
                    }
                }
            }
        }
        assertEquals(80, feed.pulls);
    }

    @Test void radiusIsInclusiveAndBoundedWorldNeverUsesOldPeriod() {
        var feed = new Feed();
        var source = new AtmosphereCloudSource(feed);
        var out = new ArrayList<CloudCell>();
        feed.cell.x = -32767;
        feed.cell.z = 4;
        feed.side = 65536;
        source.cells(32766, 0, 4.99, out);
        assertTrue(out.isEmpty());
        source.cells(32766, 0, 5, out);
        assertEquals(32769, out.getFirst().x());
        out.clear();
        feed.side = 0;
        source.cells(32766, 0, Double.POSITIVE_INFINITY, out);
        assertTrue(out.isEmpty());
        source.cells(-32766, 4, 1, out);
        assertEquals(-32767, out.getFirst().x());
        assertEquals(4, feed.pulls);
    }
}
