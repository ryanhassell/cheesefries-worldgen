package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.*;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FunnelSeamTests {
    private static WeatherFrame sample(int step, boolean z, boolean forming) {
        var grid = new AtmosGrid(1, 32, 512, 8, 16384, PlanetConfig.Topology.WRAPPED);
        var state = new AtmosState(step, 100, grid.count());
        var t = new Tornado();
        t.id = 303;
        t.v = t.vPeak = 92;
        t.rc = 80;
        t.baseY = 256;
        t.funnelReach = forming ? .03 : 1;
        t.touchdown = !forming;
        t.stage = forming ? Tornado.Stage.FORMING : Tornado.Stage.MATURE;
        t.age = forming ? 30 : 800 + (step - 20) * 100;
        t.life = 4800;
        t.birthTick = 1200;
        double coordinate = step == 20 ? 8152 : -8152;
        if (z) {
            t.z = coordinate;
            t.vz = 16;
        } else {
            t.x = coordinate;
            t.vx = 16;
        }
        state.tornadoes.add(t);
        if (forming) {
            var c = new ConvectiveCell();
            c.id = 203;
            c.kind = ConvectiveCell.Kind.SUPERCELL;
            c.x = -8060;
            c.vx = 16;
            c.r = 640;
            c.baseY = 256;
            c.topY = 280;
            c.elY = 400;
            c.life = 2400;
            state.cells.add(c);
        }
        return FrameQuantizer.build(state, new AtmosDiagnostics(grid.count()), grid, 203, 0, .36f, 0);
    }

    @Test void movingAxisAndMovingObserverUseTheSameImageAcrossBothSeams() {
        for (boolean z : new boolean[]{false, true}) {
            var feed = new VortexFeed();
            var a = sample(20, z, false);
            var b = sample(21, z, false);
            for (int i = 49; i <= 52; i++) {
                double eye = i <= 50 ? 7832 : -8180;
                feed.update(i, a, b, z ? 0 : eye, z ? eye : 0, a.tick() + i, WeatherSampler::vortices);
                var item = feed.items().getFirst();
                assertTrue(Math.hypot(item.ax - item.prevAx, item.az - item.prevAz) < 5);
                assertTrue(item.distance < 400);
                if (i == 50) {
                    assertTrue(item.distance > 320);
                    assertTrue(RankineProfile.tangential(item.distance, item.vmax, item.rc) > 30);
                }
                assertEquals(0, FunnelGeometryE.tierOf(item.distance));
                assertEquals(1, FunnelGeometry.distanceFade(item.distance));
            }
        }
    }

    @Test void youngParentAcrossTheSeamStillAnchorsTheLowering() {
        var feed = new VortexFeed();
        var frame = sample(20, false, true);
        feed.update(0, frame, frame, 7832, 0, frame.tick(), WeatherSampler::vortices);
        var p = new FunnelGeometry.Params();
        feed.items().getFirst().applyRoot(p, 1);
        assertTrue(p.rootX > 50 && p.rootX < 200);
    }

    private static CloudCell parent(long id, double x) {
        return new CloudCell(id, CloudCell.KIND_SUPERCELL, 1, x, 0, 0, 0, 800, .5, 27,
                .001, 6, 256, 650, 650, 620, 650, 1200, 1, 0);
    }

    @Test void incomingNeighbourCannotFlashAWholeDistantFunnelAtItsRim() {
        var p = new FunnelGeometry.Params();
        p.camX = -6000;
        var first = parent(10, 320);
        double last = 0;
        for (int x = 801; x >= 320; x--) {
            var next = parent(11, x);
            double factor = FunnelDeck.distantCoverage(p, 6000, 2048, List.of(first, next));
            assertEquals(factor, FunnelDeck.distantCoverage(p, 6000, 2048, List.of(next, first)));
            assertTrue(factor >= last && factor - last < .004);
            last = factor;
        }
        assertEquals(1, last);
    }
}
