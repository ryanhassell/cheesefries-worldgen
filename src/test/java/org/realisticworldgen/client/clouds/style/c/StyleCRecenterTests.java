package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.source.NaturalRecenterTests.RollOver;
import org.realisticworldgen.client.clouds.style.c.SoftMarchReference.Column;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Compare freshly captured packs. Density is sampled before distance fade. Only the near ray measures visible alpha. */
class StyleCRecenterTests {
    private static final int CAMERA_Y = 90, CAMERA_Z = 256, PROBE_Z = 224;
    private static final double END = CloudDistanceFade.fadeEnd(32);

    @Test void quantizedWindowSeparatesCameraMotionFromPacketArrival() {
        RollOver window = new RollOver();
        SoftMarchReference left = capture(window.source(), -.5);
        SoftMarchReference right = capture(window.source(), .5);
        compare("camera", left, -.5, right, true);
        window.move();
        compare("packet", right, .5, capture(window.source(), .5), false);
    }

    @Test void sameTickReplacementWithMatchingMismatchedAndClearSlabs() {
        rollover("match", false, false);
        rollover("mismatch", true, false);
        rollover("clear", false, true);
    }

    private static void rollover(String label, boolean mismatch, boolean clear) {
        RollOver window = new RollOver(mismatch, clear);
        SoftMarchReference left = capture(window.source(), -.5);
        window.move();
        SoftMarchReference right = capture(window.source(), .5);
        compare(label, left, -.5, right, !mismatch);
        if (clear) {
            for (var ref : List.of(left, right)) {
                Column column = new Column();
                ref.column(3584, PROBE_Z, column);
                assertEquals(0, column.v[2]);
                assertEquals(SoftFieldPack.TYPE_NONE, column.v[3]);
                assertEquals(0, ref.density(3584, 230, PROBE_Z, 4, column, false));
            }
        }
    }

    private static void compare(String label, SoftMarchReference before, double oldX, SoftMarchReference after,
                                boolean stableOverlap) {
        double a = nearAlpha(before, oldX), b = nearAlpha(after, .5);
        System.out.printf(Locale.ROOT, "StyleC %s ray=(224,220,224) end=%.0f alpha=%.6f->%.6f%n", label, END, a, b);
        assertTrue(a > 0, label);
        assertEquals(a, b, 1e-8, label);
        // Visible interior, distance fade, both overlap strips, far field and the layer map's own stepped edge.
        // x=3584 is a texel boundary, so the packed column comes from x=3616. x=3552 reads the preceding texel.
        for (int x : new int[]{224, 992, -3584, 3552, 3584, 3872, 4480, 7776, 8160}) {
            Column c = new Column(), d = new Column();
            before.column(x, PROBE_Z, c);
            after.column(x, PROBE_Z, d);
            double peak = -1, from = 0, to = 0;
            int atY = 63;
            for (int y = 63; y <= Math.max(before.fr().fieldYMax, after.fr().fieldYMax); y++) {
                double p = before.density(x, y, PROBE_Z, 4, c, false);
                double q = after.density(x, y, PROBE_Z, 4, d, false);
                assertTrue(p >= 0 && p <= 1 && q >= 0 && q <= 1);
                if (Math.abs(p - q) > peak) {
                    peak = Math.abs(p - q);
                    atY = y;
                    from = p;
                    to = q;
                }
            }
            System.out.printf(Locale.ROOT, "StyleC %s x=%d lowBase=%.3f->%.3f lowTop=%.3f->%.3f "
                            + "lowCover=%.5f->%.5f lowType=%.0f->%.0f edge=%.3f->%.3f "
                            + "maxAbsDensity=%.6f y=%d (%.6f->%.6f)%n",
                    label, x, c.v[0], d.v[0], c.v[1], d.v[1], c.v[2], d.v[2], c.v[3], d.v[3],
                    c.edge, d.edge, peak, atY, from, to);
            if (x == 224 || x == 992 || stableOverlap && Math.abs(x) <= 4480) {
                assertArrayEquals(c.v, d.v, 0, label + " at x=" + x);
                assertEquals(0, peak, 1e-8, label + " at x=" + x);
            }
        }
    }

    @Test void isolatedMidDeckAtZeroTinyAndFullCover() {
        coverSweep(true, 0, .001f, 1);
    }

    @Test void isolatedLowStratocumulusAcrossCoverThresholds() {
        coverSweep(false, 0, .001f, .34f, .5f, .65f, 1);
    }

    private static void coverSweep(boolean mid, float... covers) {
        int channel = mid ? 4 : 0;
        double previous = 0;
        for (float cover : covers) {
            SoftMarchReference ref = capture(new IsolatedDeck(mid, cover), .5);
            Column column = new Column();
            ref.column(224, PROBE_Z, column);
            double density = ref.density(224, 220, PROBE_Z, 4, column, false);
            double alpha = nearAlpha(ref, .5);
            System.out.printf(Locale.ROOT, "StyleC %s cover=%.6f packed=%.6f type=%.0f density=%.6f alpha=%.6f%n",
                    mid ? "mid" : "low", cover, column.v[channel + 2], column.v[channel + 3], density, alpha);
            assertEquals(Float.float16ToFloat(Float.floatToFloat16(cover)), column.v[channel + 2]);
            assertTrue(alpha >= previous && alpha <= 1);
            if (cover == 0) {
                assertEquals(SoftFieldPack.TYPE_NONE, column.v[channel + 3]);
                assertEquals(0, density);
                assertEquals(0, alpha);
            } else {
                assertEquals(SoftFieldPack.TYPE_DECK, column.v[channel + 3]);
                if (cover == 1) assertTrue(density > .9 && alpha > .9);
            }
            previous = alpha;
        }
    }

    private static SoftMarchReference capture(CloudSource source, double cameraX) {
        StyleCScene.Pack pack = StyleCScene.pack(source, cameraX, CAMERA_Y, CAMERA_Z, 63, 0, 0, source.tick(), END, null);
        assertTrue(pack.cells.isEmpty());
        CloudFrameValues values = new CloudFrameValues();
        values.cameraY = CAMERA_Y;
        values.fadeEnd = (float) END;
        var quality = new StyleCScene.Quality(StyleCBudget.CAP_MEDIUM, false, false, SoftMarchReference.NOISE_ANALYTIC);
        var frame = StyleCScene.frame(values, 6000, pack.rain, pack, null, quality, 1,
                StyleCScene.deckNoiseShift(0, cameraX), StyleCScene.deckNoiseShift(0, CAMERA_Z), 0, 0);
        frame.cumulusTierMap = StyleCScene.cumulusTierMap(pack, frame, cameraX, CAMERA_Y, CAMERA_Z);
        var camera = StyleCScene.camera(cameraX, CAMERA_Y, CAMERA_Z, new double[16], pack, frame);
        var fields = new SoftMarchReference.Fields(pack.layers, pack.records, SoftFieldPack.newBubbleTexture(),
                SoftStormPack.newStormTexture(), null);
        return new SoftMarchReference(fields, frame, camera, 1, 1);
    }

    private static double nearAlpha(SoftMarchReference ref, double cameraX) {
        double x = 224 - cameraX, y = 220 - CAMERA_Y, z = PROBE_Z - CAMERA_Z;
        double length = Math.sqrt(x * x + y * y + z * z);
        double alpha = 1 - ref.march(x / length, y / length, z / length, new double[3], new double[1]);
        assertTrue(alpha >= 0 && alpha <= 1);
        return alpha;
    }

    // Hold the raw low type fixed to isolate the packer from any upstream type selection.
    private record IsolatedDeck(boolean mid, float cover) implements CloudSource {
        public long sourceId() { return 1; }
        public double tick() { return 1200; }
        public boolean ready() { return true; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }

        public void layers(double x, double z, double ground, LayerStack out) {
            out.clear(ground);
            if (!mid) out.lowType = LayerStack.STRATOCUMULUS;
            if (cover == 0) return;
            if (mid) {
                out.midBaseY = 200;
                out.midTopY = 240;
                out.midCover = cover;
            } else {
                out.lowBaseY = 200;
                out.lowTopY = 240;
                out.lowCover = cover;
            }
        }
    }
}
