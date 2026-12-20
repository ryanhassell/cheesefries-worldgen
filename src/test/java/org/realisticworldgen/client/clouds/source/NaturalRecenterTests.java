package org.realisticworldgen.client.clouds.source;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosMicrophysics;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import org.realisticworldgen.planet.atmosphere.FarWindow;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.WindowCodec;
import org.realisticworldgen.planet.atmosphere.WindowSchedule;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Stationary synthetic weather carried by real Core windows. No Minecraft world, transport latency or GPU. */
public class NaturalRecenterTests {
    private static final int NEAR = 224, OVERLAP = 3584, FAR = 4480, Z = 224;
    private static final List<Integer> POINTS = List.of(NEAR, -OVERLAP, OVERLAP, FAR, OVERLAP - 32);

    @Test void decodedFramesSwitchOneTickApartAtTheActivePairBoundary() {
        var feed = new RollOver();
        var cameraBefore = capture(feed, -.5);
        var before = capture(feed, .5);
        assertEquals(cameraBefore, before, "camera movement alone at fixed world points");
        assertEquals(.99, feed.timeline.pair().alpha(), 1e-8);
        feed.move();
        assertEquals(0, feed.timeline.pair().alpha(), 1e-8);
        var after = capture(feed, .5);
        for (int x : POINTS) {
            var delta = report("decoded", x, before, after);
            if (x == NEAR || x == FAR) delta.check(0, 0);
            for (var frame : List.of(before, after)) {
                var p = frame.get(POINTS.indexOf(x));
                assertTrue(p.sourceY > 120 && p.sourceCover > .4 && p.sourceCover <= 1);
                assertEquals(p.sourceY, p.sceneY, 2, "A/B interpolated base at " + x);
                assertEquals(p.sourceCover, p.sceneCover, .02, "A/B interpolated cover at " + x);
            }
        }
    }

    @Test void equalAndOffsetModelsSeparateTheWindowWeightFromWeatherEvolution() {
        for (boolean mismatch : new boolean[]{false, true}) {
            var feed = new RollOver(mismatch, false);
            var before = capture(feed, -.5);
            feed.move();
            var after = capture(feed, .5);
            for (int x : new int[]{NEAR, -OVERLAP, OVERLAP, FAR}) {
                var delta = report(mismatch ? "offset" : "matched", x, before, after);
                // At +3584 the two-cell smoothstep's near weight goes from 5/32 to 27/32, reversed at -3584.
                double change = mismatch && Math.abs(x) == OVERLAP ? Math.signum(x) * (5 - 27) / 32.0 : 0;
                delta.check(change * 50, change * .16);
            }
        }
    }

    @Test void sentinelInTheOverlapOnlyReducesCoverOnEitherSideOfRollover() {
        var feed = new RollOver(false, true);
        var before = capture(feed, -.5);
        feed.move();
        var after = capture(feed, .5);
        int edge = OVERLAP - 32;
        report("sentinel", edge, before, after).check(0, 0);
        for (var frame : List.of(before, after)) {
            // Midway between a cloudy column and a clear one, the only valid base is the cloudy column's.
            var p = frame.get(POINTS.indexOf(edge));
            assertEquals(feed.base(OVERLAP - 64, Z), p.sceneY, 1e-4);
            assertEquals(feed.cover(OVERLAP - 64, Z) / 2, p.sceneCover, 1e-6);
            frame.get(POINTS.indexOf(OVERLAP)).check(CloudGeometry.SEA_Y, 0);
        }
    }

    private record Reading(double sourceY, double sourceCover, double sceneY, double sceneCover) {
        void check(double y, double cover) {
            assertEquals(y, sourceY, 1e-4);
            assertEquals(y, sceneY, 1e-4);
            assertEquals(cover, sourceCover, 1e-6);
            assertEquals(cover, sceneCover, 1e-6);
        }
    }

    private static List<Reading> capture(RollOver feed, double cameraX) {
        var source = feed.source();
        var view = new SceneSnapshot.View(cameraX, 90, 256, (long) feed.tick(), 6000, 4608, 4608, null, null, null);
        var tiles = POINTS.stream().map(x -> SkyTileGrid.tileOf(0, x, Z)).distinct().toList();
        long near = source.sampleCalls(), far = source.farReads();
        var scene = SceneSnapshot.capture(source, view, tiles, GroundSnapshot.EMPTY, List.of());
        assertTrue(source.sampleCalls() - near <= 1 + 2 * tiles.size() * 13 * 13);
        assertTrue(source.farReads() - far <= 2 * tiles.size() * 13 * 13);
        return POINTS.stream().map(x -> {
            var direct = new LayerStack();
            var interpolated = new LayerStack();
            source.layers(x, Z, Double.NaN, direct);
            assertTrue(scene.layers(0, x, Z, interpolated));
            return new Reading(direct.lowBaseY, direct.lowCover, interpolated.lowBaseY, interpolated.lowCover);
        }).toList();
    }

    private static Reading report(String caseName, int x, List<Reading> before, List<Reading> after) {
        var a = before.get(POINTS.indexOf(x));
        var b = after.get(POINTS.indexOf(x));
        var delta = new Reading(b.sourceY - a.sourceY, b.sourceCover - a.sourceCover,
                b.sceneY - a.sceneY, b.sceneCover - a.sceneCover);
        System.out.printf(Locale.ROOT, "recenter %s x=%d z=%d source Y/cover %.4f/%.6f -> %.4f/%.6f (%+.4f/%+.6f)"
                        + " A/B %.4f/%.6f -> %.4f/%.6f (%+.4f/%+.6f)%n",
                caseName, x, Z, a.sourceY, a.sourceCover, b.sourceY, b.sourceCover, delta.sourceY, delta.sourceCover,
                a.sceneY, a.sceneCover, b.sceneY, b.sceneCover, delta.sceneY, delta.sceneCover);
        return delta;
    }

    /** Shared with Style C. The no-argument constructor samples the decoded weather, the controls isolate the blend. */
    public static final class RollOver implements AtmosphereCloudSource.Feed {
        private final WindowSchedule.State sender = new WindowSchedule.State();
        private final AtmosphereTimeline timeline = new AtmosphereTimeline();
        private final AtmosphereCloudSource source = new AtmosphereCloudSource(this);
        private final boolean packets, mismatch, sentinel;

        public RollOver() { this(true, false, false); }

        public RollOver(boolean mismatch, boolean sentinel) { this(false, mismatch, sentinel); }

        private RollOver(boolean packets, boolean mismatch, boolean sentinel) {
            this.packets = packets;
            this.mismatch = mismatch;
            this.sentinel = sentinel;
            send(1000, 12, -.5); // join with the published triple
            advance(1000, -.5);
            assertFalse(WindowSchedule.plan(sender, "sky", sourceId(), 12, 1099, 0, .5, 256).send());
            send(1100, 13, .5); // natural next step, no teleport or resend
            advance(1199, .5);
            assertEquals(12, nearWindowIdentity().step());
            assertEquals(7, nearWindowIdentity().originX());
        }

        public AtmosphereCloudSource source() { return source; }

        public void move() {
            advance(1200, .5);
            assertEquals(13, nearWindowIdentity().step());
            assertEquals(8, nearWindowIdentity().originX());
        }

        private void advance(long game, double x) {
            var probe = new AtmosphereTimeline.Probe(x, 90, 256, 63);
            timeline.advance(game, probe, probe);
            assertEquals(game, timeline.weatherTick(0));
        }

        // AtmospherePackets.sendFrames selects a column from the player position once per send, using the ahead frame.
        private void send(long game, int aheadStep, double playerX) {
            var plan = WindowSchedule.plan(sender, "sky", sourceId(), aheadStep, game, 0, playerX, 256);
            assertTrue(plan.send() && plan.far());
            assertEquals(game == 1000, plan.resend());
            WeatherFrame ahead = frame(aheadStep);
            int cx = ahead.globalColumnOf(playerX), cz = ahead.globalRowOf(256);
            assertEquals(playerX < 0 ? -256 : 256, ahead.blockX(cx));
            for (long step = Math.max(aheadStep - 2, plan.minStep()); step <= aheadStep; step++) {
                WeatherFrame f = step == aheadStep ? ahead : frame(step);
                WeatherFrame near = sender.packetWindow(f, cx, cz);
                var bytes = WindowCodec.encode(near, FarWindow.of(f, cx, cz), new WindowCodec.Clock(game, game, 1));
                var window = WindowCodec.decode(bytes);
                assertEquals(17, window.near().cellsX());
                assertEquals(17, window.near().cellsZ());
                assertEquals(512, window.near().cellWidth());
                timeline.offerWindow(game, window);
                sender.sentWindow(near);
            }
        }

        // A sloping band of drier air. The 512-block grid resolves it better than the 2048-block far grid.
        private WeatherFrame frame(long step) {
            var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
            var state = new AtmosState(step, 1, grid.count());
            var d = new AtmosDiagnostics(grid.count());
            for (int i = 0; i < grid.count(); i++) {
                double x = (grid.x(i) + .5) * grid.cellWidth() - grid.side() / 2.0;
                double z = (grid.z(i) + .5) * grid.cellWidth() - grid.side() / 2.0;
                double band = Math.max(0, 1 - Math.abs(x - 3328 + .5 * (z - 256)) / 768);
                state.ts[i] = 16;
                d.hMeanY[i] = 63;
                d.rh[i] = (float) (.76 - .15 * band);
                d.lcl[i] = (float) (38 + 32 * band);
                d.el[i] = 180;
                d.lowType[i] = AtmosMicrophysics.LowType.STRATOCUMULUS;
                d.cloudLow[i] = (float) (.84 - .20 * band);
            }
            return FrameQuantizer.build(state, d, grid, sourceId(), .25f, .5f, 0);
        }

        public boolean ready() { return timeline.ready(); }
        public long sourceId() { return 1; }
        public double tick() { return packets ? timeline.weatherTick(0) : 1200; }
        public double driftX() { return 0; }
        public double driftZ() { return 0; }
        public void cells(double x, double z, double radius, List<CellView> out) {}
        public void steering(double x, double z, double[] out) { out[0] = out[1] = 0; }

        // Mirror AtmosphereView.newest and AtmosphereCloudFeed.nearExtent. The active pair can lag receipt.
        public WeatherFrame nearWindowIdentity() { return timeline.pair().b(); }
        public boolean nearExtent(double[] out) {
            WeatherFrame f = nearWindowIdentity();
            out[0] = f.blockX(f.originX()) - f.cellWidth() / 2;
            out[1] = f.blockZ(f.originZ()) - f.cellWidth() / 2;
            out[2] = out[0] + f.cellsX() * f.cellWidth();
            out[3] = out[1] + f.cellsZ() * f.cellWidth();
            out[4] = f.cellWidth();
            return true;
        }

        private double cover(double x, double z) {
            return sentinel && x >= OVERLAP ? 0 : .72 + (x + .5 * z) / 131072;
        }

        private double base(double x, double z) { return 200 + (x + .5 * z) / 256; }

        public boolean sample(double x, double y, double z, double groundY, WeatherSample out) {
            if (packets) {
                timeline.sampleAt(x, y, z, groundY, 0, out);
                return true;
            }
            // Cancel the near-only texture in the controls so a matched field matches after source sampling.
            double cover = cover(x, z);
            out.cloudLow = (float) (cover / WeatherSampler.staticTextureMultiplier(sourceId(), x, z, 0, 0));
            out.lowType = LayerStack.STRATOCUMULUS;
            out.lowBaseY = (float) base(x, z);
            out.lowTopY = (float) (out.lowBaseY + 10 + 50 * cover);
            return true;
        }

        public boolean farAt(double x, double z, double[] out) {
            if (packets) return FarWindowGather.gather(timeline.far(0), nearWindowIdentity(), x, z, out);
            double cover = cover(x, z);
            out[0] = mismatch && cover > 0 ? cover + .16 : cover;
            out[1] = out[2] = out[3] = 0;
            out[4] = (base(x, z) + (mismatch ? 50 : 0) - 63 - CloudGeometry.CLOUD_LIFT) / 2;
            out[5] = 63;
            return true;
        }
    }
}
