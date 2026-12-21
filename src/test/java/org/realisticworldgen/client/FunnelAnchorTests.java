package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.client.clouds.FunnelGeometryE;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class FunnelAnchorTests {
    private static WeatherFrame pair(int step, double reach, int count, double top) {
        var grid = new AtmosGrid(1, 16, 512, 1, 8192, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var v = new Tornado();
        v.id = 17;
        v.funnelReach = reach;
        v.v = v.vPeak = 58;
        v.baseY = 253;
        v.life = 2400;
        v.age = 30;
        v.rc = 16;
        v.stage = Tornado.Stage.FORMING;
        state.tornadoes.add(v);
        for (int i = 0; i < count; i++) {
            var c = new ConvectiveCell();
            c.id = 42 + i;
            c.kind = ConvectiveCell.Kind.SUPERCELL;
            c.x = 155 + i;
            c.z = -119;
            c.r = 613;
            c.baseY = 253;
            c.topY = top;
            c.elY = 400;
            c.life = 2400;
            state.cells.add(c);
        }
        return FrameQuantizer.build(state, new AtmosDiagnostics(grid.count()), grid, 847, 0, 0, 0);
    }

    private static VortexFeed.Item sample(VortexFeed feed, int tick, WeatherFrame frame) {
        feed.update(tick, frame, frame, 0, -460, tick * 100, WeatherSampler::vortices);
        return feed.items().getFirst();
    }

    @Test void knotInsideYoungTowerWithoutMovingTrackOrDelayingGrowth() {
        var it = sample(new VortexFeed(), 1, pair(1, .03, 1, 275));
        var p = new FunnelGeometry.Params();
        p.stage = it.stage;
        p.cx = it.ax;
        p.cz = it.az;
        p.rc = it.rc;
        p.reach = it.reach;
        p.baseY = it.baseY;
        p.camZ = -460;
        var before = new FunnelGeometry.Scene();
        FunnelGeometryE.build(p, before);
        it.applyRoot(p, 1);
        assertEquals(it.ax, p.cx);
        assertEquals(it.az, p.cz);
        var after = new FunnelGeometry.Scene();
        FunnelGeometryE.build(p, after);
        var wall = after.layers[FunnelGeometry.WALL];
        assertTrue(wall.quads > 0);
        assertTrue(before.layers[FunnelGeometry.WALL].quads > 0);
        for (int i = 0; i < wall.quads * 4; i++) {
            assertTrue(Math.hypot(wall.x[i] - 155, wall.z[i] - 460 + 119) < 90);
        }
        p.reach = .019;
        var empty = new FunnelGeometry.Scene();
        FunnelGeometryE.build(p, empty);
        assertEquals(0, empty.layers[FunnelGeometry.WALL].quads);
    }

    @Test void parentLossDoesNotJumpAndNoOffsetsLeakToContactOrRejoin() {
        var feed = new VortexFeed();
        var it = sample(feed, 1, pair(1, .025, 1, 275));
        var p = new FunnelGeometry.Params();
        it.applyRoot(p, 1);
        double x = p.rootX;
        assertTrue(x > 90);
        assertSame(it, sample(feed, 2, pair(2, .08, 0, 275)));
        it.applyRoot(p, 0);
        assertEquals(x, p.rootX, 1e-9);
        it.applyRoot(p, .5f);
        double mid = p.rootX;
        it.applyRoot(p, 1);
        assertTrue(x > mid && mid > p.rootX && p.rootX > 0);
        it.touchdown = true;
        it.applyRoot(p, 1);
        assertEquals(0, Math.hypot(p.rootX, p.rootZ));
        sample(feed, 3, pair(3, .8, 0, 275)).applyRoot(p, 1);
        assertEquals(0, Math.hypot(p.rootX, p.rootZ));
        feed.clear();
        sample(feed, 4, pair(4, .03, 0, 275)).applyRoot(p, 1);
        assertEquals(0, Math.hypot(p.rootX, p.rootZ));
    }

    @Test void noLateCaptureOrGuessingBetweenTowers() {
        for (var frame : new WeatherFrame[]{pair(1, .03, 0, 275), pair(1, .03, 2, 275),
                pair(1, .03, 1, 400), pair(1, .2, 1, 275)}) {
            var feed = new VortexFeed();
            var p = new FunnelGeometry.Params();
            sample(feed, 1, frame).applyRoot(p, 1);
            assertEquals(0, Math.hypot(p.rootX, p.rootZ));
            sample(feed, 2, pair(2, .08, 1, 275)).applyRoot(p, 1);
            assertEquals(0, Math.hypot(p.rootX, p.rootZ));
        }
    }
}