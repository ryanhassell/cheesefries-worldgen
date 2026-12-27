package org.realisticworldgen.client;

import net.minecraft.client.particle.NoRenderParticle;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalSnowTrackingTests {
    private static final class Flake extends NoRenderParticle {
        int updates;
        Flake() {super(null,0,0,0);}
        @Override public void setParticleSpeed(double x,double y,double z) {
            super.setParticleSpeed(x,y,z);
            updates++;
        }
    }

    @Test void droppedParticleCannotSpendBlizzardCapacityForever() {
        var snow=new LocalSnow();
        var air=new Air.State();
        var discarded=new Flake();
        snow.track(discarded,1);
        // Queue rejection and resource reload can both drop an object without calling remove.
        // Allow a full tick waiting for queue admission, plus every live tick of the flake.
        for(int i=0;i<=LocalSnow.BLIZZARD_LIFETIME;i++) {
            air.time=i==0?100000:1;
            snow.voice(air);
            assertEquals(i+1,discarded.updates);
        }
        var next=new Flake();
        snow.track(next,2);
        snow.voice(air);
        assertEquals(LocalSnow.BLIZZARD_LIFETIME+1,discarded.updates);
        assertTrue(discarded.isAlive(),"only the engine owns particle removal");
        assertEquals(1,next.updates);
        next.remove();
        snow.voice(air);
        assertEquals(1,next.updates);
    }
}
