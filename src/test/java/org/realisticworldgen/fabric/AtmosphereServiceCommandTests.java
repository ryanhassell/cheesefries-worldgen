package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.atmosphere.AtmosCodec;
import org.realisticworldgen.planet.atmosphere.Perturbation;
import org.realisticworldgen.fabric.AtmosphereService.Engine;
import static org.junit.jupiter.api.Assertions.*;

class AtmosphereServiceCommandTests {
    private static final long TICK = 6000, SOURCE = 0x5EED_0847L;
    private static final PlanetModel MODEL = new PlanetModel(847L,
            new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));

    private static Engine engine(byte[] save) {
        var first = new AtmosphereService.Input(TICK, TICK, WeatherClock.Observation.NORMAL, 1000, TICK);
        var e = new Engine("test", MODEL, 847L, SOURCE, save, first, 1);
        return e;
    }

    private static void settle(Engine e) {
        for (int i = 0; i < 2000; ++i) if (!e.turn()) {
            assertEquals(Engine.Phase.RUN, e.phase());
            return;
        }
        fail("engine never settled");
    }


    private static final AtmosphereService.Request STORM =
            new AtmosphereService.Request(Perturbation.Kind.STORM, 3000, 5000, 1.0, 6000, true);

    private static Engine running() {
        var e = engine(null);
        settle(e);
        return e;
    }

    @Test void shutdownIncludesLedgerAcknowledgements() {
        var e = running();
        assertTrue(e.registerConsumer("weather_test", 0));
        assertTrue(e.acknowledgeConsumer("weather_test", 100));
        var restored = engine(e.encodeFinal());
        settle(restored);
        assertEquals(100L, restored.workerLedger().store().consumersSnapshot().get("weather_test"));
    }

    @Test void shutdownIncludesAcceptedCommandsBeforeTheNextTurn() {
        var e = running();
        assertTrue(e.inject(STORM).accepted());
        var parts = AtmosCodec.decode(e.encodeFinal(), SOURCE).parts();
        assertEquals(1, parts.journal().size());
        assertEquals(parts.journal().getFirst().id, parts.next().newPerturbations().getFirst().id);
        assertEquals(1, AtmosCodec.decode(e.encodeFinal(), SOURCE).parts().journal().size());
    }

    @Test void resetAfterReloadAlsoClearsTheUnstartedInput() {
        var e = running();
        assertTrue(e.inject(STORM).accepted());
        settle(e);
        byte[] bytes = e.encodeFinal();
        assertEquals(1, AtmosCodec.decode(bytes, SOURCE).parts().next().newPerturbations().size());
        var restored = engine(bytes);
        settle(restored);
        assertTrue(restored.requestReset().accepted());
        settle(restored);
        assertTrue(restored.journalView().isEmpty());
        restored.offer(TICK + 200, TICK + 200, WeatherClock.Observation.NORMAL, 1200);
        settle(restored);
        assertTrue(restored.state().perturbations.isEmpty(), "reset storm returned");
    }

    @Test void catchUpDoesNotSpendAStormInThePast() {
        var e = running();
        long arrival = TICK + 48000;
        e.offer(arrival, arrival, WeatherClock.Observation.JUMPED, 1010);
        assertTrue(e.inject(STORM).accepted());
        e.offer(arrival + 300, arrival + 300, WeatherClock.Observation.NORMAL, 1310);
        assertTrue(e.turn());
        var parts = AtmosCodec.decode(e.encodeFinal(), SOURCE).parts();
        assertEquals(1, parts.journal().size());
        assertEquals(arrival / 100 + 2, parts.journal().getFirst().applyStep);
        settle(e);
        assertEquals(1, e.state().perturbations.size());
    }

    @Test void restoredFastInputReservesItsEntireSpan() {
        var e = running();
        e.offer(TICK + 200, TICK + 200, WeatherClock.Observation.NORMAL, 1200);
        settle(e);
        long open = e.state().step;
        assertEquals(0, open % 4);
        e.offer(TICK + 48000, TICK + 48000, WeatherClock.Observation.JUMPED, 1210);
        byte[] bytes = e.encodeFinal();
        assertEquals(400, AtmosCodec.decode(bytes, SOURCE).parts().next().span());
        var restored = engine(bytes);
        assertTrue(restored.turn());
        assertTrue(restored.inject(STORM).accepted());
        assertTrue(restored.turn());
        var parts = AtmosCodec.decode(restored.encodeFinal(), SOURCE).parts();
        assertEquals(open + 4, parts.journal().getFirst().applyStep);
    }
}
