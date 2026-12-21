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
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.StreamPlatinum.Sign.*;
import static org.realisticworldgen.planet.PlacerHost.*;

class StreamPlatinumTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static double grade(StreamGarnetTests.Gravel in,int y,PlacerHost host,boolean gravel,IntToDoubleFunction supply) {
        return StreamPlatinum.grade(StreamGarnet.bed(in,2,y,4,host),host,gravel,supply);
    }

    @Test void onlyTheTrapFeedingTheBedCanSupplyGreyGrains() {
        var in=new StreamGarnetTests.Gravel();
        for(var host:List.of(BLACK_SAND,COARSE)) {
            for(int y=77;y<=80;y++) assertEquals(.5,grade(in,y,host,host==COARSE,c->c==7?.5:0));
            assertEquals(0,grade(in,80,host,true,c->c==8?1:0));
            for(double bad:new double[]{0,-1,1.01,Double.NaN,Double.POSITIVE_INFINITY})
                assertEquals(0,grade(in,80,host,true,c->bad));
        }
        in.gold=.75;in.sites=0;
        assertEquals(1,grade(in,80,BLACK_SAND,false,c->1));
        assertEquals(1,in.sites);
    }

    @Test void ordinarySandDryPondsAndBouldersNeverQueryTheSource() {
        var in=new StreamGarnetTests.Gravel();
        IntToDoubleFunction never=c->fail("unnecessary supply lookup");
        for(var host:List.of(COARSE,FINE,SAND)) assertEquals(0,grade(in,80,host,false,never));
        for(int y:new int[]{76,81}) assertEquals(0,grade(in,y,BLACK_SAND,false,never));
        for(double water:new double[]{80,Double.NaN,Double.NEGATIVE_INFINITY,88}) {
            in.water=water;assertEquals(0,grade(in,80,BLACK_SAND,false,never));
        }
        in.water=82;in.boulder=true;
        assertEquals(0,grade(in,80,COARSE,true,never));
        in.boulder=false;in.bend=.5;
        assertEquals(0,grade(in,80,BLACK_SAND,false,never));
        in.bend=-.2;in.bar=.1;
        assertEquals(0,grade(in,80,BLACK_SAND,false,never));
        in.branch=-1;
        assertEquals(0,grade(in,80,BLACK_SAND,false,never));
    }

    static StreamTin.Draw blank() {
        return StreamTin.resolve(PanYield.pan(null,BLACK_SAND,1,0,0),null,1,0);
    }

    @Test void recoveryAndTraceHaveSeparateNarrowWindows() {
        var draw=blank();
        assertEquals(NONE,StreamPlatinum.sign(draw,1,1,Math.nextDown(.45)));
        assertEquals(NUGGET,StreamPlatinum.sign(draw,1,1,.45));
        assertEquals(NUGGET,StreamPlatinum.sign(draw,1,1,Math.nextDown(.5)));
        assertEquals(TRACE,StreamPlatinum.sign(draw,1,1,.5));
        assertEquals(NONE,StreamPlatinum.sign(draw,1,1,.85));
        int near=0,far=0,hints=0;
        for(int i=0;i<1000;i++) {
            double r=(i+.5)/1000;
            assertEquals(NONE,StreamPlatinum.sign(draw,0,1,r));
            var sign=StreamPlatinum.sign(draw,1,1,r);
            if(sign==NUGGET) near++;
            if(sign==TRACE) hints++;
            if(StreamPlatinum.sign(draw,.1,1,r)==NUGGET) far++;
        }
        assertEquals(50,near);assertEquals(5,far);assertEquals(350,hints);
    }

    @Test void noNewTinOrGarnetOnBlackSandAndNoLostMixedBedItems() {
        var in=new StreamGarnetTests.Gravel();
        var bed=StreamGarnet.bed(in,2,80,4,BLACK_SAND);
        assertNotNull(bed.site());
        var black=StreamTin.sample(in,2,4,BLACK_SAND,bed,c->fail("tin on black sand"),c->fail("tin reach"));
        assertNull(black.tin());
        assertEquals(0,StreamGarnet.grade(bed,BLACK_SAND,c->fail("garnet on black sand")));
        var empty=blank().gold();
        int tin=0,gem=0,platinum=0;
        for(int i=0;i<1000;i++) {
            double r=(i+.5)/1000;
            var garnet=StreamGarnet.sign(empty,1,1,r);
            if(garnet==StreamGarnet.Sign.GEM) gem++;
            if(garnet!=StreamGarnet.Sign.NONE) continue;
            var draw=StreamTin.resolve(empty,new StreamTin.Grains(true,1),1,r);
            var sign=StreamPlatinum.sign(draw,1,1,r);
            if(draw.recovered()) {tin++;assertEquals(NONE,sign);}
            if(sign==NUGGET) platinum++;
        }
        assertEquals(450,tin);assertEquals(120,gem);assertEquals(50,platinum);
        in.gold=.75;
        var reading=StreamGarnet.bed(in,2,80,4,BLACK_SAND).gold();
        var gold=PanYield.pan(reading,BLACK_SAND,1,0,.46);
        assertTrue(gold.find());
        assertEquals(NONE,StreamPlatinum.sign(StreamTin.resolve(gold,null,1,.46),1,1,.46));
        var colour=PanYield.pan(reading,BLACK_SAND,1,.99,.65);
        assertNotEquals(PanYield.Colour.NONE,colour.colour());
        assertEquals(NONE,StreamPlatinum.sign(StreamTin.resolve(colour,null,1,.65),1,1,.65));
    }

    @Test void sameColumnSurvivesSaveHostSwapAndAnotherPlayer() {
        var data=new GoldPanSavedData();data.touch(100);
        StreamGarnet.draw(data.stock(),null,BLACK_SAND,0,false,-5,2,100,.99,.46);
        assertEquals(0,data.stock().size());
        var first=StreamGarnet.draw(data.stock(),null,BLACK_SAND,0,true,-5,2,100,.99,.46);
        assertEquals(NUGGET,StreamPlatinum.sign(blank(),1,first.seen(),.46));
        assertEquals(5,data.stock().size());
        var saved=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow();
        var next=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,saved).getOrThrow().stock();
        assertEquals(.85,next.stock(-4,2,100),1e-6);
        var second=StreamGarnet.draw(next,null,COARSE,0,true,-5,2,100,.99,.49);
        assertEquals(.70,second.seen(),1e-6);
        assertEquals(NONE,StreamPlatinum.sign(blank(),1,second.seen(),.49));
        for(int i=0;i<2;i++) StreamGarnet.draw(next,null,COARSE,0,true,-5,2,100,.99,.51);
        var last=StreamGarnet.draw(next,null,BLACK_SAND,0,true,-5,2,100,.99,.45);
        assertEquals(SPENT,StreamPlatinum.sign(blank(),1,last.seen(),.45));
        for(int i=1;i<=6;i++) next.sweep(100+200L*i,64,(x,z)->1000);
        assertEquals(0,next.size());
    }

    @Test void fieldNoteNeedsPanWhileTheRecipeAcceptsAnyNugget() throws Exception {
        var res=Path.of("src/main/resources");
        var data=res.resolve("data/realistic_worldgen");
        var page=JsonParser.parseString(Files.readString(data.resolve("advancement/prospecting/stream_platinum.json"))).getAsJsonObject();
        assertEquals("minecraft:impossible",page.getAsJsonObject("criteria").getAsJsonObject(StreamPlatinum.CRITERION).get("trigger").getAsString());
        assertFalse(page.getAsJsonObject("display").get("show_toast").getAsBoolean());
        var unlock=Files.readString(data.resolve("advancement/recipes/misc/platinum_ingot_from_nuggets.json"));
        assertTrue(unlock.contains("realistic_worldgen:platinum_nugget"));
        var lang=JsonParser.parseString(Files.readString(res.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var sign:List.of(TRACE,NUGGET,SPENT)) for(boolean lens:List.of(true,false)) assertTrue(lang.has(sign.key(lens)));
    }
}
