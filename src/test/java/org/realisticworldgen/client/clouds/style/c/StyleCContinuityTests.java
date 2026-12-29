package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.*;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.gpu.CloudMarchFieldUniform;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class StyleCContinuityTests {
    /** Drive the actual render plan and the real worker in a controlled order without a graphics device. */
    private static final class Sky implements CloudSource, StyleABackend.Environment {
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final CloudFrameValues values = new CloudFrameValues();
        final StyleCBackend backend = new StyleCBackend(this, jobs::add, () -> values, false);
        long id = 1;
        double tick = 1000, drift, x;
        float cover = 1;
        float base = 200;
        Object window = new Object();
        CloudDetail detail = CloudDetail.MEDIUM;
        boolean edge, movingStorm, wrapped;
        CloudCell fair;
        int reads, range = 128;

        Sky() {
            values.fadeEnd = 1024;
            values.cameraY = 90;
            backend.captureSliceNanos = Long.MAX_VALUE;
        }
        public boolean wrapSides(double[] out) {
            if (!wrapped) return false;
            out[0] = out[1] = 16384;
            return true;
        }
        public long sourceId() { return id; }
        public Object windowIdentity() { return window; }
        public double tick() { return tick; }
        public boolean ready() { return true; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {
            if (fair != null) out.add(fair);
            if (movingStorm) out.add(new CloudCell(7, CloudCell.KIND_THUNDER, 1, 300, 0, 55, 0, 1200, .5, 20, .01, 1,
                    400, 800, 790, 650, 790, 1800, 1, 0));
        }
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }
        public void layers(double x, double z, double ground, LayerStack out) {
            reads++;
            out.clear(63);
            if (cover > 0 && (!edge || x - drift < 0)) {
                out.lowType = LayerStack.STRATUS;
                out.lowBaseY = base;
                out.lowTopY = base + 40;
                out.lowCover = cover;
            }
        }
        public CloudSource source() { return this; }
        public SceneSnapshot.Drift drift(int group) { return new SceneSnapshot.Drift(drift, 0); }
        public double dayTime(float partial) { return 6000; }
        public GroundSnapshot ground(double x, double z) { return GroundSnapshot.EMPTY; }
        public double intro() { return 1; }
        public CloudDetail detail() { return detail; }

        void distance(int chunks) {
            range = chunks;
            values.fadeEnd = (float) CloudDistanceFade.cloudEnd(chunks);
        }
        StyleCBackend.Plan plan(double t) {
            tick = t;
            return backend.plan(new CloudStyleRouter.Frame(0, null, range, x, 90, 0, (long) t,
                    (float) (t - (long) t), 1024, null, null, null));
        }
        StyleCBackend.Plan first() {
            assertNull(plan(1000));
            jobs.removeFirst(); // noise is not needed for an analytic CPU ray
            jobs.removeFirst().run();
            return plan(1000);
        }
    }

    private static SoftMarchReference mirror(StyleCBackend.Plan p) {
        var fields = new SoftMarchReference.Fields(p.pack().layers, p.pack().records,
                SoftFieldPack.newBubbleTexture(), SoftStormPack.newStormTexture(), null);
        return new SoftMarchReference(fields, p.frame(), p.camera(), 1, 1);
    }

    @Test void aSecondFrameOfTheInitialCaptureDoesNotOrderASecondWholeWindow() {
        Sky sky = new Sky();
        sky.backend.captureSliceNanos = 0;
        assertNull(sky.plan(1000));
        sky.jobs.removeFirst();
        sky.backend.captureSliceNanos = Long.MAX_VALUE;
        assertNull(sky.plan(1000));
        sky.jobs.removeFirst().run();
        int reads = sky.reads;
        assertNotNull(sky.plan(1000));
        assertNotNull(sky.plan(1019.75));
        System.out.printf("initial samples=%d repeated=%d%n", reads, sky.reads - reads);
        assertEquals(reads, sky.reads);
        assertTrue(sky.jobs.isEmpty());
        sky.plan(1020);
        assertEquals(1, sky.jobs.size());
    }

    @Test void returningWhileSoftPackWaitsDropsOnlyTheObsoleteTravelRequest() {
        for (int direction : new int[]{1, -1}) {
            Sky sky = new Sky();
            sky.distance(64);
            var old = sky.first();
            sky.backend.captureSliceNanos = 0;
            assertSame(old.pack(), sky.plan(1020).pack());
            sky.x = direction * (StyleCBackend.REPACK_BLOCKS + 16);
            sky.backend.captureSliceNanos = Long.MAX_VALUE;
            assertSame(old.pack(), sky.plan(1021).pack());
            assertEquals(1, sky.jobs.size());
            int reads = sky.reads;
            sky.x = 0;
            sky.jobs.removeFirst().run();
            var back = sky.plan(1022);
            assertNotSame(old.pack(), back.pack());
            assertEquals(0, back.pack().cameraX);
            assertEquals(reads, sky.reads, "the fresh pack already covers the return pose");
            assertTrue(sky.jobs.isEmpty());
            assertSame(back.pack(), sky.plan(1039).pack());
            assertTrue(sky.jobs.isEmpty());
            sky.plan(1040);
            assertEquals(1, sky.jobs.size(), "the normal refresh still runs");
        }
    }

    @Test void lastingTravelOrElapsedIntervalStillRepackAfterASlicedRead() {
        for (boolean stayAway : new boolean[]{false, true}) {
            Sky sky = new Sky();
            sky.first();
            sky.backend.captureSliceNanos = 0;
            sky.plan(1020);
            sky.x = StyleCBackend.REPACK_BLOCKS + 16;
            sky.backend.captureSliceNanos = Long.MAX_VALUE;
            sky.plan(stayAway ? 1021 : 1040);
            sky.jobs.removeFirst().run();
            if (!stayAway) sky.x = 0;
            sky.plan(stayAway ? 1022 : 1041);
            assertEquals(1, sky.jobs.size());
            sky.jobs.removeFirst().run();
            assertEquals(sky.x, sky.plan(stayAway ? 1032 : 1051).pack().cameraX);
            assertEquals(3, sky.backend.packs());
            assertTrue(sky.jobs.isEmpty());
        }
    }

    @Test void uploadReuseRequiresResidentDataAndIncludesTheLastRecordAndSkipFlags() {
        var pack = new Sky().first().pack();
        short[] page = StyleCDeckBlend.encode(pack.layers);
        float[] records = pack.records.data;
        short[] copy = page.clone();
        float[] grid = records.clone();
        assertEquals(new StyleCBackend.Upload(true, true), StyleCBackend.Upload.compare(false, page, copy, records, grid));
        assertEquals(new StyleCBackend.Upload(false, false), StyleCBackend.Upload.compare(true, page, copy, records, grid));
        assertEquals(new StyleCBackend.Upload(true, false), StyleCBackend.Upload.compare(true, null, copy, records, grid));
        grid[grid.length - 1] = 1;
        assertEquals(new StyleCBackend.Upload(false, true), StyleCBackend.Upload.compare(true, page, copy, records, grid));
        grid[grid.length - 1] = records[grid.length - 1];
        grid[3] += .5f;
        copy[copy.length - 1] = Float.floatToFloat16(1);
        assertEquals(new StyleCBackend.Upload(true, true), StyleCBackend.Upload.compare(true, page, copy, records, grid));
        System.out.printf("resident unchanged bytes avoided=%d%n", 2 * page.length + 4 * records.length);
    }

    @Test void frameUsesRouterDistanceAndBoundsOrdinaryCaptureWork() {
        Sky sky = new Sky();
        double old = CloudDistanceFade.fadeEnd();
        CloudDistanceFade.setRenderDistance(32);
        try {
            var plan = sky.first();
            System.out.printf("RD32 source samples=%d mirror fade end=%.0f%n", sky.reads, plan.frame().fadeEnd);
            assertEquals(sky.values.fadeEnd, plan.frame().fadeEnd);
            assertEquals(SoftMarchReference.NOISE_ATLAS, plan.frame().noiseMode);
            assertEquals(1f, plan.field().v[CloudMarchFieldUniform.OFFSET_GLOW_COLOUR / 4 + 3]);
            assertTrue(sky.reads < 8192);
        } finally {
            CloudDistanceFade.set(old);
        }
    }

    @Test void cloudDistanceChangesAHorizonRayWhilePausedAndKeepsTheOverheadDeck() {
        Sky sky = new Sky();
        sky.distance(128);
        var wide = mirror(sky.first());
        int reads = sky.reads;
        // The ray reaches the base at x=1320, well beyond the old 32-chunk terrain limit.
        double dy = 1 / Math.hypot(12, 1);
        assertTrue(wide.march(12 * dy, dy, 0, new double[3], new double[1]) < .2);
        // Scud can hang 40 blocks below the base. Stop before even that fringe at x=840.
        sky.distance(32);
        var narrow = mirror(sky.plan(1000));
        assertEquals(1, narrow.march(12 * dy, dy, 0, new double[3], new double[1]));
        assertTrue(narrow.march(0, 1, 0, new double[3], new double[1]) < .02);
        assertEquals(reads, sky.reads, "shrinking the horizon can reuse the captured window");
    }

    @Test void returningInsideTheDistanceMarginWhilePausedDoesNotOrderAnotherPack() {
        Sky sky = pendingDistanceRefresh();
        int reads = sky.reads;
        sky.distance(127); // back inside the 512-block margin while the worker finishes
        sky.jobs.removeFirst().run();
        var shown = sky.plan(1020);
        assertEquals(2032, shown.frame().fadeEnd);
        assertSame(shown.pack(), sky.plan(1020).pack());
        System.out.printf("paused 95 -> 128 -> 127: extra samples=%d jobs=%d%n", sky.reads - reads, sky.jobs.size());
        assertEquals(reads, sky.reads);
        assertTrue(sky.jobs.isEmpty());
        sky.plan(1040);
        assertEquals(1, sky.jobs.size(), "the next timed refresh still runs");
    }

    @Test void keepingTheWiderDistanceWhilePausedStillOrdersOneLargerPack() {
        Sky sky = pendingDistanceRefresh();
        int reads = sky.reads;
        sky.jobs.removeFirst().run();
        assertEquals(2048, sky.plan(1020).frame().fadeEnd);
        assertTrue(sky.reads > reads);
        assertEquals(1, sky.jobs.size());
        sky.jobs.removeFirst().run();
        sky.plan(1020 + StyleCDeckBlend.BLEND_TICKS);
        assertEquals(3, sky.backend.packs(), "initial, timed and expanded");
        assertTrue(sky.jobs.isEmpty());
    }

    private static Sky pendingDistanceRefresh() {
        Sky sky = new Sky();
        sky.distance(95);
        var shown = sky.first().pack();
        sky.backend.captureSliceNanos = 0; // one layer sample per frame, clock paused during refresh
        for (int chunks = 95; chunks <= 128; chunks++) {
            sky.distance(chunks);
            assertSame(shown, sky.plan(1020).pack());
        }
        sky.backend.captureSliceNanos = Long.MAX_VALUE;
        assertSame(shown, sky.plan(1020).pack());
        assertEquals(1, sky.jobs.size());
        return sky;
    }

    @Test void expandingTheMinimumDistanceWhilePausedRetainsNearbyCumulus() {
        Sky sky = new Sky();
        sky.cover = 0;
        sky.fair = new CloudCell(3, CloudCell.KIND_FAIR_CUMULUS, 1, 300, 0, 0, 0, 70, .5,
                0, 0, 0, 200, 270, 270, 0, 0, 0, 1, 0);
        sky.distance(2);
        var first = sky.first();
        sky.distance(32);
        var wide = sky.plan(1000);
        assertSame(first.pack(), wide.pack(), "still inside the existing capture margin");
        assertEquals(512, wide.frame().fadeEnd);
        assertEquals(1, wide.pack().stats.kept(), "a cloud 300 blocks away is now visible");
    }

    @Test void tileEdgeFadesWithoutDraggingItsBaseToTheGround() {
        Sky sky = new Sky();
        sky.edge = true;
        var ref = mirror(sky.first());
        var column = new SoftMarchReference.Column();
        for (int x = -32; x <= 32; x++) {
            ref.column(x, 32, column);
            assertEquals((32 - x) / 64., column.v[2], 1e-6, "x=" + x);
            if (x < 32) {
                assertEquals(200, column.v[0], 1e-6);
                assertEquals(240, column.v[1], 1e-6);
            }
            assertEquals(0, column.v[6]);
        }
    }

    @Test void oldDeckStaysMarchableUntilTheLastShareHasFaded() {
        Sky sky = new Sky();
        sky.edge = true;
        sky.first();
        sky.x = 80;
        sky.drift = 15;
        sky.cover = 0;
        sky.plan(1020);
        sky.jobs.removeFirst().run();
        double previous = 1;
        for (int i = 0; i <= 40; i++) {
            var ref = mirror(sky.plan(1020 + .5 * i));
            var column = new SoftMarchReference.Column();
            ref.column(-17, 32, column); // same cloud column, moved 15 blocks while the window shifted 1 texel
            double weight = column.v[2];
            if (i % 10 == 0) System.out.printf("after pull +%.1f ticks cover %.4f%n", .5 * i, weight);
            assertTrue(weight <= previous && previous - weight <= .08, "cover step " + previous + " -> " + weight);
            if (weight > 0) {
                assertTrue(ref.fr().deckBandLow < 200 && ref.fr().deckBandHigh > 240);
                assertEquals(weight, ref.density(-17, 220, 32, 4, column, false), 1e-6);
            }
            previous = weight;
        }
        assertEquals(0, previous);
    }

    private static boolean cancelled(Runnable job) {
        return job instanceof Future<?> future && future.isCancelled();
    }

    @Test void leavingTheDimensionRetiresBothColdStartJobsAndTheDisplayedPack() {
        Sky warm = new Sky();
        warm.first();
        warm.plan(1020);
        warm.backend.close();
        assertNull(warm.backend.pack());
        assertTrue(cancelled(warm.jobs.removeFirst()));

        Sky cold = new Sky();
        assertNull(cold.plan(1000));
        assertEquals(2, cold.jobs.size());
        cold.backend.close();
        for (Runnable job : cold.jobs) {
            assertTrue(cancelled(job));
            job.run(); // still sitting in the shared worker queue
        }
        assertEquals(0, cold.backend.packs());
    }

    @Test void cutsRetireQueuedWorkButKeepOneSlotUntilItDrains() {
        for (int chunks : new int[]{2, 128}) {
            Sky sky = new Sky();
            sky.distance(chunks);
            sky.wrapped = true;
            sky.x = 8189;
            var first = sky.first().pack();
            sky.plan(1020);
            var refresh = sky.jobs.removeFirst();
            sky.x += 2;
            assertSame(first, sky.plan(1021).pack());
            assertFalse(cancelled(refresh));
            refresh.run();
            assertEquals(1020, sky.plan(1022).pack().tick);

            sky.plan(1040);
            sky.x = -8191; // crossing to the opposite image of a 16,384-block world
            assertNull(sky.plan(1041));
            assertTrue(cancelled(sky.jobs.getFirst()));
            sky.id++;
            assertNull(sky.plan(1042));
            assertNull(sky.plan(0));
            assertEquals(1, sky.jobs.size(), "repeated cuts cannot fill the queue");
            Runnable stale = sky.jobs.removeFirst();
            assertTrue(cancelled(stale));
            stale.run();
            assertNull(sky.plan(1));
            sky.jobs.removeFirst().run();
            var result = sky.plan(2);
            assertEquals(sky.id, result.pack().sourceId);
            assertEquals(sky.x, result.pack().cameraX);
            assertEquals(1, result.pack().tick);
            assertNull(result.frame().previousLayers);
        }
    }


    @Test void pauseAndSleepKeepCoveredDeckButRejectPreJumpWorker() {
        for (double jump : new double[]{61, 12001}) {
            Sky sky = new Sky();
            sky.movingStorm = true;
            var first = sky.first().pack();
            sky.base = 240;
            sky.plan(1020);
            var stale = sky.jobs.removeFirst();
            sky.base = 320;
            double now = 1020 + jump;
            var held = sky.plan(now);
            assertNotNull(held);
            assertTrue(cancelled(stale));
            assertSame(first, held.pack());
            assertEquals(1, held.storms().written(), "storm must not travel through the skipped night");
            stale.run();
            assertSame(first, sky.plan(now + 1).pack());
            assertEquals(1, sky.backend.packs());
            sky.jobs.removeFirst().run();
            var next = sky.plan(now + 2);
            assertEquals(now + 1, next.pack().tick);
            assertEquals(2, sky.backend.packs());
            var column = new SoftMarchReference.Column();
            mirror(sky.plan(now + 13)).column(32, 32, column);
            assertEquals(320, column.v[0], 1e-6);
        }
    }

    @Test void forwardJumpCannotBridgeWorldOrCoverageChanges() {
        Sky sky = new Sky();
        sky.first();
        sky.x = 65537;
        assertNull(sky.plan(13000));
        sky.jobs.removeFirst().run();
        assertEquals(sky.x, sky.plan(13001).pack().cameraX);
        sky.id++;
        assertNull(sky.plan(25000));
    }

    @Test void sourceOrClockDiscontinuityCannotResurrectAnOldField() {
        Sky sky = new Sky();
        sky.first();
        assertNull(sky.plan(0));
        sky.id++;
        sky.cover = 0;
        sky.jobs.removeFirst().run();
        assertNull(sky.plan(1));
        sky.jobs.removeFirst().run();
        var next = sky.plan(1);
        assertEquals(sky.id, next.pack().sourceId);
        assertTrue(next.frame().fieldYMax < next.frame().fieldYMin);
    }

    @Test void replacementWindowMidCaptureDropsOldRowsAndCannotStarveAtLowFps() {
        Sky sky = new Sky();
        sky.backend.captureSliceNanos = 0;
        for (int i = 0; i < 3200; i++) assertNull(sky.plan(1000));
        sky.jobs.removeFirst();
        assertEquals(3200, sky.reads);
        sky.cover = .25f;
        sky.window = new Object();
        assertNull(sky.plan(1001));
        sky.window = new Object();
        sky.backend.captureSliceNanos = Long.MAX_VALUE;
        assertNull(sky.plan(1002));
        sky.jobs.removeFirst().run();
        var plan = sky.plan(1002);
        assertEquals(3200 + 6401, sky.reads, "one restart only");
        var ref = mirror(plan);
        var column = new SoftMarchReference.Column();
        for (int z = -1024; z <= 1024; z += 32) {
            ref.column(32, z, column);
            assertEquals(.25, column.v[2], 1e-6, "row at " + z);
        }
    }

    @Test void keepAirLightAndObliqueLightSupportEvenAtShortViewDistances() {
        Sky high = new Sky();
        high.detail = CloudDetail.HIGH;
        high.values.fadeEnd = 128;
        assertTrue(high.first().tier().airLight());
        assertEquals(65537, high.reads);
        Sky low = new Sky();
        low.values.lightX = -.8f;
        low.values.lightY = .2f;
        low.values.lightZ = .565686f;
        var ref = mirror(low.first());
        var column = new SoftMarchReference.Column();
        for (int t = 0; t <= 6000; t += 10) {
            ref.column(-1024 - .8 * t, .565686 * t, column);
            assertEquals(1, column.v[2], 1e-6);
        }
        assertTrue(low.reads < 65537);
        Sky twilight = new Sky();
        twilight.values.lightX = -1;
        twilight.values.lightY = -.03f;
        var dusk = mirror(twilight.first());
        for (int side : new int[]{-1, 1}) {
            dusk.column(side * 6600, 0, column);
            assertEquals(1, column.v[2], 1e-6, "sun and moon must both have shadow data");
        }
        System.out.printf("oblique 6 km light samples=%d high air-light samples=%d%n", low.reads, high.reads);
    }

    @Test void enteringDeckInterpolatesThroughRealRaysAndTheUploadedPageLayout() {
        Sky sky = new Sky();
        sky.cover = 0;
        var first = sky.first();
        sky.cover = 1;
        sky.plan(1020);
        sky.jobs.removeFirst().run();
        double last = 0;
        for (int i = 0; i <= 20; i++) {
            var plan = sky.plan(1020 + i * .5);
            var ref = mirror(plan);
            var ubo = ByteBuffer.allocate(CloudMarchFieldUniform.SIZE);
            CloudMarchFieldUniform.write(ubo, plan.field());
            assertEquals(192, ubo.position());
            assertEquals(1, ubo.getFloat(172), "zero storms");
            assertEquals(0, ubo.getFloat(176));
            assertEquals(0, ubo.getFloat(180));
            assertEquals(2 - first.frame().deckPage, ubo.getFloat(188));
            double weight = ubo.getFloat(184);
            double alpha = 1 - ref.march(0, 1, 0, new double[3], new double[1]);
            if (i % 5 == 0) System.out.printf("rising +%.1f ticks UBO weight %.4f ray opacity %.4f%n", i * .5, weight, alpha);
            assertTrue(alpha >= last - 1e-6 && alpha <= last + .09, "opacity step " + last + " -> " + alpha);
            assertEquals(weight, alpha, .016);
            last = alpha;
        }
        assertTrue(last > .98);
    }

    @Test void repeatingAPredictedLevelTickCannotCutOrReverseAMovingDeckBlend() {
        for (int correction : new int[]{0, 5}) {
            Sky sky = new Sky();
            sky.distance(2);
            sky.values.lightY = 1;
            sky.first();
            sky.base += 4;
            sky.x = 520;
            sky.plan(1009);
            sky.jobs.removeFirst().run();
            int reads = sky.reads;
            var column = new SoftMarchReference.Column();
            double last = 200;
            for (int i = 0; i <= 23; i++) {
                // A time confirmation repeats a predicted tick at 40 FPS. Same level and source.
                double t = 1010.75 + i * .5 - (i > correction ? 1 : 0);
                sky.x += .125;
                var plan = sky.plan(t);
                mirror(plan).column(plan.camera().x, plan.camera().z, column);
                double base = column.v[0];
                assertTrue(base >= last - 1e-6 && base <= last + .31, "base " + last + " -> " + base);
                if (i == correction + 1) assertEquals(last, base, 1e-6);
                last = base;
            }
            assertEquals(204, last, 1e-6);
            assertEquals(reads, sky.reads);
            assertEquals(2, sky.backend.packs());
            assertTrue(sky.jobs.isEmpty());
        }
    }

    @Test void movingAgainCannotCutThePreviousTransitionShort() {
        Sky sky = new Sky();
        sky.first();
        sky.base = 240;
        sky.plan(1020);
        sky.jobs.removeFirst().run();
        sky.plan(1020);
        sky.base = 280;
        sky.x = 600;
        sky.plan(1021);
        sky.jobs.removeFirst().run();
        var column = new SoftMarchReference.Column();
        for (int i = 0; i < 3; i++) {
            var plan = sky.plan(1025 + i * 5);
            mirror(plan).column(600, 32, column);
            assertEquals(220 + 20 * i, column.v[0], 1e-5);
            assertEquals(1, column.v[2]);
            assertEquals(i < 1 ? 2 : 3, sky.backend.packs());
        }
    }

    @Test void teleportBeforeWorkerCompletionNeverPublishesAnUnrelatedField() {
        Sky sky = new Sky();
        sky.plan(1000);
        sky.jobs.removeFirst();
        sky.x = 65537;
        sky.jobs.removeFirst().run();
        assertNull(sky.plan(1001));
        assertEquals(0, sky.backend.packs());
        sky.jobs.removeFirst().run();
        var plan = sky.plan(1002);
        assertEquals(sky.x, plan.pack().cameraX);
        assertEquals(1, plan.frame().deckWeight);
        assertNull(plan.frame().previousLayers);
    }

    @Test void travellingPastTheOverlapDoesNotBlendInUncapturedClearAir() {
        Sky sky = new Sky();
        sky.first();
        sky.x = 2400;
        sky.plan(1001);
        sky.jobs.removeFirst().run();
        var ref = mirror(sky.plan(1002));
        var column = new SoftMarchReference.Column();
        ref.column(2624, 32, column);
        assertEquals(1, column.v[2], "a visible column 224 blocks ahead of the new camera");
    }

    @Test void returningInsideACompletedWindowMustNotFadeTheHorizonToMissingColumns() {
        for (int excursion : new int[]{1952, -1952, 2400, -2400}) {
            Sky sky = new Sky();
            sky.distance(64);
            var local = sky.first();
            sky.x = excursion;
            sky.plan(1001);
            sky.jobs.removeFirst().run();
            sky.x = 0;
            // At 1952 even the prompt return pack used to wait for a spurious ten-tick blend.
            // At 2400 let the remote window fully fade in before the local worker completes.
            boolean delayed = Math.abs(excursion) == 2400;
            double dx = -Math.copySign(delayed ? 512 : 912, excursion);
            double length = Math.hypot(dx, 130);
            double initial = mirror(local).march(dx / length, 130 / length, 0, new double[3], new double[1]);
            assertTrue(initial < .05);
            var returned = sky.plan(1002);
            assertEquals(1, sky.jobs.size());
            Runnable refresh = sky.jobs.removeFirst();
            if (!delayed) refresh.run();
            var settled = returned;
            for (int t = 1003; t <= 1011; t++) settled = sky.plan(t);
            var ref = mirror(settled);
            assertEquals(initial, ref.march(dx / length, 130 / length, 0, new double[3], new double[1]), 1e-6);
            assertSame(local.pack(), returned.pack());
            if (delayed) {
                assertSame(local.pack(), settled.pack());
                refresh.run();
                settled = sky.plan(1013);
            }
            assertNotSame(local.pack(), settled.pack());
            assertEquals(0, settled.pack().cameraX);
            assertTrue(sky.jobs.isEmpty());
        }
    }

    @Test void keepUsablePartialFirstSkyAndAcceptRefreshExactlyAtCoverageLimit() {
        Sky cold = new Sky();
        cold.distance(64);
        cold.x = 2400;
        assertNull(cold.plan(1000));
        cold.jobs.removeFirst(); // noise
        cold.jobs.removeFirst().run();
        cold.x = 0;
        assertEquals(2400, cold.plan(1001).pack().cameraX);
        assertEquals(1, cold.jobs.size());
        cold.jobs.removeFirst().run();
        assertEquals(0, cold.plan(1002).pack().cameraX);

        Sky edge = new Sky();
        edge.distance(64);
        edge.first();
        double margin = StyleCScene.SlicedCapture.CAPTURE_MARGIN - SoftFieldPack.BLOCKS_PER_TEXEL;
        edge.x = margin;
        edge.plan(1001);
        edge.jobs.removeFirst().run();
        edge.x = 0;
        assertEquals(margin, edge.plan(1002).pack().cameraX);
    }

    @Test void returningBeforeARefreshFinishesKeepsTheStillValidWindow() {
        Sky sky = new Sky();
        var first = sky.first();
        sky.x = 2400;
        sky.plan(1001);
        sky.x = -200;
        sky.jobs.removeFirst().run();
        var back = sky.plan(1002);
        assertNotNull(back);
        assertSame(first.pack(), back.pack());
        assertEquals(1, sky.jobs.size(), "fresh read requested");
    }

    @Test void aTeleportRecentersAnUnfinishedFirstCaptureBeforeSpendingTheRestOfItsBudget() {
        Sky sky = new Sky();
        sky.backend.captureSliceNanos = 0;
        assertNull(sky.plan(1000));
        sky.jobs.removeFirst();
        sky.x = 65537;
        sky.backend.captureSliceNanos = Long.MAX_VALUE;
        assertNull(sky.plan(1001));
        sky.jobs.removeFirst().run();
        var first = sky.plan(1002);
        assertNotNull(first);
        assertEquals(65537, first.pack().cameraX);
    }

    @Test void edgeIsContinuousAndAtlasBoundariesNeverLeakIntoTheOtherSlab() {
        Sky sky = new Sky();
        sky.detail = CloudDetail.HIGH;
        var plan = sky.first();
        var ref = mirror(plan);
        var column = new SoftMarchReference.Column();
        double last = 1;
        for (int i = 6800; i <= 8192; i++) {
            ref.column(i, 0, column);
            assertTrue(column.edge <= last && last - column.edge < .002);
            last = column.edge;
        }
        assertEquals(0, last);
        for (double x : new double[]{-8192, 8191.999}) {
            for (double z : new double[]{-8192, 8191.999}) {
                ref.column(x, z, column);
                assertArrayEquals(new double[]{200,240,1,2,0,0,0,0}, column.v);
            }
        }
        int at = SoftFieldPack.layerChannel(0, 255, 255, 0);
        var page = StyleCDeckBlend.encode(plan.pack().layers);
        assertEquals(200, Float.float16ToFloat(page[at]));
        assertEquals(1, Float.float16ToFloat(page[at + 3]));
        assertEquals(0, page[at + 4]);
        plan.pack().layers[at + 3] = Float.floatToFloat16(SoftFieldPack.TYPE_CUMULUS);
        page = StyleCDeckBlend.encode(plan.pack().layers);
        for (int i = 0; i < 4; i++) assertEquals(0, page[at + i]);
    }

    @Test void movingAcrossOldViewLimitDoesNotJumpOverhead() {
        Sky sky = new Sky();
        sky.values.lightY = 1;
        sky.first();
        // Recenter while a fresh deck is higher than the previous capture. The
        // eye stays in both fields. Only the far end of the view leaves the old one.
        sky.x = 1471;
        sky.base = 296;
        sky.plan(1001);
        sky.jobs.removeFirst().run();
        sky.plan(1002);
        double last = 200, previousHit = 0, maxStep = 0, maxDepth = 0;
        int missing = 0;
        for (int i = 0; i <= 40; i++) {
            sky.x = 1471 + i * .25;
            var plan = sky.plan(1002 + i * .25);
            var ref = mirror(plan);
            var column = new SoftMarchReference.Column();
            ref.column(plan.camera().x, plan.camera().z, column);
            var hit = new double[1];
            double opacity = 1 - ref.march(0, 1, 0, new double[3], hit);
            assertEquals(1, column.v[2], 1e-6);
            assertEquals(1, opacity, .02);
            assertEquals(plan.frame().deckWeight, plan.field().v[CloudMarchFieldUniform.OFFSET_DECK_PULL / 4 + 2], 1e-6);
            assertTrue(column.v[0] >= last);
            maxStep = Math.max(maxStep, column.v[0] - last);
            if (hit[0] == 0) missing++;
            if (hit[0] > 0 && previousHit > 0) maxDepth = Math.max(maxDepth, Math.abs(hit[0] - previousHit));
            previousHit = hit[0];
            last = column.v[0];
        }
        System.out.printf("Overhead max base step %.4f, valid hit step %.2f, missing hits %d%n", maxStep, maxDepth, missing);
        assertEquals(0, missing);
        assertEquals(296, last, 1e-6);
        assertTrue(maxStep <= 4 && maxDepth <= 6);
    }

    @Test void outgoingPageFadesBeforeAnUncapturedColumnCanEnterView() {
        Sky sky = new Sky();
        sky.values.lightY = 1;
        sky.first();
        sky.x = -1472;
        sky.cover = 0;
        sky.plan(1001);
        sky.jobs.removeFirst().run();
        double previous = 1, drop = 0;
        for (int i = 0; i <= 36; i++) {
            sky.x = -1472 - i;
            var plan = sky.plan(1002 + i * .125);
            var ref = mirror(plan);
            var column = new SoftMarchReference.Column();
            ref.column(plan.camera().x, plan.camera().z, column);
            double cover = column.v[2];
            assertTrue(cover <= previous + 1e-6);
            drop = Math.max(drop, previous - cover);
            previous = cover;
            if (i == 16) {
                // Reverse, then return in the same game tick. Do not unwind the blend.
                sky.x += 12;
                assertEquals(1 - cover, sky.plan(1004).frame().deckWeight, 1e-6);
            }
            if (i >= 32) assertNull(plan.frame().previousLayers);
        }
        System.out.printf("Exiting page max cover drop %.6f%n", drop);
        assertEquals(0, previous);
        assertTrue(drop < .07);
    }

    @Test void denseDeckHasDepthEvenWhenNoSingleVoxelIsOpaque() {
        for (float cover : new float[]{0, .5f, .95f, 1}) {
            Sky sky = new Sky();
            sky.values.lightY = 1;
            sky.x = 1481;
            sky.base = 296;
            sky.cover = cover;
            var ref = mirror(sky.first());
            var hit = new double[1];
            double alpha = 1 - ref.march(0, 1, 0, new double[3], hit);
            System.out.printf("Stationary cover %.2f alpha %.6f depth %.2f%n", cover, alpha, hit[0]);
            assertEquals(cover, alpha, .016);
            if (cover == 1) assertTrue(hit[0] >= 190 && hit[0] <= 220);
            else assertEquals(0, hit[0]);
        }
    }

    @Test void rainAloneDoesNotWriteCloudDepth() {
        Sky sky = new Sky();
        sky.cover = 0;
        sky.values.fadeEnd = 4096;
        var p = sky.first();
        var bubbles = SoftFieldPack.newBubbleTexture();
        var storms = SoftStormPack.newStormTexture();
        var cell = new CloudCell(7, CloudCell.KIND_THUNDER, 1, 2000, 0, 0, 0, 1200, .5, 20, .01, 1,
                400, 800, 790, 650, 790, 1800, 1, 0);
        StyleCScene.packStorms(List.of(cell), 0, 0, 0, 90, 0, 0, 0, 63, null, bubbles, storms, null);
        SoftStormPack.packShaft(storms, 0, 2000, 0, 2200, 1, 63, 400, 0, 7);
        var fields = new SoftMarchReference.Fields(p.pack().layers, p.pack().records, bubbles, storms, null);
        var fr = p.frame();
        fr.slabLowest = fr.fieldYMin = 63;
        fr.fieldYMax = 840;
        fr.stepCap = 1000;
        var ref = new SoftMarchReference(fields, fr, p.camera(), 1, 1);
        double[] hit = new double[1];
        double alpha = 1 - ref.march(1, 0, 0, new double[3], hit);
        System.out.printf("Rain shaft alpha %.6f depth %.2f%n", alpha, hit[0]);
        assertTrue(alpha > .97);
        assertEquals(0, hit[0]);
    }
}
