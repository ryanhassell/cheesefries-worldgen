package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.season.Seasons;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.SalmonRuns;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SalmonReading.*;
import static org.realisticworldgen.fabric.SalmonRunHotspots.Kind.*;

class SalmonReadingTests {
    private static final BlockPos BANK=new BlockPos(-12,80,9),HOOK=BANK.east(9).below();

    @Test void aSharedLaunchCellKeepsEachSalmonAndForgetsOverwrittenIdentities() {
        Object level=new Object();
        var fish=new java.util.UUID(1,2);
        var other=new java.util.UUID(1,3);
        try {
            SalmonRunHotspots.record(level,19,HOOK,STEP,fish);
            SalmonRunHotspots.record(level,19,HOOK,STEP,other);
            SalmonRunHotspots.record(level,19,HOOK,STEP);
            assertEquals(3,SalmonRunHotspots.recent(level,19).size());
            assertEquals(HOOK,SalmonRunHotspots.nearest(level,19,HOOK,0));
            assertEquals(1,SalmonRunHotspots.recent(level,19,fish).size());
            assertEquals(1,SalmonRunHotspots.recent(level,19,other).size());
            assertTrue(SalmonRunHotspots.recent(level,18,fish).isEmpty());
            for(int i=0;i<SalmonRunHotspots.RING;i++) SalmonRunHotspots.record(level,20,HOOK,FALL);
            assertTrue(SalmonRunHotspots.recent(level,20,fish).isEmpty());
            assertTrue(SalmonRunHotspots.recent(level,20,other).isEmpty());
            assertEquals(SalmonRunHotspots.RING,SalmonRunHotspots.recent(level,20).size());
        } finally {SalmonRunHotspots.clear(level);}
    }

    private static RiverFlowSample flow(float dx,float dz,float speed) {
        return new RiverFlowSample(1,dx,dz,speed,1,speed,1,-1,0,0,76,79);
    }

    private static TranslatableContents text(Component part) {
        return assertInstanceOf(TranslatableContents.class,part.getContents());
    }

    @Test void aCastCanReportOnlyOnceEvenIfThePlayerTogglesCrouch() {
        var last=new Cast(8,20,null);
        assertTrue(last.blocks(8,300,HOOK.west()));
        assertTrue(last.blocks(9,79,HOOK));
        assertFalse(last.blocks(9,80,HOOK));
        assertFalse(last.blocks(9,1,HOOK)); // New player lifetime
    }

    @Test void aSilentSpillLipCannotConsumeTheLineOrSilenceARecast() {
        var lip=HOOK.above();
        var miss=new Cast(8,15,lip);
        assertTrue(miss.blocks(8,20,lip));
        assertFalse(miss.blocks(8,25,HOOK));
        assertFalse(miss.blocks(8,30,lip.west()));
        assertFalse(miss.blocks(9,35,lip));
        var read=new Cast(8,35,null);
        assertTrue(read.blocks(8,100,lip));
        assertTrue(read.blocks(9,94,HOOK));
        assertFalse(read.blocks(9,95,HOOK));
    }

    @Test void needsDirectionalCurrentInTheRealWaterSpan() {
        var f=flow(0,-1,.05F);
        assertTrue(moving(f,76));
        assertTrue(moving(f,79));
        assertFalse(moving(f,75));
        assertFalse(moving(f,80));
        assertFalse(moving(null,79));
        assertFalse(moving(flow(1,0,.002F),79));
        assertFalse(moving(flow(0,0,.05F),79));
        assertFalse(moving(flow(Float.NaN,0,.05F),79));
    }

    @Test void recentMeansAnActualLeapInThisLevelCloseToBothEndsOfTheLine() {
        var level=new Object();
        long now=900;
        SalmonRunHotspots.record(level,now-RECENT,HOOK,FALL);
        SalmonRunHotspots.record(level,now+1,HOOK,STEP);
        SalmonRunHotspots.record(level,now-1,BANK.west(12),FALL);
        SalmonRunHotspots.record(level,now-1,HOOK.east(12),ROCK);
        SalmonRunHotspots.record(level,now-1,HOOK.below(22),STEP);
        SalmonRunHotspots.record(new Object(),now,HOOK,ROCK);
        assertNull(latest(level,now,HOOK,BANK));
        SalmonRunHotspots.record(level,now-RECENT+1,HOOK,STEP);
        assertEquals(HOOK,latest(level,now,HOOK,BANK));
        SalmonRunHotspots.record(level,now-12,BANK.east(20),FALL);
        SalmonRunHotspots.record(level,now-1,BANK.east(21),ROCK);
        assertEquals(BANK.east(20),latest(level,now,HOOK,BANK));
    }

    @Test void destinationSeasonIsLocalAndAbsentWhenStockingIsOff() {
        var f=flow(1,0,.04F);
        long spring=(long)(Year.TICKS*Year.SPRING);
        assertEquals(KEY+"route",text(message(f,BANK,null,0)).getKey());
        assertEquals(KEY+"seasonal",text(message(f,BANK,null,
                SalmonRuns.localShare(Seasons.localSeason(spring,false)))).getKey());
        assertEquals(KEY+"peak",text(message(f,BANK,null,
                SalmonRuns.localShare(Seasons.localSeason(spring,true)))).getKey());
    }

    @Test void currentIsReversedButTheLatestLeapIsRelativeToTheAngler() {
        var f=flow(0,1,.05F);
        var report=text(message(f,BANK,BANK.east(3),1));
        assertEquals(KEY+"leap",report.getKey());
        assertEquals(KEY+"north",text((Component)report.getArgs()[0]).getKey());
        assertEquals(KEY+"east",text((Component)report.getArgs()[1]).getKey());
        assertEquals(KEY+"near",text(message(f,BANK,BANK.above(3),0)).getKey());
    }

    @Test void allEightBearingsAndReadingsHaveCompactSurvivalText() throws IOException {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:new String[]{"route","seasonal","peak","near","leap"}) {
            String line=lang.get(KEY+key).getAsString().formatted("NW","SE");
            assertTrue(line.contains("NW")&&line.length()<55,line);
            assertEquals(key.equals("leap"),line.contains("SE"));
        }
        var directions=new java.util.HashSet<String>();
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(x!=0||z!=0) {
            var report=text(message(flow(x,z,.04F),BANK,null,0));
            directions.add(lang.get(text((Component)report.getArgs()[0]).getKey()).getAsString());
        }
        assertEquals(java.util.Set.of("N","NE","E","SE","S","SW","W","NW"),directions);
    }
}
