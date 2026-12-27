package org.realisticworldgen.client;

import net.minecraft.server.level.ParticleStatus;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.ShadowMask;

import static org.junit.jupiter.api.Assertions.*;

class IceHaloDistanceTests {
    private static Air.State shelf() {
        var s=new Air.State();
        s.x=-40.5;s.y=65.62;s.z=384.5;
        s.sunUp=s.skyOpen=true;
        s.sunX=Math.sqrt(.75);s.sunY=.5;
        s.temperature=-.4F;s.wind=.04;s.particles=ParticleStatus.ALL;
        return s;
    }

    private static ShadowMask deck(Air.State s) {
        var mask=new ShadowMask();
        mask.clear(s.x,s.z);
        mask.addDeck(s.x-512,s.z-512,s.x+512,s.z+512,192,224,.8);
        return mask;
    }

    @Test void movingEdgeFiltersTheSameSurveyBothWays() {
        double saved=CloudDistanceFade.fadeEnd();
        try {
            var s=shelf();
            var halo=new IceHalo();
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(128));
            halo.survey(s,deck(s));
            // This eye and 30-degree sun give 18 ring hits and both dogs inside the mask.
            double full=18.0/24+2*IceHalo.RATE_DOG;
            assertEquals(full,halo.want(s),1e-9);
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
            assertEquals(0,halo.want(s)); // nearest deck hit is over 104 blocks away
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(8));
            double partial=halo.want(s);
            assertTrue(partial>0&&partial<18.0/24); // only the high arc is close enough
            CloudDistanceFade.set(0);
            assertEquals(full,halo.want(s),1e-9); // no level for a second survey
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void shortDistanceKeepsNearbyCloudAndRejectsClearSky() {
        double saved=CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
            var s=shelf();
            var halo=new IceHalo();
            var mask=deck(s);
            s.y=181.62;
            halo.survey(s,mask);
            assertTrue(halo.want(s)>2*IceHalo.RATE_DOG);
            s.y=242;
            halo.survey(s,mask);
            assertEquals(0,halo.want(s));
            s.y=181.62;
            mask.clear(s.x,s.z);
            halo.survey(s,mask);
            assertEquals(0,halo.want(s));
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void cachedCloudDoesNotCrossLevelsOrClockRewinds() {
        var s=shelf();
        s.y=181.62;s.time=80;
        var halo=new IceHalo();
        var mask=deck(s);
        halo.survey(s,mask);
        assertTrue(halo.want(s)>0);
        s.levelEpoch++;
        assertEquals(0,halo.want(s)); // no mask at the new level, same clock
        halo.survey(s,mask);
        assertTrue(halo.want(s)>0);
        s.time--;
        assertEquals(0,halo.want(s));
    }
}
