package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.util.ARGB;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

class AuroraParticleTests {
    // The constructor picks a sprite, but ticking the fold needs neither a texture nor a level.
    private static final FabricSpriteSet SPRITES = (FabricSpriteSet) Proxy.newProxyInstance(
            FabricSpriteSet.class.getClassLoader(), new Class<?>[]{FabricSpriteSet.class},
            (proxy, method, args) -> null);

    private static Particle fold(double phase, double strength, int lifetime) {
        var particle = AuroraParticle.provider(SPRITES).createParticle(null, null, 0, 0, 0, phase, strength, 0, null);
        particle.setLifetime(lifetime);
        return particle;
    }

    @Test void rippleTroughStaysTransparentInsteadOfWrappingToOpaque() throws ReflectiveOperationException {
        var alpha = SingleQuadParticle.class.getDeclaredField("alpha");
        alpha.setAccessible(true);
        var particle = fold(.3, .8, 140);
        for (int age = 1; age <= 61; age++) particle.tick();
        assertEquals(.00272, alpha.getFloat(particle), .00001);
        assertEquals(0, ARGB.alpha(ARGB.colorFromFloat(alpha.getFloat(particle), 1, 1, 1)));
        particle.tick();
        assertEquals(0, alpha.getFloat(particle));
        assertEquals(0, ARGB.alpha(ARGB.colorFromFloat(alpha.getFloat(particle), 1, 1, 1)));
    }

    @Test void everyLifetimeFadesWithoutFlashesAndEndsTransparent() throws ReflectiveOperationException {
        var alpha = SingleQuadParticle.class.getDeclaredField("alpha");
        alpha.setAccessible(true);
        for (int lifetime = 140; lifetime < 260; lifetime++) {
            for (double phase : new double[]{-1, 0, .3, 1}) {
                var particle = fold(phase, 1, lifetime);
                assertEquals(0, alpha.getFloat(particle));
                int previous = 0, peak = 0;
                for (int age = 1; age <= lifetime; age++) {
                    particle.tick();
                    assertTrue(particle.isAlive());
                    float opacity = alpha.getFloat(particle);
                    assertTrue(opacity >= 0 && opacity <= .4F);
                    int packed = ARGB.alpha(ARGB.colorFromFloat(opacity, 1, 1, 1));
                    // The fastest fade is 6/140 per tick and the ripple changes by at most .55 × .055.
                    assertTrue(Math.abs(packed - previous) <= 8);
                    peak = Math.max(peak, packed);
                    previous = packed;
                }
                assertTrue(peak > 0);
                assertEquals(0, alpha.getFloat(particle));
                particle.tick();
                assertFalse(particle.isAlive());
            }
        }
    }
}
