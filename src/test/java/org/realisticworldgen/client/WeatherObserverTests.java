package org.realisticworldgen.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.LocalWeatherPackets;
import org.realisticworldgen.fabric.WeatherEventPackets;
import org.realisticworldgen.planet.WeatherEventState;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

class WeatherObserverTests {
    private static final String DIMENSION = "minecraft:overworld";
    private static final WeatherEventPackets.State BLIZZARD = new WeatherEventPackets.State(DIMENSION, 400,
            new WeatherEventState(WeatherEventState.Kind.BLIZZARD, .8, 0, false, 25), false);
    private static final LocalWeatherPackets.State SURFACE =
            new LocalWeatherPackets.State(DIMENSION, 400, .8f, .6f);

    @AfterEach void clear() {
        LocalWeatherView.forget();
    }

    // Set the two accepted samples without loading a client level.
    private static Field field(String name) throws ReflectiveOperationException {
        var field = LocalWeatherView.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void sampled(Object viewer) throws ReflectiveOperationException {
        LocalWeatherView.observePlayer(viewer);
        field("state").set(null, SURFACE);
        field("eventState").set(null, BLIZZARD);
    }

    @Test void replacementCannotRebuildTheOldBlizzardBeforeTheNextSample() throws ReflectiveOperationException {
        Object old = new Object();
        sampled(old);
        assertTrue(StormRoar.snowStrength(LocalWeatherView.freshEvent(BLIZZARD, 1017, DIMENSION, 1056), false) > 0);

        LocalWeatherView.observePlayer(new Object());
        var held = (WeatherEventPackets.State) field("eventState").get(null);
        for (int age = 1; age < LocalWeatherPackets.SEND_TICKS; age++) {
            var event = LocalWeatherView.freshEvent(held, 1017, DIMENSION, 1017 + age);
            assertEquals(0, StormRoar.snowStrength(event, false));
            assertEquals(0, BlizzardFogPolicy.strength(event));
        }
        assertNull(field("state").get(null));
    }

    @Test void anEarlyPacketForTheNewPlayerSurvivesTheLoadCallback() throws ReflectiveOperationException {
        Object next = new Object();
        sampled(new Object());
        sampled(next);
        LocalWeatherView.observePlayer(next);
        assertSame(BLIZZARD, field("eventState").get(null));
        assertSame(SURFACE, field("state").get(null));
        LocalWeatherView.forget();
        assertNull(field("eventState").get(null));
        assertNull(field("state").get(null));
    }
}
