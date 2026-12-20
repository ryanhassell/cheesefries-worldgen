package org.realisticworldgen.client;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.VolcanoUnrest;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.WeatherEventState;

import java.util.ArrayList;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise selectors and the silent-start contract without starting Minecraft's sound manager. */
class WeatherSoundRouteTests {
    @Test void stormBedsCanStartFromZeroAndReachPositiveGain() {
        var event = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("realistic_worldgen", "weather.rain.heavy"));
        var loop = new AirLoopVoice(event, RandomSource.create(1), 1);
        assertTrue(loop.canStartSilent());
        assertTrue(loop.isLooping());
        assertTrue(StormAudioLaws.rainBedGain(.8) > 0);
        assertTrue(StormAudioLaws.roofBedGain(.8) > 0);
        assertTrue(StormAudioLaws.roarGain(800, .9, .1) > 0);
        assertEquals(0, StormAudioLaws.roarGain(800, .9, .9));
        assertTrue(StormAudioLaws.windBedGain(12, 0) > 0);
        assertTrue(StormAudioLaws.hailPatterGain(15, true) > 0);
        assertEquals(0, StormAudioLaws.hailPatterGain(15, false));
    }

    @Test void snowAndSandDriveTheirOwnRoarsAndGrains() {
        var snow = new WeatherEventState(WeatherEventState.Kind.BLIZZARD, .8, 0, false, 25);
        var sand = new WeatherEventState(WeatherEventState.Kind.SANDSTORM, .8, 0, false, 25);
        double blizzard = StormRoar.snowStrength(snow, false);
        assertEquals(0, StormRoar.dustStrength(sand, .8, DustWallLook.fogShare(200), false));
        double dust = StormRoar.dustStrength(sand, .8, DustWallLook.fogShare(0), false);
        assertTrue(StormRoar.roarTarget(blizzard, true, false) > 0);
        assertTrue(StormRoar.roarTarget(dust, true, false) > 0);
        assertEquals(0, StormRoar.roarTarget(blizzard, true, true));
        assertEquals(0, StormRoar.snowStrength(sand, false));
        assertEquals(0, StormRoar.dustStrength(snow, 0, DustWallLook.fogShare(0), false));
        assertTrue(StormRoarAudio.grainChance(blizzard, StormRoarAudio.BLIZZARD_GRAINS_PER_SECOND) > 0);
        assertTrue(StormRoarAudio.grainChance(dust, StormRoarAudio.SAND_GRAINS_PER_SECOND) > 0);
    }

    @Test void gustFrontMakesOneOnset() {
        var trigger = new StormAudioLaws.GustTrigger();
        assertEquals(0, trigger.update(100, 0, 8));
        assertTrue(trigger.update(101, .8, 8) > 0);
        assertEquals(0, trigger.update(102, .8, 8));
    }

    @Test void flashQueueDeliversEachDistanceBandAndRollsUnderCover() {
        assertPeal(100, false, "weather.thunder.crack");
        assertPeal(350, false, "weather.thunder.close");
        assertPeal(1400, false, "weather.thunder.roll");
        assertPeal(100, true, "weather.thunder.roll");
        assertNull(Thunder.pending(0, 13000, 0, 0, false));
    }

    private static void assertPeal(double distance, boolean sheltered, String expected) {
        var pending = Thunder.pending(20, distance, 0, 0, sheltered);
        var queue = new StormAudioLaws.ThunderQueue();
        queue.schedule(pending);
        var heard = new ArrayList<StormAudioLaws.Pending>();
        queue.poll(pending.due() - 1, heard);
        assertTrue(heard.isEmpty());
        queue.poll(pending.due(), heard);
        assertEquals(1, heard.size());
        assertEquals(expected, heard.getFirst().peal().sound);
        assertTrue(heard.getFirst().gain() > 0);
    }

    @Test void allSixHailImpactsAreSelectable() {
        var shower = LocalHail.atmosphereShower(25, .8);
        assertNotNull(shower);
        assertTrue(HailAudio.count(shower.intensity(), shower.diameterMm()) > 0);
        assertNull(LocalHail.atmosphereShower(0, .8));
        var hits = EnumSet.noneOf(HailAudio.Sound.class);
        for (var surface : HailAudio.Surface.values()) {
            var ground = HailAudio.ground(surface, shower.intensity(), .5);
            assertTrue(ground.volume() > 0);
            var roof = HailAudio.roof(surface, .5);
            assertEquals(ground.sound(), roof.sound());
            assertTrue(roof.volume() > 0);
            hits.add(ground.sound());
        }
        assertEquals(EnumSet.allOf(HailAudio.Sound.class), hits);
    }

    @Test void summitWarningHasAnActualRestlessTickAndDoesNotRepeatIt() {
        var restless = new VolcanoUnrest.Read(VolcanoClock.State.RESTLESS, 0, 24000, true);
        var sleeping = new VolcanoUnrest.Read(VolcanoClock.State.SLEEPING, 0, 24000, false);
        assertTrue(VolcanoUnrest.signs(sleeping, 7, 160, 32, 0, 12000).rumbles().isEmpty());
        var times = VolcanoUnrest.signs(restless, 7, 160, 32, 0, 12000).rumbles();
        assertFalse(times.isEmpty());
        long tick = times.getFirst();
        assertEquals(times.subList(0, 1), VolcanoUnrest.signs(restless, 7, 160, 32, tick - 1, tick).rumbles());
        assertTrue(VolcanoUnrest.signs(restless, 7, 160, 32, tick, tick + 1).rumbles().isEmpty());
    }
}
