package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.GroundParticle.Puff;
import org.realisticworldgen.client.WindAir.ParticleWind;
import org.realisticworldgen.client.WindGroundDebris.DebrisWind;
import org.realisticworldgen.client.WindGroundDebris.Material;

import static org.junit.jupiter.api.Assertions.*;

class WindParticleTests {
    @Test void cachedCrestsNeedBothChunksAcrossSignedEdges() {
        for (int edge : new int[]{-16, 0, 16}) for (boolean alongX : new boolean[]{true, false}) {
            for (int direction : new int[]{-1, 1}) {
                int source = direction > 0 ? edge - 1 : edge;
                int lee = source + 4 * direction;
                for (int mask = 0; mask < 4; mask++) {
                    boolean sourcePresent = (mask & 1) != 0, leePresent = (mask & 2) != 0;
                    WindVisualColumns.Chunks chunks = (cx, cz) -> {
                        assertEquals(-1, alongX ? cz : cx);
                        int c = alongX ? cx : cz;
                        if (c == Math.floorDiv(source, 16)) return sourcePresent;
                        assertEquals(Math.floorDiv(lee, 16), c);
                        return leePresent;
                    };
                    assertEquals(sourcePresent && leePresent, WindVisualColumns.crestLoaded(chunks,
                            alongX ? source + .5 : -.5, alongX ? -.5 : source + .5,
                            alongX ? lee : -1, alongX ? -1 : lee));
                }
            }
        }
    }

    @Test void aCrestWithinOneChunkChecksTheCacheOnce() {
        int[] calls = {0};
        assertTrue(WindVisualColumns.crestLoaded((x, z) -> {
            assertEquals(-1, x);
            assertEquals(1, z);
            calls[0]++;
            return true;
        }, -5.5, 17.5, -2, 17));
        assertEquals(1, calls[0]);
    }

    @Test void looseGroundUsesTheSamePhysicalWindScaleAsCrestsButKeepsItsOwnThreshold() {
        for(double speed:new double[]{0,1.5,4,5.76,12,20,24,45}) {
            var wind=DebrisWind.of(true,speed/20,0);
            var crest=ParticleWind.of(true,speed/20,0);
            double strength=WindGroundDebris.windStrength(Math.hypot(crest.x(),crest.z()));
            assertEquals(strength,wind.strength(),1e-9);
            if(speed<=5.76)assertEquals(0,wind.strength(),1e-9);
            if(speed>=24)assertEquals(1,wind.strength(),1e-9);
        }
        var wind=DebrisWind.of(true,.6,0);
        assertEquals(.0375,wind.x(),1e-9);
        assertEquals(.195,wind.x()*Material.SAND.carry,1e-9);
        double dry=WindGroundDebris.rate(Material.SAND,wind.strength(),0);
        assertEquals(.158,dry,.001);
        assertEquals(.15*dry,WindGroundDebris.rate(Material.SAND,wind.strength(),1),1e-9);
        assertEquals(0,WindGroundDebris.rate(Material.STONE,wind.strength(),0));
    }

    @Test void groundCarryIsBoundedWithoutChangingTheLeafWind() {
        var wind=DebrisWind.of(true,1,0);
        assertEquals(.325,wind.x()*Material.SAND.carry,1e-9);
        assertEquals(.2,wind.x()*Material.STONE.carry,1e-9);
        var diagonal=DebrisWind.of(true,-1.2,1.6);
        assertEquals(-.234,diagonal.x()*Material.SAND.carry,1e-9);
        assertEquals(.312,diagonal.z()*Material.SAND.carry,1e-9);
        assertEquals(0,DebrisWind.of(false,.075,0).strength());
        assertEquals(0,DebrisWind.of(true,Double.NaN,0).strength());
        assertEquals(0,DebrisWind.of(true,0,Double.POSITIVE_INFINITY).strength());
        assertEquals(1,WindGroundDebris.windStrength(.075));
    }

    @Test void liveWindUsesTheCrestScaleWhileFallbackAlreadyHasThatScale() {
        assertEquals(0, ParticleWind.of(true, .075, 0).stream());
        assertEquals(1, ParticleWind.of(false, .075, 0).stream());
        var halfway = ParticleWind.of(true, 10.4 / 20, 0);
        assertEquals(.0325, halfway.x(), 1e-9);
        assertEquals(.5, halfway.stream(), 1e-9);
        assertEquals(14, halfway.crestPush(), 1e-9);
        assertEquals(.0325, ParticleWind.of(false, .0325, 0).x());
    }

    @Test void devilDriftAndCrestLaunchKeepDirectionAndStayBounded() {
        var wind = ParticleWind.of(true, 1, 0);
        assertEquals(.125, wind.x() * 2, 1e-9);
        assertEquals(1.25, wind.x() * wind.crestPush(), 1e-9);
        var gale = ParticleWind.of(true, -1.2, 1.6);
        assertEquals(-.045, gale.x(), 1e-9);
        assertEquals(.06, gale.z(), 1e-9);
        assertEquals(1.5, Math.hypot(gale.x(), gale.z()) * gale.crestPush(), 1e-9);
        assertEquals(ParticleWind.CALM, ParticleWind.of(true, 0, 0));
    }

    @Test void aFastTangentCannotMakeAGiantPuff() {
        Puff puff = Puff.of(2, 0, 0, 8, .5F);
        assertEquals(28, puff.lifetime());
        assertEquals(.26775, puff.size(), 1e-6);
        assertTrue(finalSize(puff) < .48F);
        for (double speed : new double[]{.15, 1, 2, 3.2, 45}) {
            Puff largest = Puff.of(speed, .08, -speed, 17, 1);
            assertEquals(37, largest.lifetime());
            assertTrue(finalSize(largest) < .78F);
        }
    }

    @Test void ordinaryFootfallPuffsKeepTheirAppearance() {
        Puff puff = Puff.of(.1, 0, 0, 8, .5F);
        assertEquals(.54, puff.full(), 1e-6);
        assertEquals(26, puff.lifetime());
        assertEquals(.21, puff.size(), 1e-6);
    }

    private static float finalSize(Puff puff) {
        float size = puff.size();
        for (int age = 0; age < puff.lifetime(); age++) size *= Puff.GROW;
        return size;
    }
}
