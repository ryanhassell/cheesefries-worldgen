package org.realisticworldgen.client;

import net.minecraft.client.CloudStatus;
import net.minecraft.server.level.ParticleStatus;
import org.realisticworldgen.client.clouds.ShadowMask;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LiteSkyTests {
    // No level or player. Attempting the daylight terrain sweep here would fail immediately.
    private static Air.State daylight(ParticleStatus status) {
        var s = new Air.State();
        s.particles = status;
        s.sunUp = s.skyOpen = true;
        s.sunY = .5;
        s.temperature = -.4f;
        s.wind = .04;
        return s;
    }

    private static Field field(Object owner, String name) throws ReflectiveOperationException {
        var f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test void firstDisabledTickDropsTheOldCameraMask() throws ReflectiveOperationException {
        var mask = ShadowMaskSource.class.getDeclaredField("mask");
        mask.setAccessible(true);
        var previous = mask.get(null);
        try {
            var s = daylight(ParticleStatus.ALL);
            for (var status : ParticleStatus.values()) {
                var sample = new ShadowMask();
                mask.set(null, sample);
                s.skyOptions(ParticleStatus.DECREASED, CloudStatus.FAST);
                assertSame(sample, mask.get(null));
                s.skyOptions(status, status == ParticleStatus.MINIMAL ? CloudStatus.FANCY : CloudStatus.OFF);
                assertNull(mask.get(null));
                s.skyOptions(ParticleStatus.ALL, CloudStatus.FANCY);
                assertFalse(s.skipCloudParticles());
            }
        } finally {
            mask.set(null,previous);
        }
    }

    @Test void minimalTravelDropsOldBeamsAndSkipsSunShaftSweep() throws ReflectiveOperationException {
        var shafts = new SunShafts();
        var s = daylight(ParticleStatus.MINIMAL);
        var beams = field(shafts, "beams");
        beams.set(shafts, List.of(new SunShaftGeometry.Beam(1,80,1,0,-1,0,16,1,1)));
        for(int tick=0;tick<40;tick++) {
            s.x += 5;
            s.z += 3;
            s.time++;
            assertEquals(0, shafts.want(s));
        }
        assertEquals(0, field(shafts,"cursor").getInt(shafts));
        assertEquals(List.of(), beams.get(shafts));
    }

    @Test void cachedHaloStopsOnFirstDisabledTickAndRechecksAfterTravel() throws ReflectiveOperationException {
        for (var status : ParticleStatus.values()) {
            var s = daylight(status);
            var halo = new IceHalo();
            var gate = field(halo, "gate");
            gate.setInt(halo, 4);
            field(halo, "covered").setInt(halo, 5);
            field(halo, "strength").setDouble(halo, .8);
            if (status != ParticleStatus.MINIMAL) {
                assertTrue(halo.want(s) > 0);
                s.cloudsOff = true;
            }
            assertEquals(0, halo.want(s));
            assertEquals(0, gate.getInt(halo));
            assertEquals(0, field(halo, "covered").getInt(halo));
            s.cloudsOff = false;
            s.particles = ParticleStatus.ALL;
            s.x += 500;
            assertEquals(0, halo.want(s)); // no mask at the destination
            assertEquals(IceHalo.GATE, gate.getInt(halo));
        }
    }

    @Test void disabledRaysNeverWaitForTheOldMaskTimer() throws ReflectiveOperationException {
        for (var status : ParticleStatus.values()) {
            var s = daylight(status);
            s.cloudsOff = status != ParticleStatus.MINIMAL;
            var rays = new CloudRays();
            var gate = field(rays, "gate");
            gate.setInt(rays, CloudRays.GATE);
            assertEquals(0, rays.want(s));
            assertEquals(0, gate.getInt(rays));
        }
    }

    @Test void minimalDropsStormTrackBeforeReadingCues() throws ReflectiveOperationException {
        var storms = new DistantStorms();
        var wind = field(storms, "drift");
        wind.set(storms, DistantStormWind.step(null, .04, .01));
        assertEquals(0, storms.want(daylight(ParticleStatus.MINIMAL)));
        assertNull(wind.get(storms));
        assertEquals(Long.MIN_VALUE, field(storms, "driftTrack").getLong(storms));
    }

    @Test void stormColumnsCheckTheStreamingCache() throws IOException {
        // ClientLevel.hasChunk always returns true in 26.4.1, even over the empty placeholder.
        try (var in = DistantStorms.class.getResourceAsStream("DistantStorms.class")) {
            assertNotNull(in);
            boolean cache = false;
            for (var method : ClassFile.of().parse(in.readAllBytes()).methods()) {
                if (method.code().isEmpty()) continue;
                for (var op : method.code().get()) {
                    if (op instanceof InvokeInstruction call && call.name().equalsString("hasChunk")) {
                        assertEquals("net/minecraft/client/multiplayer/ClientChunkCache", call.owner().asInternalName());
                        cache = true;
                    }
                }
            }
            assertTrue(cache);
        }
    }
}
