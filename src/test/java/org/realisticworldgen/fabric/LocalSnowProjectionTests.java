package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;
import org.realisticworldgen.planet.atmosphere.CellPrecipitation;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceSnowProjectionService.*;

class LocalSnowProjectionTests {
    private static final int CELL=10634;
    private static final long END=950400;

    private static WeatherSample weather(float rain,float snow) {
        var s=new WeatherSample();
        s.rainIntensity=rain;s.snowIntensity=snow;
        return s;
    }

    @Test void dryClosedSliceAndShortPulseInOpenSliceDoNotAuthorizeLaterClearSkyGrowth() {
        var router=PrecipitationRouter.ledgerFromZero(741);
        router.bind(new PrecipitationSource.LedgerSource() {
            public LedgerSlice slice(long tick){return null;}
            public LedgerDay day(int day){return null;}
            public long closedThrough(){return END;}
            public long ledgerTick(){return END+400;}
            public CellPrecipitation interval(int cell,long from,long to) {
                // A short pulse elsewhere in this cell, after a completely dry closed slice.
                return new CellPrecipitation(0,cell==CELL&&from<=END+10&&to>END+10?.1:0,true,true);
            }
        });
        var pack=new SurfaceSnowBudget.State(1,END,17.9,17.9,0,17.9/.151,0);
        int target=SurfaceStormSnowVisualPolicy.sampledLayers(SurfaceStormSnowVisualPolicy.drawnDepthMetres(
                SurfaceSnowVisualLedger.depthMetresFor(pack)),BlockPos.asLong(652,98,-5514),741);
        assertTrue(target>0);
        assertFalse(snowingNow(router,true,CELL,END,false));
        boolean recent=snowingNow(router,true,CELL,END+400,false);
        assertTrue(recent);
        assertEquals(0,projectionTarget(0,target,false,recent,()->weather(0,0)));
        assertEquals(1,projectionTarget(0,target,false,recent,()->weather(0,.6f)));
    }

    @Test void liveIncreaseRequiresSnowAtTheReceivingColumnIncludingGlobalRainFallback() {
        boolean recent=snowingNow(null,false,CELL,END,true);
        assertTrue(recent);
        for(int old=0;old<7;old++) {
            assertEquals(old,projectionTarget(old,7,false,recent,()->null));
            assertEquals(old,projectionTarget(old,7,false,recent,()->weather(0,0)));
            assertEquals(old,projectionTarget(old,7,false,recent,()->weather(.8f,.3f)));
            assertEquals(old,projectionTarget(old,7,false,recent,()->weather(.3f,.3f)));
            assertEquals(old,projectionTarget(old,7,false,recent,()->weather(0,.01f)));
            assertEquals(old+1,projectionTarget(old,7,false,recent,()->weather(.2f,.5f)));
        }
    }

    @Test void preSendAndNonGrowthKeepTheOldPolicyWithoutSamplingLocalWeather() {
        for(int old=0;old<=8;old++)for(int goal=0;goal<=8;goal++)
            for(boolean first:new boolean[]{true,false})for(boolean recent:new boolean[]{true,false}) {
                if(!first&&recent&&goal>old)continue;
                int prior=gatedTarget(old,accumulationTarget(old,goal,first),recent);
                assertEquals(prior,projectionTarget(old,goal,first,recent,()->fail("unnecessary live sample")));
            }
    }

    @Test void liveCoverWaitsForTheFlakeEmitterButPreSendAndMeltAreUnchanged() {
        // The camera removes the first .05 then LocalSnow requires .04 of what remains.
        var faint=weather(0,Math.nextDown(.088F));
        assertEquals(2,projectionTarget(2,6,false,true,()->faint));
        assertEquals(3,projectionTarget(2,6,false,true,()->weather(0,.088F)));
        assertEquals(3,projectionTarget(2,6,true,true,()->fail("pre-send sample")));
        assertEquals(1,projectionTarget(2,0,false,true,()->fail("melt sample")));
        assertFalse(fallingSnow(faint,true));
        assertFalse(fallingSnow(weather(.1f,.1f),false));
        var mixed=weather(0,.12f);
        mixed.sleet=.05f;
        assertTrue(fallingSnow(mixed,true)); // The emitter starts before the pellet split.
    }

    @Test void powderCannotGrowOnTheClearSideOfABlizzardOrFromPellets() {
        var pellets=weather(0,.9f);pellets.sleet=.9f;
        assertFalse(fallingSnow(pellets,true));
        assertTrue(fallingSnow(pellets,false));
        assertTrue(fallingSnow(weather(0,.9f),true));
        assertFalse(fallingSnow(weather(0,0),true));
        assertEquals(0,retainedPowderTarget(0,12,fallingSnow(weather(0,0),true)));
        assertEquals(4,retainedPowderTarget(4,12,fallingSnow(weather(0,0),true)));
        assertEquals(2,retainedPowderTarget(4,2,fallingSnow(weather(0,0),true)));
    }

    @Test void firstSendUsesTheSamePowderGateAtBothEndsOfOneBlizzardCell() {
        var flakes=weather(0,.96f);
        var dry=weather(0,0);
        var pellets=weather(0,.96f);
        pellets.sleet=pellets.snowIntensity;
        // A stored pack supplies three possible layers, even with no recent local snowfall.
        for(boolean first:new boolean[]{true,false})for(int old:new int[]{0,1}) {
            assertEquals(old,powderAccumulationTarget(old,localPowderTarget(old,3,true,()->dry),first));
            assertEquals(old,powderAccumulationTarget(old,localPowderTarget(old,3,true,()->pellets),first));
            assertEquals(old,powderAccumulationTarget(old,localPowderTarget(old,3,true,()->null),first));
            assertEquals(old+1,powderAccumulationTarget(old,localPowderTarget(old,3,true,()->flakes),first));
        }
        assertEquals(0,localPowderTarget(0,3,false,()->fail("no powder storm")));
        assertEquals(2,localPowderTarget(2,2,true,()->fail("unchanged")));
        assertEquals(1,localPowderTarget(3,1,true,()->fail("thaw")));
    }
}
