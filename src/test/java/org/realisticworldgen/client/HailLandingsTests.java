package org.realisticworldgen.client;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HailLandingsTests {
    @Test void onlyHardContactsCanSkip() {
        assertTrue(HailLandings.hard(BlockSoundSets.STONE));
        assertTrue(HailLandings.hard(BlockSoundSets.GLASS));
        assertTrue(HailLandings.hard(BlockSoundSets.METAL));
        assertTrue(HailLandings.hard(BlockSoundSets.ICE));
        assertFalse(HailLandings.hard(BlockSoundSets.SNOW));
        assertFalse(HailLandings.hard(BlockSoundSets.POWDER_SNOW));
        assertFalse(HailLandings.hard(BlockSoundSets.GRASS));
        assertFalse(HailLandings.hard(BlockSoundSets.SAND));
        assertFalse(HailLandings.hard(null));
    }

    @Test void aSkipReturnsWithinTheRemainingLifetimeAndStaysLow() {
        for (double impact : new double[]{.4, .65, .83, 1.1, 2}) {
            double v = HailLandings.lift(impact, .1, 64);
            assertTrue(v > 0 && v < impact);
            double y = 0, peak = 0;
            for (int tick = 0; tick < 8; tick++) {
                v -= .04;
                y += v;
                peak = Math.max(peak, y);
                if (y <= 0) break;
                v *= .98f;
            }
            assertTrue(y <= 0 && peak > 0 && peak < .28);
        }
        assertEquals(0, HailLandings.lift(.8, .1, 64.5));
        assertEquals(0, HailLandings.lift(.8, 1e-6, 30));
        assertEquals(0, HailLandings.lift(.3, .1, 30));
        assertEquals(0, HailLandings.lift(.6, .6, 64));
        assertEquals(0, HailLandings.lift(.6, .7, 64));
        assertEquals(0, HailLandings.lift(Double.POSITIVE_INFINITY, .1, 30));
    }
}
