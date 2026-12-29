package org.realisticworldgen.client;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.VolcanoUnrest;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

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

    @Test void gustOnsetUsesTheNearestRingOnlyOnWrappedPlanets() {
        for (var topology : List.of(PlanetConfig.Topology.WRAPPED, PlanetConfig.Topology.BOUNDED)) {
            var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, topology, true));
            var frame = FrameQuantizer.build(new AtmosState(0, 1, grid.count()), new AtmosDiagnostics(grid.count()),
                    grid, 1, .25f, .5f, 0);
            for (boolean alongX : List.of(true, false)) {
                var cell = new CellView();
                cell.ringX = alongX ? -7892 : 0;
                cell.ringZ = alongX ? 0 : -7892;
                cell.ringRadius = 600;
                cell.ringStrength = 11;
                var now = new AtmosphereNow(true, frame.sourceId(), 1, 100, 100, 0, 1, 1, false, frame, frame, 0, 0,
                        AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, List.of(cell), List.of());
                // Move one block, from 803 to 802 blocks from the near image. No wind-speed trigger.
                var gusts = new StormAudioLaws.GustTrigger();
                assertEquals(0, gusts.update(100, StormAudio.gustRingAt(now, alongX ? 7689 : 0, alongX ? 0 : 7689), 4));
                double ring = StormAudio.gustRingAt(now, alongX ? 7690 : 0, alongX ? 0 : 7690);
                assertEquals(topology == PlanetConfig.Topology.WRAPPED, gusts.update(101, ring, 4) > 0);
                assertEquals(0, gusts.update(102, ring, 4));
            }
        }
    }

    @Test void flashQueueDeliversEachDistanceBandAndRollsUnderCover() {
        assertPeal(100, false, "weather.thunder.crack");
        assertPeal(350, false, "weather.thunder.close");
        assertPeal(1400, false, "weather.thunder.roll");
        assertPeal(100, true, "weather.thunder.roll");
        assertNull(Thunder.pending(0, 13000, 0, 0));
    }

    private static void assertPeal(double distance, boolean sheltered, String expected) {
        var pending = Thunder.pending(20, distance, 0, 0);
        var queue = new StormAudioLaws.ThunderQueue();
        queue.schedule(pending);
        var heard = new ArrayList<StormAudioLaws.Pending>();
        queue.poll(pending.due() - 1, sheltered, heard);
        assertTrue(heard.isEmpty());
        queue.poll(pending.due(), sheltered, heard);
        assertEquals(1, heard.size());
        assertEquals(expected, heard.getFirst().peal().sound);
        assertTrue(heard.getFirst().gain() > 0);
    }

    private static AtmosphereNow sky(long tick, long source, WeatherFrame frame, FlashEvent... flashes) {
        return new AtmosphereNow(true, source, 1, tick, tick, 0, 1, 1, false, frame, frame, 0, 0,
                AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, List.of(), List.of(flashes));
    }

    @Test void sameLevelTeleportDropsPendingAndUnseenDepartureThunderBeforePlayback() {
        for (long jump : new long[]{105,120}) {
            var thunder = new Thunder();
            var air = new Air.State();
            air.skyOpen = true;
            air.time = 100;
            var east = new FlashEvent(99, 350, 0, 0, true, false, 1);
            assertTrue(thunder.advance(air, sky(99, 1, null, east)).isEmpty());
            air.time = jump;
            air.x = 13000;
            // The previous view also has a new flash that would sound 87 ticks after the jump.
            var old = sky(jump-1, 1, null, new FlashEvent(jump-1, 11500, 0, 0, true, false, 2));
            assertTrue(thunder.advance(air, old).isEmpty());
            air.time = 120;
            assertTrue(thunder.advance(air, old).isEmpty());
            air.time = 121;
            var west = new FlashEvent(120, 12830, 0, 0, true, false, 3);
            assertTrue(thunder.advance(air, sky(120, 1, null, west)).isEmpty());
            air.time = 131;
            var heard = thunder.advance(air, sky(130, 1, null));
            assertEquals(1, heard.size());
            assertEquals(-1, heard.getFirst().ux(), 1e-12);
            assertEquals(StormAudioLaws.Peal.CLOSE, heard.getFirst().peal());
            air.time = jump+87;
            assertTrue(thunder.advance(air, sky(air.time-1, 1, null)).isEmpty());
        }
    }

    @Test void aLevelChangeOrClockRewindCannotRequeueTheOutgoingView() {
        for (boolean rewind : new boolean[]{false, true}) {
            var thunder = new Thunder();
            var air = new Air.State();
            var level = new Object();
            air.skyOpen = true;
            air.time = 100;
            air.beginLevel(null, level);
            var pending = new FlashEvent(99, 350, 0, 0, true, false, 1);
            assertTrue(thunder.advance(air, sky(99, 7, null, pending)).isEmpty());

            // Keep the source and position. Air sees the old camera's last batch first.
            air.time = rewind ? 90 : 101;
            air.beginLevel(level, rewind ? level : new Object());
            var outgoing = sky(100, 7, null, new FlashEvent(100, 5, 0, 0, true, false, 2),
                    new FlashEvent(100, 170, 0, 0, true, false, 3));
            assertTrue(thunder.advance(air, outgoing).isEmpty());
            air.time++;
            assertTrue(thunder.advance(air, outgoing).isEmpty());
            air.time++;
            var incoming = new FlashEvent(101, -5, 0, 0, true, false, 4);
            var heard = thunder.advance(air, sky(air.time-1, 7, null, incoming));
            assertEquals(1, heard.size());
            assertEquals(-1, heard.getFirst().ux(), 1e-12);
            air.time = 120;
            assertTrue(thunder.advance(air, sky(119, 7, null)).isEmpty());
        }
    }

    @Test void aJumpWithRepeatedGameTimeSkipsOnlyTheDepartureBatch() {
        var thunder = new Thunder();
        var air = new Air.State();
        air.skyOpen = true;
        air.time = 100;
        assertTrue(thunder.advance(air, sky(99, 1, null)).isEmpty());
        air.x = 13000;
        var outgoing = sky(100, 1, null, new FlashEvent(99, 13005, 0, 0, true, false, 1));
        assertTrue(thunder.advance(air, outgoing).isEmpty());
        air.time++;
        var incoming = sky(100, 1, null, new FlashEvent(100, 12995, 0, 0, true, false, 2));
        var heard = thunder.advance(air, incoming);
        assertEquals(1, heard.size());
        assertEquals(-1, heard.getFirst().ux(), 1e-12);
        assertTrue(thunder.advance(air, incoming).isEmpty());
    }

    @Test void startupAndSourceChangesAcceptFlashesOnceEvenWithRepeatedGameTime() {
        var thunder = new Thunder();
        var air = new Air.State();
        air.skyOpen = true;
        air.time = 100;
        var east = new FlashEvent(98, 5, 0, 0, true, false, 1);
        var west = new FlashEvent(99, -5, 0, 0, true, false, 2);
        var first = sky(99, 1, null, east);
        assertEquals(1, thunder.advance(air, first).size());
        assertTrue(thunder.advance(air, first).isEmpty());
        assertTrue(thunder.advance(air, sky(99, 1, null, east)).isEmpty());
        var next = thunder.advance(air, sky(99, 1, null, west));
        assertEquals(1, next.size());
        assertEquals(-1, next.getFirst().ux(), 1e-12);
        var replacement = sky(99, 2, null, west);
        assertEquals(1, thunder.advance(air, replacement).size());
        assertTrue(thunder.advance(air, replacement).isEmpty());
    }

    @Test void aShortWrappedStepKeepsThePealAndUsesTheNearestStrike() {
        var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));
        var frame = FrameQuantizer.build(new AtmosState(0, 1, grid.count()), new AtmosDiagnostics(grid.count()),
                grid, 1, .25f, .5f, 0);
        double edge = frame.globalCellsX()*frame.cellWidth()/2;
        var air = new Air.State();
        var thunder = new Thunder();
        air.skyOpen = true;
        air.time = 100;
        air.x = edge-1;
        var flash = new FlashEvent(99, -edge+349, 0, 0, true, false, 1);
        assertTrue(thunder.advance(air, sky(99, frame.sourceId(), frame, flash)).isEmpty());
        air.time = 105;
        air.x = -edge+1;
        assertTrue(thunder.advance(air, sky(104, frame.sourceId(), frame)).isEmpty());
        air.time = 120;
        var heard = thunder.advance(air, sky(119, frame.sourceId(), frame));
        assertEquals(1, heard.size());
        assertEquals(350, heard.getFirst().distance(), 1e-9);
        assertEquals(1, heard.getFirst().ux(), 1e-12);
    }

    @Test void pendingThunderSurvivesLocalStepsButNeverAnUnrelatedSource() {
        for (double step : new double[]{3, 2048, 2049}) for (boolean changed : new boolean[]{false, true}) {
            var thunder = new Thunder();
            var air = new Air.State();
            air.skyOpen = true;
            air.time = 100;
            var flash = new FlashEvent(99, 350, 0, 0, true, false, 1);
            assertTrue(thunder.advance(air, sky(99, 1, null, flash)).isEmpty());
            air.x = step;
            air.time = 120;
            var heard = thunder.advance(air, sky(119, changed ? 2 : 1, null));
            assertEquals(changed || step > 2048 ? 0 : 1, heard.size());
        }
    }

    @Test void thunderUsesCoverWhenItArrivesEvenWithoutAnotherFlash() {
        for (boolean inside : new boolean[]{true, false}) {
            var queue = new StormAudioLaws.ThunderQueue();
            var heard = new ArrayList<StormAudioLaws.Pending>();
            var flash = Thunder.pending(100, 210, 0, 280);
            assertEquals(120, flash.due());
            queue.schedule(flash);
            queue.poll(100, !inside, heard);
            queue.poll(119, !inside, heard);
            assertTrue(heard.isEmpty());
            queue.poll(120, inside, heard);
            assertEquals(1, heard.size());
            var sound = heard.getFirst();
            assertEquals(inside ? StormAudioLaws.Peal.ROLL : StormAudioLaws.Peal.CLOSE, sound.peal());
            assertEquals(StormAudioLaws.thunderGain(350) * (inside ? .35 : 1), sound.gain(), 1e-12);
            assertEquals(.6, sound.ux(), 1e-12);
            assertEquals(.8, sound.uz(), 1e-12);
            queue.poll(121, !inside, heard);
            assertTrue(heard.isEmpty());
        }
    }

    @Test void rollsWaitingAtTheGateKeepTheirClassAndApplyCoverOnlyOnce() {
        for (boolean inside : new boolean[]{true, false}) {
            var queue = new StormAudioLaws.ThunderQueue();
            var heard = new ArrayList<StormAudioLaws.Pending>();
            queue.schedule(Thunder.pending(0, 1715, 0, 0));
            queue.poll(100, false, heard);
            assertEquals(1, heard.size());
            queue.schedule(Thunder.pending(100, 100, 0, 0));
            queue.schedule(Thunder.pending(100, 350, 0, 0));
            for (int tick=101; tick<180; tick++) {
                queue.poll(tick, true, heard);
                assertTrue(heard.isEmpty());
            }
            queue.poll(180, inside, heard);
            assertEquals(1, heard.size());
            assertEquals(StormAudioLaws.Peal.ROLL, heard.getFirst().peal());
            assertEquals(100, heard.getFirst().distance());
            assertEquals(StormAudioLaws.thunderGain(100) * (inside ? .35 : 1), heard.getFirst().gain(), 1e-12);
            assertEquals(0, queue.size());
        }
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
