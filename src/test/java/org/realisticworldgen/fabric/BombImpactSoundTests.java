package org.realisticworldgen.fabric;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class BombImpactSoundTests {
    private static boolean repeat(VolcanicBombs.ImpactSounds sounds, long tick, double x, Vec3... listeners) {
        return sounds.repeats(tick, new Vec3(x, 0, 0), List.of(listeners), Function.identity());
    }

    @Test void onlyAnotherCoveredImpactFromThisVolleyOnThisTick() {
        var a = new VolcanicBombs.ImpactSounds();
        var b = new VolcanicBombs.ImpactSounds();
        assertFalse(repeat(a, 42, 8, Vec3.ZERO));
        assertTrue(repeat(a, 42, 12, Vec3.ZERO));
        assertFalse(repeat(b, 42, 12, Vec3.ZERO));
        assertFalse(repeat(a, 43, 12, Vec3.ZERO));
        assertFalse(repeat(a, 42, 12, Vec3.ZERO));
        assertFalse(repeat(a, 42, 11, Vec3.ZERO));
        assertFalse(repeat(a, 42, -12, Vec3.ZERO));
    }

    @Test void retainCloseHitsAndDoNotChainThroughSuppressedHits() {
        var a = new VolcanicBombs.ImpactSounds();
        assertFalse(repeat(a, 1, 2, Vec3.ZERO));
        assertFalse(repeat(a, 1, 6, Vec3.ZERO));
        assertTrue(repeat(a, 1, 38, Vec3.ZERO));
        assertFalse(repeat(a, 1, 39, Vec3.ZERO));
    }

    @Test void secondListenerCanKeepTheSoundForEveryone() {
        var a = new VolcanicBombs.ImpactSounds();
        Vec3 edge = new Vec3(74, 0, 0);
        assertFalse(repeat(a, 1, 10, Vec3.ZERO, edge));
        assertFalse(repeat(a, 1, 11, Vec3.ZERO, edge));
        assertTrue(repeat(a, 1, 12, Vec3.ZERO, new Vec3(80, 0, 0)));
        assertFalse(repeat(a, 1, 12, Vec3.ZERO, new Vec3(24, 0, 0)));
    }

    @Test void doNotSuppressAnImpactThatIsNearerAtEyeHeight() {
        var a = new VolcanicBombs.ImpactSounds();
        assertFalse(repeat(a, 1, 12, Vec3.ZERO));
        assertFalse(a.repeats(1, new Vec3(12, 2, 0), List.of(Vec3.ZERO), Function.identity()));
    }

    @Test void noHistoryForAnEmptyOrCulledAudienceOrNewArrival() {
        var sounds = new VolcanicBombs.ImpactSounds();
        assertFalse(repeat(sounds, 1, 10));
        assertFalse(repeat(sounds, 1, 11, Vec3.ZERO));
        assertFalse(repeat(sounds, 1, 12, Vec3.ZERO, new Vec3(1, 0, 0)));
        assertTrue(repeat(sounds, 1, 13, Vec3.ZERO));
        assertFalse(repeat(sounds, 2, 10, new Vec3(74, 0, 0)));
        assertFalse(repeat(sounds, 2, 11, Vec3.ZERO));
    }

    @Test void stationaryIdentityAndPositionBothMatter() {
        var sounds = new VolcanicBombs.ImpactSounds();
        var first = new Object();
        var second = new Object();
        assertFalse(sounds.repeats(1, new Vec3(8, 0, 0), List.of(first), i -> Vec3.ZERO));
        assertFalse(sounds.repeats(1, new Vec3(9, 0, 0), List.of(second), i -> Vec3.ZERO));
        assertFalse(sounds.repeats(1, new Vec3(10, 0, 0), List.of(second), i -> new Vec3(1, 0, 0)));
        assertTrue(sounds.repeats(1, new Vec3(11, 0, 0), List.of(second), i -> new Vec3(1, 0, 0)));
    }
}
