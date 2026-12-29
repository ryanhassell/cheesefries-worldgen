package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RainCurtainHandoverTests {
    @Test void sameTickLevelChangeDropsColumnsEvenWhenTheRainLevelMatches() throws ReflectiveOperationException {
        check(false);
    }

    @Test void rewindAlsoDropsTheOldFrontAndRestartsTheSurvey() throws ReflectiveOperationException {
        check(true);
    }

    private static void check(boolean rewind) throws ReflectiveOperationException {
        var air = new Air.State();
        var coast = new Object();
        var curtain = new RainCurtain();
        air.time = 900;
        air.beginLevel(null, coast);
        air.skyOpen = true;
        air.rain = .5f;
        curtain.want(air);

        // Seed a completed wet survey without a live level. Calm wind keeps this test out of the renderer.
        var column = Class.forName(RainCurtain.class.getName() + "$Column").getDeclaredConstructors()[0];
        column.setAccessible(true);
        @SuppressWarnings("unchecked")
        var wet = (List<Object>) field("wet").get(curtain);
        wet.add(column.newInstance(24.5, 8.5, 73));
        var gate = field("gate");
        gate.setInt(curtain, Air.SURVEY);
        air.time++;
        air.beginLevel(coast, coast);
        curtain.want(air);
        assertEquals(1, wet.size(), "a steady front keeps its columns in the same level");
        assertEquals(Air.SURVEY, gate.getInt(curtain));

        if (rewind) air.time = 0;
        air.beginLevel(coast, rewind ? coast : new Object());
        curtain.want(air);
        assertTrue(wet.isEmpty(), "no wet columns from the previous survey");
        assertEquals(0, gate.getInt(curtain), "the next moving front must survey immediately");
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field f = RainCurtain.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
