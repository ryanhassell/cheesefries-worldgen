package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Game-mode CPU mirror. The eye ray always aims at (224,220,224). */
class StyleCCoverageTests {
    private enum Shape { LOW, MID, OVERLAP, STACK }
    private static final double END = CloudDistanceFade.fadeEnd(32);
    private static final float TINY = .001f;

    @Test void lowStratocumulusRamp() { ramp(Shape.LOW); }
    @Test void midDeckRamp() { ramp(Shape.MID); }
    @Test void coincidentDeckRamp() { ramp(Shape.OVERLAP); }
    @Test void separatedDeckRamp() { ramp(Shape.STACK); }

    @Test void thickDeckFollowsTheDistanceSlider() { distanceRamp(1, false); }
    @Test void brokenDeckFollowsTheDistanceSlider() { distanceRamp(.5f, false); }
    @Test void cappedDeckFollowsTheDistanceSlider() { distanceRamp(1, true); }

    private static void distanceRamp(float cover, boolean capped) {
        var ref = reference(capture(Shape.LOW, cover, .5), .5, 90);
        // Force the budget to run out just after entering the deck, while the walk and fill both contribute.
        if (capped) {
            int[] visited = {0};
            ref.visits = voxel -> {
                visited[0]++;
                if (voxel[4] > .01) ref.visits = null;
            };
            cast(ref, .5, 90);
            ref.fr().stepCap = visited[0];
        }
        double full = cast(ref, .5, 90);
        assertTrue(full >= .985 * cover);
        if (capped) assertTrue(ref.capFilled);
        // Same fixed field, moving only the range at CloudDistanceFade's maximum per-frame ratio.
        double previous = 0, rise = 0, drop = 0;
        for (double end = CloudDistanceFade.fadeEnd(4); end < CloudDistanceFade.fadeEnd(12); end *= 1 + 1.0 / 64) {
            ref.fr().fadeEnd = end;
            double alpha = cast(ref, .5, 90);
            rise = Math.max(rise, alpha - previous);
            drop = Math.max(drop, previous - alpha);
            previous = alpha;
        }
        System.out.printf(Locale.ROOT, "StyleC range cover=%.2f cap=%b maxRise=%.6f maxDrop=%.6f full=%.6f%n",
                cover, capped, rise, drop, full);
        assertEquals(full, previous, 1e-9);
        assertEquals(0, drop, 1e-9);
        // Smoothstep's maximum slope is 6/end. No ray can spend its coverage more than once.
        assertTrue(rise <= 6.0 / 64 * cover, "largest range step " + rise);
    }

    private static void ramp(Shape shape) {
        // Keep the same geometry, skip bands and empty record grid. Repack the actual half-float texels each step.
        // A zero pass through this still-active field also catches residual colour from the previous deck.
        var pack = capture(shape, 1, .5);
        var ref = reference(pack, .5, 90);
        double[] alpha = new double[257];
        double maxRise = 0, maxDrop = 0, motionError = 0;
        double densityError = 0, overshoot = 0, shortfall = 0;
        var column = new SoftMarchReference.Column();
        int at = 0;
        for (int i = 0; i <= 256; i++) {
            float cover = i / 256f;
            assertEquals(0, SoftFieldPack.packLayers(new Deck(shape, cover), pack.groundY,
                    pack.layerOriginX, pack.layerOriginZ, pack.layers));
            ref.fr().groundShade = cover;
            alpha[i] = cast(ref, .5, 90);
            // The same weather change while crossing a chunk boundary with the previous capture held.
            double movingX = cover - .5;
            double moving = cast(reference(pack, movingX, 90), movingX, 90);
            motionError = Math.max(motionError, Math.abs(moving - alpha[i]));
            // All i/256 values survive half precision exactly. The probe lies in the thick core of the deck.
            double density = ref.density(224, 220, 224, 4, column, false);
            densityError = Math.max(densityError, Math.abs(density - cover));
            overshoot = Math.max(overshoot, alpha[i] - cover);
            shortfall = Math.max(shortfall, .985 * cover - alpha[i]);
            if (i > 0) {
                double step = alpha[i] - alpha[i - 1];
                if (step > maxRise) {
                    maxRise = step;
                    at = i;
                }
                maxDrop = Math.max(maxDrop, -step);
            }
        }
        double tiny = cast(reference(capture(shape, TINY, .5), .5, 90), .5, 90);
        System.out.printf(Locale.ROOT, "StyleC ramp %s alpha(0,.001,.25,.5,.75,1)=%.6f %.6f %.6f %.6f %.6f %.6f "
                        + "maxRise=%.6f at %d/256 maxDrop=%.6f densityError=%.6g overshoot=%.6g shortfall=%.6g motionError=%.6g%n",
                shape, alpha[0], tiny, alpha[64], alpha[128], alpha[192], alpha[256], maxRise, at, maxDrop,
                densityError, overshoot, shortfall, motionError);
        assertEquals(0, alpha[0]);
        float tinyPacked = Float.float16ToFloat(Float.floatToFloat16(TINY));
        assertTrue(tiny >= .985 * tinyPacked && tiny <= tinyPacked + 1e-9, "tiny alpha " + tiny);
        assertEquals(0, densityError, 1e-9);
        assertEquals(0, overshoot, 1e-9, "multiple voxels charged the same coverage");
        assertEquals(0, shortfall, 1e-9, "more than 1.5% of the thick deck's share was lost");
        assertTrue(maxRise <= 1.0 / 256 + 1e-9, "largest 1/256 step " + maxRise);
        assertEquals(0, maxDrop, 1e-9);
        assertTrue(motionError <= .015, "motion during coverage ramp " + motionError);
        // Full-cover W2 rays, including the low deck's early termination at transmittance < .015.
        assertEquals(shape == Shape.MID ? 1 : .9926840420667581, alpha[256], 1e-9);
    }

    @Test void crossingZeroAndRefreshingTheWindowKeepsTheRayStable() {
        for (Shape shape : Shape.values()) {
            double largest = 0;
            for (float cover : new float[]{0, TINY, .125f, .5f, 1}) {
                var pack = capture(shape, cover, -.5);
                double first = cast(reference(pack, -.5, 90), -.5, 90);
                if (cover == 0) assertEquals(0, first);
                double last = first;
                for (int i = 1; i <= 8; i++) {
                    double x = -.5 + i / 8.0;
                    last = cast(reference(pack, x, 90), x, 90);
                    largest = Math.max(largest, Math.abs(last - first));
                }
                var fresh = capture(shape, cover, .5);
                assertEquals(last, cast(reference(fresh, .5, 90), .5, 90), 1e-9, "repack " + shape);
            }
            System.out.printf(Locale.ROOT, "StyleC motion %s maxAlphaDelta=%.6f%n", shape, largest);
            assertTrue(largest <= 1.0 / 16, shape + " camera delta " + largest);
        }
    }

    @Test void varyingEitherDeckCannotHideTheOtherFullDeck() {
        for (Shape shape : List.of(Shape.OVERLAP, Shape.STACK)) {
            for (boolean fullMid : new boolean[]{false, true}) {
                double minimum = 1;
                for (float c : new float[]{0, TINY, .03125f, .125f, .25f, .5f, .75f, 1}) {
                    Deck source = new Deck(shape, fullMid ? c : 1, fullMid ? 1 : c);
                    var ref = reference(capture(source, .5), .5, 90);
                    minimum = Math.min(minimum, cast(ref, .5, 90));
                }
                System.out.printf(Locale.ROOT, "StyleC %s varying %s under full %s minAlpha=%.6f%n",
                        shape, fullMid ? "low" : "mid", fullMid ? "mid" : "low", minimum);
                // The march may stop as soon as transmittance falls below .015.
                assertTrue(minimum >= .985, shape + " weaker deck masked a full deck " + minimum);
            }
        }
    }

    @Test void exhaustedGrazingRayCannotInventADeckBelowItsBase() {
        for (Shape shape : List.of(Shape.LOW, Shape.MID)) {
            var pack = capture(shape, 1, .5);
            // In the base-40 search margin, looking slightly down. Even the lowest scud
            // is absent along this ray. A real deck 58 blocks higher is the control.
            for (int y : new int[]{162, 220}) {
                var ref = reference(pack, .5, y);
                double[] rgb = new double[3], hit = new double[1];
                double slope = -.04, dx = 1 / Math.hypot(1, slope);
                double clear = ref.march(dx, slope * dx, 0, rgb, hit);
                assertEquals(y == 162 ? 1 : 0, clear, .015);
                ref.fr().stepCap = 0;
                rgb = new double[3];
                hit[0] = 0;
                assertEquals(clear, ref.march(dx, slope * dx, 0, rgb, hit), .015);
                assertEquals(y == 220, ref.capFilled);
                if (y == 162) {
                    assertArrayEquals(new double[3], rgb, 0);
                    assertEquals(0, hit[0]);
                }
            }
        }
    }

    @Test void exhaustedRayInsideSlabRespectsItsCover() {
        for (Shape shape : List.of(Shape.LOW, Shape.MID)) {
            double[] alpha = new double[4];
            float[] covers = {0, TINY, .5f, 1};
            for (int i = 0; i < covers.length; i++) {
                var ref = reference(capture(shape, covers[i], .5), .5, 220);
                ref.fr().stepCap = 0; // Exercise the same finish as a long ray that ran out of budget inside the deck.
                alpha[i] = cast(ref, .5, 220);
                if (covers[i] == 1) assertTrue(ref.capFilled);
            }
            System.out.printf(Locale.ROOT, "StyleC cap %s alpha(0,.001,.5,1)=%.6f %.6f %.6f %.6f%n",
                    shape, alpha[0], alpha[1], alpha[2], alpha[3]);
            assertEquals(0, alpha[0]);
            assertEquals(Float.float16ToFloat(Float.floatToFloat16(TINY)), alpha[1], 1e-9);
            assertEquals(.5, alpha[2], 1e-9);
            assertEquals(1, alpha[3]);
        }
    }

    private static StyleCScene.Pack capture(Shape shape, float cover, double x) {
        return capture(new Deck(shape, cover), x);
    }

    private static StyleCScene.Pack capture(Deck source, double x) {
        return StyleCScene.pack(source, x, 90, 256, 63, 0, 0, 1200, END, null);
    }

    private static SoftMarchReference reference(StyleCScene.Pack pack, double x, int y) {
        CloudFrameValues values = new CloudFrameValues();
        values.cameraY = y;
        values.fadeEnd = (float) END;
        var quality = new StyleCScene.Quality(StyleCBudget.CAP_MEDIUM, false, false, SoftMarchReference.NOISE_ANALYTIC);
        var frame = StyleCScene.frame(values, 6000, 0, pack, null, quality, 1,
                StyleCScene.deckNoiseShift(0, x), StyleCScene.deckNoiseShift(0, 256), 0, 0);
        var camera = StyleCScene.camera(x, y, 256, new double[16], pack, frame);
        var fields = new SoftMarchReference.Fields(pack.layers, pack.records, SoftFieldPack.newBubbleTexture(),
                SoftStormPack.newStormTexture(), null);
        return new SoftMarchReference(fields, frame, camera, 1, 1);
    }

    private static double cast(SoftMarchReference ref, double x, int y) {
        double dx = 224 - x, dy = 220 - y, dz = 224 - 256;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double[] colour = new double[3], hit = new double[1];
        double alpha = 1 - ref.march(dx / length, dy / length, dz / length, colour, hit);
        assertTrue(alpha >= 0 && alpha <= 1);
        assertTrue(ref.lastSteps <= ref.fr().stepCap);
        if (alpha == 0) {
            assertArrayEquals(new double[3], colour, 0);
            assertEquals(0, hit[0]);
        }
        return alpha;
    }

    private record Deck(Shape shape, float lowCover, float midCover) implements CloudSource {
        Deck(Shape shape, float cover) { this(shape, cover, cover); }

        public long sourceId() { return 1; }
        public double tick() { return 1200; }
        public boolean ready() { return true; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }

        public void layers(double x, double z, double ground, LayerStack out) {
            out.clear(ground);
            if (shape != Shape.MID && lowCover > 0) {
                out.lowType = LayerStack.STRATOCUMULUS;
                out.lowBaseY = 200;
                out.lowTopY = 240;
                out.lowCover = lowCover;
            }
            if (shape != Shape.LOW && midCover > 0) {
                out.midBaseY = shape == Shape.STACK ? 280 : 200;
                out.midTopY = out.midBaseY + 40;
                out.midCover = midCover;
            }
        }
    }
}
