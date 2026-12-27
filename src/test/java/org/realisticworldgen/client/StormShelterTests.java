package org.realisticworldgen.client;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Avatar;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StormShelterTests {
    @Test void waterBelowTheEyesIsNotARoof() {
        var listener=new Air.State();
        for(int surface:new int[]{63,-1}) {
            // Waterlogged bottom slab one block below a full water block.
            listener.y=surface-.5+Avatar.DEFAULT_EYE_HEIGHT;
            int firstOpen=surface+1;
            assertTrue(LocalRain.candidateVisible(true,firstOpen,listener.y));
            assertTrue(LocalHail.candidateVisible(true,firstOpen,listener.y));
            assertTrue(listener.openAtEye(firstOpen));
            assertFalse(listener.openAtEye(surface+4)); // actual roof
            listener.y=firstOpen;
            assertTrue(listener.openAtEye(firstOpen));
            listener.y=Math.nextDown(listener.y);
            assertFalse(listener.openAtEye(firstOpen));
        }
    }

    @Test void disablingPlanetWeatherRetiresExistingSoundEngineLoops() {
        var sound=SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("realistic_worldgen","weather.rain.roof"));
        var loop=new AirLoopVoice(sound,RandomSource.create(12),1);
        try {
            ClientAtmosphereGuard.reset();
            AtmosphereFacade.forceForTest(true);
            loop.want(0,65,0,.3f,1);
            loop.tickInLevel(null);
            assertFalse(loop.isStopped());

            ClientAtmosphereGuard.trip("test only",new IllegalStateException("synthetic weather failure"));
            AtmosphereFacade.forceForTest(false);
            loop.tickInLevel(null);
            assertFalse(loop.isStopped(), "The guard only owns planet weather");

            AtmosphereFacade.forceForTest(true);
            loop.tickInLevel(null);
            assertTrue(loop.isStopped(), "Air.tick is no longer driving this loop");
            assertFalse(loop.isLooping());
        } finally {
            AtmosphereFacade.forceForTest(null);
            ClientAtmosphereGuard.reset();
        }
    }
}
