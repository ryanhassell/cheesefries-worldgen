package org.realisticworldgen.fabric;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.IntToDoubleFunction;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.fabric.StreamCorundum.Grains;
import org.realisticworldgen.fabric.StreamCorundum.Sign;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.StreamCorundum.Sign.*;
import static org.realisticworldgen.planet.PlacerHost.*;

class StreamCorundumTests {
    static final Grains BOTH=new Grains(1,1);
    static final IntToDoubleFunction NEVER=c->fail("read a rejected bed");

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static Grains bed(StreamGarnetTests.Gravel in,int y,PlacerHost host,boolean gravel,
                      IntToDoubleFunction red,IntToDoubleFunction blue) {
        return StreamCorundum.sample(StreamGarnet.bed(in,2,y,4,host),host,gravel,red,blue);
    }

    @Test void gravelAboveTheForkReadsOnlyItsOwnFeedingChannel() {
        var in=new StreamGarnetTests.Gravel();
        int[] calls={0,0};
        var grains=bed(in,80,COARSE,true,c->{calls[0]++;return c==7?1:0;},c->{calls[1]++;return c==8?1:0;});
        assertArrayEquals(new int[]{1,1},calls);
        assertEquals(new Grains(1,0),grains);
        in.branch=8;
        for(int y=77;y<=80;y++)
            assertEquals(new Grains(0,.35),bed(in,y,COARSE,true,c->c==7?1:0,c->c==8?.35:0));
        for(double invalid:new double[]{-1,Double.NaN,Double.POSITIVE_INFINITY,1.02})
            assertFalse(bed(in,80,COARSE,true,c->invalid,c->invalid).present());
    }

    @Test void avoidAllSourceCallsOnFineSedimentFalseWaterAndBareCutBanks() {
        var in=new StreamGarnetTests.Gravel();
        for(var h:List.of(BLACK_SAND,SAND,FINE)) assertFalse(bed(in,80,h,true,NEVER,NEVER).present());
        assertFalse(bed(in,80,COARSE,false,NEVER,NEVER).present());
        for(int y:new int[]{76,81}) assertFalse(bed(in,y,COARSE,true,NEVER,NEVER).present());
        for(double water:new double[]{80,Double.NaN,89}) {
            in.water=water;assertFalse(bed(in,80,COARSE,true,NEVER,NEVER).present());
        }
        in.water=82;in.boulder=true;
        assertFalse(bed(in,80,COARSE,true,NEVER,NEVER).present());
        in.boulder=false;in.bend=.5;
        assertFalse(bed(in,80,COARSE,true,NEVER,NEVER).present());
        in.bend=0;in.bar=.1;
        assertFalse(bed(in,80,COARSE,true,NEVER,NEVER).present());
        in.branch=-1;
        assertFalse(bed(in,80,COARSE,true,NEVER,NEVER).present());
    }

    static Sign classify(Grains grades,double seen,double pocket) {
        var empty=PanYield.pan(null,COARSE,seen,0,pocket);
        var gravel=new StreamGarnet.Draw(empty,StreamGarnet.Sign.NONE,seen);
        var tin=StreamTin.resolve(empty,null,seen,pocket);
        return StreamCorundum.sign(grades,gravel,tin,StreamPlatinum.Sign.NONE,pocket);
    }

    @Test void oneGemAtMostAndEachColourKeepsItsOwnOddsAtTheFork() {
        int red=0,blue=0,notes=0;
        for(int i=0;i<2048;i++) {
            double roll=(i+.5)/2048;
            var either=classify(BOTH,1,roll);
            var ruby=classify(new Grains(1,0),1,roll);
            var sapphire=classify(new Grains(0,1),1,roll);
            assertEquals(NONE,classify(Grains.EMPTY,1,roll));
            assertEquals(ruby==RUBY,either==RUBY);
            assertEquals(sapphire==SAPPHIRE,either==SAPPHIRE);
            assertFalse(ruby==SAPPHIRE||ruby==BLUE||sapphire==RUBY||sapphire==RED);
            if(either==RUBY)red++;
            if(either==SAPPHIRE)blue++;
            if(either==RED||either==BLUE)notes++;
            var weak=classify(new Grains(.1,.1),1,roll);
            if(weak.recovered) assertEquals(either,weak);
            assertEquals(SPENT,classify(BOTH,.24,roll));
        }
        assertTrue(red>40&&red<130&&blue>40&&blue<130&&notes>800&&notes<1300);
    }

    @Test void existingWinsAreNeverReplacedAndOnlyOneClueIsShown() {
        var in=new StreamGarnetTests.Gravel();in.gold=.8;
        var rich=StreamGarnet.bed(in,2,80,4,COARSE).gold();
        int gold=0,tinWins=0,garnets=0,platinum=0,corundum=0;
        for(int i=0;i<2048;i++) {
            double roll=(i+.5)/2048;
            for(var reading:new PlacerGold.Reading[]{rich,null}) {
                var pan=PanYield.pan(reading,COARSE,1,0,roll);
                var gravel=new StreamGarnet.Draw(pan,StreamGarnet.sign(pan,1,1,roll),1);
                var tin=StreamTin.resolve(pan,new StreamTin.Grains(true,1),1,roll);
                var grey=StreamPlatinum.sign(tin,1,1,roll);
                var sign=StreamCorundum.sign(BOTH,gravel,tin,grey,roll);
                if(pan.find()) gold++;
                else if(gravel.sign()==StreamGarnet.Sign.GEM) garnets++;
                else if(tin.recovered()) tinWins++;
                else if(grey==StreamPlatinum.Sign.NUGGET) platinum++;
                else {if(sign.recovered) corundum++;else assertEquals(NONE,sign);continue;}
                assertEquals(NONE,sign);
            }
        }
        assertTrue(gold>0&&tinWins>0&&garnets>0&&platinum>0&&corundum>0);
    }

    @Test void twoColoursShareTheSameStockAcrossPlayersAndReload() {
        var saved=new GoldPanSavedData();saved.touch(100);
        StreamGarnet.draw(saved.stock(),null,COARSE,0,Grains.EMPTY.present(),3,7,100,.99,.4);
        assertEquals(0,saved.stock().size());
        var first=StreamGarnet.draw(saved.stock(),null,COARSE,0,BOTH.present(),3,7,100,.99,.46);
        assertEquals(1,first.seen());assertEquals(5,saved.stock().size());
        var json=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,saved).getOrThrow();
        var after=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow().stock();
        assertEquals(.85,after.stock(3,6,100),1e-6);
        assertEquals(.70,StreamGarnet.draw(after,null,COARSE,0,true,3,7,100,.99,.9).seen(),1e-6);
        for(int i=0;i<2;i++) StreamGarnet.draw(after,null,COARSE,0,true,3,7,100,.99,.51);
        assertEquals(SPENT,classify(BOTH,after.stock(3,7,100),.5));
    }

    @Test void anExistingGoldBedKeepsItsRemainingQuarterAndNoExtraSaveFields() {
        var original=JsonParser.parseString("""
                {"schema":1,"columns":[{"x":-2,"z":7,"stock":0.25,"last_tick":120,"wet_ticks":200}]}
                """);
        var data=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,original).getOrThrow();
        data.touch(120);
        var sample=StreamGarnet.draw(data.stock(),null,COARSE,0,true,-2,7,120,.95,.6);
        assertEquals(.25,sample.seen());
        assertNotEquals(SPENT,classify(BOTH,sample.seen(),.6));
        assertEquals(SPENT,classify(BOTH,Math.nextDown(.25),.6));
        var saved=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow().getAsJsonObject();
        assertEquals(1,saved.get("schema").getAsInt());
        assertEquals(2,saved.size());assertEquals(5,saved.getAsJsonArray("columns").size());
        for(var row:saved.getAsJsonArray("columns")) assertEquals(5,row.getAsJsonObject().size());
    }

    @Test void fieldNotesAreSeparateAndRequireARealPanFind() throws Exception {
        var base=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(base.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var sign:List.of(RED,BLUE,RUBY,SAPPHIRE,SPENT)) for(boolean lens:List.of(true,false))
            assertTrue(lang.has(sign.key(lens)));
        assertNotEquals(RED.key(true),BLUE.key(true));
        for(var gem:StreamCorundum.Gem.values()) {
            var dir=base.resolve("data/realistic_worldgen");
            var page=JsonParser.parseString(Files.readString(dir.resolve("advancement/prospecting/stream_"+gem.name+".json"))).getAsJsonObject();
            assertEquals("minecraft:impossible",page.getAsJsonObject("criteria").getAsJsonObject(gem.criterion()).get("trigger").getAsString());
            assertFalse(page.getAsJsonObject("display").get("show_toast").getAsBoolean());
            var loot=JsonParser.parseString(Files.readString(dir.resolve("loot_table/"+gem.table.identifier().getPath()+".json"))).getAsJsonObject();
            var entry=loot.getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries");
            assertEquals(1,entry.size());
            assertEquals("realistic_worldgen:"+gem.name,entry.get(0).getAsJsonObject().get("name").getAsString());
        }
    }
}
