package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveRiverFloodCoordinator;
import org.realisticworldgen.planet.CaveRiverFloodRuntime;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.atmosphere.CellPrecipitation;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodRainTests {
    @Test void readsOnlyTheSelectedHeadsLiquidOverTheExactSample() {
        var router=PrecipitationRouter.ledgerFromZero(25);
        router.bind(new PrecipitationSource.LedgerSource() {
            public CellPrecipitation interval(int cell,long start,long end) {
                assertEquals(80,start);
                assertEquals(120,end);
                return new CellPrecipitation(cell==19?40*WeatherSampler.P0:0,40,cell!=20,true);
            }
            public LedgerSlice slice(long from){return null;}
            public LedgerDay day(int day){return null;}
            public long closedThrough(){return 0;}
            public long ledgerTick(){return 120;}
        });
        assertEquals(1-StrictMath.exp(-1),CaveRiverFloodRain.rain(router,19,80,120,h->fail()).orElseThrow(),1e-12);
        assertEquals(0,CaveRiverFloodRain.rain(router,18,80,120,h->fail()).orElseThrow());
        assertTrue(CaveRiverFloodRain.rain(router,20,80,120,h->fail()).isEmpty());
    }

    @Test void unboundLedgerNeverFallsBackToLocalRainAndExplicitGapIsDry() {
        var router=PrecipitationRouter.ledgerFromZero(22);
        assertTrue(CaveRiverFloodRain.rain(router,1,0,40,h->fail()).isEmpty());
        var gap=PrecipitationRouter.gapFromZero(23);
        assertEquals(0,CaveRiverFloodRain.rain(gap,1,0,40,h->fail()).orElseThrow());
        assertEquals(.5,CaveRiverFloodRain.rain(null,7,0,40,h->h==7?.5:0).orElseThrow());
    }

    @Test void cursorNeverRunsPastWeatherOrConsumesTheSameIntervalTwice() {
        var key=new CaveRiverFloodRuntime.WorldKey("test",847,1);
        var runtime=new CaveRiverFloodRuntime(key,1,0,CaveRiverFloodRuntime.Persisted.empty());
        var coordinator=new CaveRiverFloodCoordinator(runtime);
        var rain=new CaveRiverFloodRain(0);
        assertTrue(rain.sample(null,39,coordinator,List.of(),h->fail()).isEmpty());
        assertEquals(0,rain.cursor());
        assertEquals(0,rain.sample(null,40,coordinator,List.of(),h->fail()).orElseThrow().tick());
        assertEquals(40,rain.cursor());
        assertTrue(rain.sample(null,79,coordinator,List.of(),h->fail()).isEmpty());
        assertEquals(40,rain.sample(null,80,coordinator,List.of(),h->fail()).orElseThrow().tick());
        assertEquals(80,rain.cursor());
    }
}
