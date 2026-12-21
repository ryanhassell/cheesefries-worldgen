package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RainStreakBoundsTests {
    private static final double RAIN=Double.NEGATIVE_INFINITY;

    @Test void roofStopsAFallingStreakEvenThoughSpawnWasAboveIt() {
        double y=75;
        float size=6;
        assertTrue(LocalRain.candidateVisible(true,69,y));
        for(int tick=0;tick<27;tick++) {
            y-=.6;
            size=RainStreakBounds.clip((x,z)->69,RAIN,size,8,8,8,y,8);
            if(y<=69) {assertEquals(0,size);return;}
            assertTrue(size>0);
            assertTrue(y-size*Math.hypot(1,2.5/8)>=69);
        }
        fail("Streak survived inside the room");
    }

    @Test void evaporatingRainStopsAloftAndAnOpenShaftStaysOpen() {
        double floor=AtmospherePrecipitation.virgaFloorY(88,64,.5);
        assertEquals(0,RainStreakBounds.clip((x,z)->64,floor,6,0,0,0,floor,0));
        assertEquals(6,RainStreakBounds.clip((x,z)->64,RAIN,6,0,0,0,floor,0));
        assertEquals(6,RainStreakBounds.clip((x,z)->x==z?64:100,RAIN,6,-.5,-.5,.4,76,.4));
    }

    @Test void aShortWindStepCannotSkipAnEaveOrEnterAnUnloadedChunk() {
        RainStreakBounds.Surface eave=(x,z)->x==16?90:64;
        assertEquals(0,RainStreakBounds.clip(eave,RAIN,6,15.9,0,17.1,78,0));
        assertEquals(0,RainStreakBounds.clip(eave,RAIN,6,17.1,0,15.9,78,0));
        assertEquals(0,RainStreakBounds.clip((x,z)->x<0?Integer.MAX_VALUE:64,RAIN,6,.2,1,-.3,72,1));
        assertEquals(0,RainStreakBounds.clip((x,z)->x==1&&z==0?90:64,RAIN,6,.9,.6,1.5,80,1.2));
    }

    @Test void boundedWorkAndNoTerrainReadsOnMalformedMotion() {
        int[] reads={0};
        RainStreakBounds.Surface open=(x,z)->{reads[0]++;return 64;};
        assertEquals(0,RainStreakBounds.clip(open,RAIN,6,1,1,9999,80,1));
        assertEquals(0,RainStreakBounds.clip(open,RAIN,6,1,1,Double.NaN,80,1));
        assertEquals(0,reads[0]);
        assertEquals(6,RainStreakBounds.clip(open,RAIN,6,1,1,1,80,1));
        assertEquals(1,reads[0]);
        reads[0]=0;
        assertEquals(6,RainStreakBounds.clip(open,RAIN,6,.2,.3,2.2,80,2.3));
        assertEquals(5,reads[0]);
    }
}
