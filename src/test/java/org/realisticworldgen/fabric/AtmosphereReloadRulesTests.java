package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.atmosphere.AtmosCodec;
import org.realisticworldgen.planet.atmosphere.ConvectiveCell;
import org.realisticworldgen.fabric.AtmosphereService.Engine;
import static org.junit.jupiter.api.Assertions.*;

class AtmosphereReloadRulesTests {
    private static final long TICK = 6000, SOURCE = 0x5EED_0847L;
    private static final PlanetModel MODEL = new PlanetModel(847L,
            new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));

    private static Engine engine(byte[] save, double speed, boolean genesis) {
        var first = new AtmosphereService.Input(TICK, TICK, WeatherClock.Observation.NORMAL, 1000, TICK);
        var e = new Engine("test", MODEL, 847L, SOURCE, save, first, 1);
        e.setMotionScale(speed);
        e.setNaturalGenesis(genesis);
        return e;
    }

    private static void settle(Engine e) {
        for (int i = 0; i < 2000; ++i) if (!e.turn()) {
            assertEquals(Engine.Phase.RUN, e.phase());
            return;
        }
        fail("engine never settled");
    }

    private static byte[] save(Engine e) {
        settle(e);
        e.requestSave();
        assertTrue(e.turn());
        var payload = e.takePayload();
        assertNotNull(payload);
        assertNotNull(AtmosCodec.decode(payload, SOURCE).parts().next());
        return payload;
    }

    @Test void firstLiveStepAfterReloadMatchesUninterruptedWeather() {
        var uninterrupted = engine(null, .33, true);
        var restored = engine(save(uninterrupted), .33, true);
        settle(restored);
        assertArrayEquals(uninterrupted.state().digest(), restored.state().digest());
        for (int i = 1; i <= 3; i++) {
            long tick = TICK + i * 100;
            for (var e : new Engine[]{uninterrupted, restored}) {
                e.offer(tick, tick, WeatherClock.Observation.NORMAL, 1000 + i * 100);
                settle(e);
            }
            assertArrayEquals(uninterrupted.state().digest(), restored.state().digest(), "step " + i);
        }
    }

    @Test void recoveryInheritsActiveRules() {
        var before = engine(null, .33, true);
        var after = before.successor(AtmosphereRecovery.Source.SAVED_PAYLOAD);
        assertTrue(after.naturalGenesis());
    }

    private static int encodedVelocity(Engine e) {
        var cell = new ConvectiveCell();
        cell.id = 1234567;
        cell.vx = 8;
        e.state().cells.clear();
        e.state().cells.add(cell);
        return e.calmFrame(e.state(), TICK, TICK, AtmosphereService.Health.CATCHING_UP).cells()[0].vx();
    }

    @Test void reloadedFrameUsesCurrentSpeed() {
        var restored = engine(save(engine(null, .33, false)), 2.5, true);
        assertTrue(restored.turn());
        assertEquals(100, encodedVelocity(restored)); // 8 m/s times 2.5 in 0.2 m/s units
    }

    @Test void liveSpeedSurvivesRecovery() {
        var e = engine(null, .25, false);
        save(e);
        var next = e.successor(AtmosphereRecovery.Source.SAVED_PAYLOAD);
        settle(next);
        assertEquals(10, encodedVelocity(next));
    }
}
