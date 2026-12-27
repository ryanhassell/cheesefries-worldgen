package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WeatherClock;

import static org.junit.jupiter.api.Assertions.*;

class AtmospherePublicationTests {
    @Test void publishedControllerTracksEveryBracketIncludingTheLastNonzeroCell() {
        var model = new PlanetModel(847L,
                new PlanetConfig(8192, 64, 16, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
        var first = new AtmosphereService.Input(0, 0, WeatherClock.Observation.NORMAL, 0, 0);
        var engine = new AtmosphereService.Engine("publication", model, 847, 847, null, first, 1);
        assertTrue(engine.turn()); // climatology
        assertTrue(engine.turn()); // first regional step
        assertTrue(engine.turn()); // first bracket
        var initial = engine.snapshot().controller();
        for (float k : initial.multiplier()) assertEquals(1f, k);
        assertTrue(engine.turn()); // next committed state before publication
        var state = engine.state();
        int last = state.count() - 1;
        state.lnK[last] = .5f;
        engine.offer(100, 100, WeatherClock.Observation.NORMAL, 100);
        assertTrue(engine.turn());
        var published = engine.snapshot().controller();
        assertEquals(100, engine.snapshot().publishedBracketTick());
        assertTrue(published.multiplier()[last] > 1);
        assertEquals(1f, initial.multiplier()[last]);
        var terrain = engine.stepper().statics();
        var grid = terrain.grid();
        var topo = terrain.topology();
        for (int i = 0; i <= last; i++) {
            double x = topo.blockX(grid.x(i)), z = topo.blockZ(grid.z(i));
            assertEquals((float) engine.stepper().ledger().kAt(state, x, z), published.multiplier()[i]);
        }
        assertTrue(engine.turn());
        engine.offer(200, 200, WeatherClock.Observation.NORMAL, 200);
        assertTrue(engine.turn());
        assertEquals(200, engine.snapshot().publishedBracketTick());
        var next = engine.snapshot().controller();
        assertNotSame(initial.multiplier(), next.multiplier());
        assertTrue(published.multiplier()[last] > 1);
        for (int i = 0; i <= last; i++) {
            assertEquals(1f, next.multiplier()[i]);
            double annual = terrain.pAnn(i);
            double years = annual > 0 ? engine.state().deficit[i] / annual : 0;
            assertEquals((float) years, next.deficitYears()[i]);
        }
    }
}
