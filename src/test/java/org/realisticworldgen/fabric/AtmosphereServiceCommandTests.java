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

    @Test void commandAfterJumpKeepsItsArrivalBeforeTheTickCallbackAndAcrossASave() {
        var e = running();
        long arrival = TICK + 48000;
        assertTrue(e.inject(STORM, arrival).accepted());
        // The worker is still at the old tick. Saving must not splice this into that old step.
        byte[] bytes = e.encodeFinal();
        var parts = AtmosCodec.decode(bytes, SOURCE).parts();
        assertTrue(parts.next().newPerturbations().isEmpty());
        assertEquals(arrival / 100 + 2, parts.journal().getFirst().applyStep);
        var restored = engine(bytes);
        settle(restored);
        restored.offer(arrival, arrival, WeatherClock.Observation.JUMPED, 1000);
        settle(restored);
        assertTrue(restored.state().perturbations.isEmpty());
        restored.offer(arrival + 100, arrival + 100, WeatherClock.Observation.NORMAL, 1100);
        settle(restored);
        assertEquals(1, restored.state().perturbations.size());
        assertEquals(parts.journal().getFirst().id, restored.state().perturbations.getFirst().id);
        assertTrue(restored.journalView().isEmpty());
    }

    @Test void commandsStayOnTheirOwnSidesOfTheSameTickJump() {
        var e = running();
        long after = TICK + 5300;
        assertTrue(e.inject(STORM, TICK).accepted());
        assertTrue(e.inject(STORM, after).accepted());
        assertTrue(e.inject(STORM, after).accepted());
        var journal = AtmosCodec.decode(e.encodeFinal(), SOURCE).parts().journal();
        assertEquals(3, journal.size());
        assertEquals(TICK / 100 + 2, journal.get(0).applyStep);
        assertEquals(after / 100 + 2, journal.get(1).applyStep);
        assertEquals(journal.get(1).applyStep, journal.get(2).applyStep);
        assertTrue(journal.get(0).id < journal.get(1).id && journal.get(1).id < journal.get(2).id);
    }

    @Test void backwardTimeAndMidnightUseThePhysicalClock() {
        var policy = WeatherClock.Policy.climatology(1280);
        var source = new WeatherClock.Source(1, 2, 3, 4);
        var start = WeatherClock.initial(policy, source, 23999, 1000);
        var midnight = WeatherClock.advance(policy, source, start, 24000, 1001).state();
        var rewind = WeatherClock.advance(policy, source, midnight, 100, 1001).state();
        assertEquals(24000, rewind.targetWeatherTick());
        var e = running();
        assertTrue(e.inject(STORM, start.targetWeatherTick()).accepted());
        assertTrue(e.inject(STORM, midnight.targetWeatherTick()).accepted());
        assertTrue(e.inject(STORM, rewind.targetWeatherTick()).accepted());
        var journal = AtmosCodec.decode(e.encodeFinal(), SOURCE).parts().journal();
        assertEquals(241, journal.get(0).applyStep);
        assertEquals(242, journal.get(1).applyStep);
        assertEquals(242, journal.get(2).applyStep);
    }
}
