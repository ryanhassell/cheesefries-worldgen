package org.realisticworldgen.client;

import net.minecraft.server.level.ParticleStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class WrappedCurtainTests {
    @AfterEach void clear() {
        AtmosphereView.forget();
        DistantStormView.forget();
    }

    private static Air.State scene(boolean wrap, int x, int z, int cx, int cz) {
        var topology = wrap ? PlanetConfig.Topology.WRAPPED : PlanetConfig.Topology.BOUNDED;
        var grid = new AtmosGrid(1, 32, 512, 8, 16384, topology);
        var state = new AtmosState(20, 100, grid.count());
        var cell = new ConvectiveCell();
        cell.id = 17;
        cell.x = cx;
        cell.z = cz;
        cell.r = 320;
        cell.life = 2400;
        cell.age = 1100;
        cell.stage = ConvectiveCell.Stage.MATURE;
        cell.baseY = 230;
        cell.topY = cell.elY = 620;
        state.cells.add(cell);
        var diag = new AtmosDiagnostics(grid.count());
        diag.setCoreRate(cell.id, 3 * WeatherSampler.P0);
        var full = FrameQuantizer.build(state, diag, grid, 847, .25f, .5f, 0);
        var near = WeatherFrame.packetWindow(full, full.globalColumnOf(x), full.globalRowOf(z));
        var packet = WindowCodec.encode(near, null, new WindowCodec.Clock(2000, full.tick(), 1));
        var timeline = new AtmosphereTimeline();
        assertTrue(timeline.tryOfferWindow(2000, WindowCodec.decode(packet)));
        var eye = new AtmosphereTimeline.Probe(x, 72, z, 70);
        timeline.advance(2000, eye, eye);
        var now = timeline.advance(2060, eye, eye);
        assertTrue(now.ready());
        assertEquals(1, now.cells().size());
        var air = new Air.State();
        air.x = x;
        air.y = 72;
        air.z = z;
        air.time = now.gameTime();
        air.particles = ParticleStatus.ALL;
        AtmosphereView.publishForTest(now, x, 72, z);
        return air;
    }

    @Test void identicalApproachesHaveIdenticalFogAndCurtainBids() {
        var control = scene(true, 0, 0, 160, -120);
        var reference = DistantStormView.cues(control);
        double gloom = DistantStormGloom.strength(reference, 0, 0, 0);
        double bid = new DistantStorms().want(control);
        assertTrue(gloom > 0 && bid > 0);
        var air = scene(true, 8100, -8100, -8124, 8164);
        var cues = DistantStormView.cues(air);
        assertEquals(1, cues.size());
        assertSame(cues, DistantStormView.cues(air));
        assertEquals(8260, cues.getFirst().x());
        assertEquals(-8220, cues.getFirst().z());
        assertEquals(gloom, DistantStormGloom.strength(cues, air.x, air.z, 0));
        assertEquals(bid, new DistantStorms().want(air));
        air.particles = ParticleStatus.MINIMAL;
        assertEquals(0, new DistantStorms().want(air));
        assertEquals(-8124, AtmosphereView.player().cells().getFirst().x);
    }

    @Test void crossingTheSeamDoesNotSwitchOffAnApproachingCurtain() {
        // The server allows eight blocks beyond the map edge before the crossing.
        var air = scene(true, 8199, 0, -7992, 0);
        var before = DistantStormView.cues(air);
        air.x = org.realisticworldgen.fabric.PlanetWrapping.wrap(8200, 16384);
        assertEquals(-8184, air.x);
        var after = DistantStormView.cues(air);
        assertEquals(1, after.size());
        assertEquals(1, before.size());
        assertEquals(193, before.getFirst().x() - 8199);
        assertEquals(192, after.getFirst().x() - air.x);
    }

    @Test void distanceLimitsAndBoundedPlanetsStayIntact() {
        assertTrue(DistantStormView.cues(scene(false, 8100, 0, -8100, 0)).isEmpty());
        assertTrue(DistantStormView.cues(scene(true, 8144, 0, -8145, 0)).isEmpty());
        assertTrue(DistantStormView.cues(scene(true, 8100, 0, -7723, 0)).isEmpty());
        assertEquals(1, DistantStormView.cues(scene(false, 0, 0, 96, 0)).size());
        assertEquals(1, DistantStormView.cues(scene(true, 1, 0, 561, 0)).size());
    }
}
