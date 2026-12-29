package org.realisticworldgen.client;

import net.minecraft.client.CloudStatus;
import net.minecraft.server.level.ParticleStatus;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.ShadowMask;

import static org.junit.jupiter.api.Assertions.*;

class CloudRayDistanceTests {
    private static Air.State eye(int y) {
        var s=new Air.State();
        s.x=s.z=4;
        s.y=y;
        s.sunX=Math.sqrt(.75);
        s.sunY=.5;
        s.sunUp=s.skyOpen=true;
        s.skyOptions(ParticleStatus.DECREASED,CloudStatus.FAST);
        return s;
    }

    @Test void outOfRangeDeckCannotStartOrSustainRays() {
        double saved=CloudDistanceFade.fadeEnd();
        try {
            var s=eye(64);
            var mask=new ShadowMask();
            mask.clear(4,4);
            mask.addDeck(144,-24,192,32,160,224,1);
            var rays=new CloudRays();
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
            rays.survey(s,mask,(x,z)->fail("invisible bank read terrain"));
            assertEquals(0,rays.want(s));

            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(128));
            rays.survey(s,mask,(x,z)->63);
            double full=rays.want(s);
            assertTrue(full>0);
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(13));
            double fading=rays.want(s);
            assertTrue(fading>0&&fading<full);
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(8));
            assertEquals(0,rays.want(s));
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(128));
            assertEquals(full,rays.want(s));

            // Fresh and cached choices must agree as the four nearest gaps cross the edge.
            double last=full;
            for(int chunks=17;chunks>=2;chunks--) {
                CloudDistanceFade.set(CloudDistanceFade.cloudEnd(128));
                rays.survey(s,mask,(x,z)->63);
                CloudDistanceFade.set(CloudDistanceFade.cloudEnd(chunks));
                double cached=rays.want(s);
                rays.survey(s,mask,(x,z)->63);
                assertEquals(cached,rays.want(s));
                assertTrue(cached<=last);
                last=cached;
            }
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void nearbyBankSurvivesShortestSliderButNotOffOrMinimal() {
        double saved=CloudDistanceFade.fadeEnd();
        try {
            var s=eye(152);
            var mask=new ShadowMask();
            mask.clear(4,4);
            mask.addDeck(16,0,32,8,160,224,1);
            var rays=new CloudRays();
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
            rays.survey(s,mask,(x,z)->63);
            assertTrue(rays.want(s)>0);
            s.skyOptions(ParticleStatus.ALL,CloudStatus.OFF);
            assertEquals(0,rays.want(s));
            s.skyOptions(ParticleStatus.ALL,CloudStatus.FANCY);
            rays.survey(s,mask,(x,z)->63);
            assertTrue(rays.want(s)>0);
            s.skyOptions(ParticleStatus.MINIMAL,CloudStatus.FANCY);
            assertEquals(0,rays.want(s));
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void aClearArrivalCannotBidForThePreviousWorldsGaps() {
        var s=eye(152);
        var origin=new Object();
        s.time=1000;
        s.beginLevel(null,origin);
        var rays=new CloudRays();
        var mask=new ShadowMask();
        mask.clear(4,4);
        mask.addDeck(16,0,32,8,160,224,1);
        rays.survey(s,mask,(x,z)->63);
        assertTrue(rays.want(s)>0);
        s.beginLevel(origin,origin);
        assertTrue(rays.want(s)>0);
        // Same clock and coordinates. The new level has no shadow mask yet.
        s.beginLevel(origin,new Object());
        assertEquals(0,rays.want(s));
    }

    @Test void aNewBankOnlyScattersItsOwnWorldsRecentRain() {
        var s=eye(144);
        s.sunY=.77;
        s.sunX=Math.sqrt(1-s.sunY*s.sunY);
        var mask=new ShadowMask();
        mask.clear(4,4);
        mask.addDeck(8,0,32,8,160,224,1);
        var rays=new CloudRays();
        Object origin=new Object(),arrival=new Object();
        s.time=1000;
        s.beginLevel(null,origin);
        s.rain=1;
        assertEquals(0,rays.want(s));
        s.rain=0;
        s.time++;
        rays.survey(s,mask,(x,z)->63);
        // At this sun angle the dry beam is below the visible strength cutoff.
        assertTrue(rays.want(s)>0);
        s.time++;
        s.beginLevel(origin,arrival);
        rays.want(s);
        rays.survey(s,mask,(x,z)->63);
        assertEquals(0,rays.want(s));
        s.rain=1;
        rays.want(s);
        s.rain=0;
        s.time++;
        rays.survey(s,mask,(x,z)->63);
        assertTrue(rays.want(s)>0);
    }
}
