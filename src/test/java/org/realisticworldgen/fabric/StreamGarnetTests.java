package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.IntToDoubleFunction;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.StreamGarnet.Sign.*;
import static org.realisticworldgen.planet.PlacerHost.*;

class StreamGarnetTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static class Gravel extends ProspectingPanTests.Bar {
        int branch=7,sites;
        double bar=1,bend=-.3;
        Gravel() {gold=0;}
        @Override public int cell(int x,int z) {return 8;}
        @Override public double diamond(int cell) {throw new AssertionError("diamond reach is shorter");}
        @Override public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample sample) {
            sites++;
            return branch<0?null:new PlacerTraps.Site(branch,.5,bend,.01,.8,0,0,0,bar,0,0,0,0,0,0);
        }
    }

    static double sample(Gravel in,int y,PlacerHost host,IntToDoubleFunction supply) {
        return StreamGarnet.grade(StreamGarnet.bed(in,2,y,4,host),host,supply);
    }

    @Test void useTheFeedingReachAndAllowGarnetsBeyondDiamondWater() {
        var input=new Gravel();
        assertEquals(.06,sample(input,80,COARSE,c->c==7?.06:0),1e-8);
        assertEquals(1,input.sites);
        assertEquals(0,sample(input,80,COARSE,c->c==8?1:0));
        for(double supply:new double[]{0,-1,Double.NaN,Double.POSITIVE_INFINITY})
            assertEquals(0,sample(input,80,COARSE,c->supply));
        input.gold=.8;
        input.sites=0;
        assertEquals(1,sample(input,80,COARSE,c->1));
        assertEquals(1,input.sites);
    }

    @Test void rejectIneligibleSitesBeforeConsultingTransport() {
        var input=new Gravel();
        IntToDoubleFunction never=c->{throw new AssertionError("unnecessary query");};
        for(var host:List.of(SAND,BLACK_SAND,FINE)) assertEquals(0,sample(input,80,host,never));
        for(int y:new int[]{76,81}) assertEquals(0,sample(input,y,COARSE,never));
        for(int y=77;y<=80;y++) assertEquals(1,sample(input,y,COARSE,c->1));
        for(double level:new double[]{Double.NEGATIVE_INFINITY,Double.NaN,88}) {
            input.water=level;
            assertEquals(0,sample(input,80,COARSE,never));
        }
        input.water=82;
        input.boulder=true;
        assertEquals(0,sample(input,80,COARSE,never));
        input.boulder=false;
        input.bend=.50;
        assertEquals(0,sample(input,80,COARSE,never));
        input.bend=-.2;
        input.bar=.1;
        assertEquals(0,sample(input,80,COARSE,never));
        input.branch=-1;
        assertEquals(0,sample(input,80,COARSE,never));
    }

    @Test void theClueThinsAndCannotAwardAnExtraItemOnTheLowerHalf() {
        var empty=PanYield.pan(null,COARSE,1,0,0);
        int near=0,far=0,traces=0;
        for(int i=0;i<1000;i++) {
            double roll=(i+.5)/1000;
            var a=StreamGarnet.sign(empty,1,1,roll);
            var b=StreamGarnet.sign(empty,.1,1,roll);
            if(a==GEM) near++;
            if(b==GEM) {far++;assertEquals(GEM,a);}
            if(a==TRACE) traces++;
            if(roll<.5) assertEquals(NONE,a);
            assertEquals(NONE,StreamGarnet.sign(empty,0,1,roll));
        }
        assertEquals(120,near);
        assertEquals(12,far);
        assertEquals(380,traces);
        assertEquals(TRACE,StreamGarnet.sign(empty,1,1,.5));
        assertEquals(GEM,StreamGarnet.sign(empty,1,1,.88));
    }

    @Test void goldAndDepletionKeepPriority() {
        var input=new Gravel();input.gold=.75;
        var r=StreamGarnet.bed(input,2,80,4,COARSE).gold();
        var win=PanYield.pan(r,COARSE,1,0,.99);
        var miss=PanYield.pan(r,COARSE,1,.99,.99);
        assertTrue(win.find());
        assertEquals(NONE,StreamGarnet.sign(win,1,1,.999));
        assertEquals(NONE,StreamGarnet.sign(miss,1,1,.7));
        assertEquals(GEM,StreamGarnet.sign(miss,1,1,.999));
        assertEquals(NONE,StreamGarnet.sign(PanYield.pan(r,COARSE,.1,.99,.99),1,.1,.999));
    }

    @Test void oneSharedDrawAcrossTwoPlayersReloadAndFlood() {
        var data=new GoldPanSavedData();data.touch(100);
        var blank=StreamGarnet.draw(data.stock(),null,COARSE,0,-5,2,100,.99,.999);
        assertEquals(NONE,blank.sign());
        assertEquals(0,data.stock().size());
        var first=StreamGarnet.draw(data.stock(),null,COARSE,1,-5,2,100,.99,.9);
        assertEquals(GEM,first.sign());
        assertEquals(5,data.stock().size());
        var json=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow();
        var saved=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow();
        assertEquals(.85,saved.stock().stock(-4,2,100),1e-6);
        var next=StreamGarnet.draw(saved.stock(),null,COARSE,1,-5,2,100,.99,.9);
        assertEquals(.70,next.seen(),1e-6);
        assertEquals(TRACE,next.sign());
        for(int i=0;i<2;i++) StreamGarnet.draw(saved.stock(),null,COARSE,1,-5,2,100,.99,.999);
        assertEquals(SPENT,StreamGarnet.draw(saved.stock(),null,COARSE,1,-5,2,100,.99,.999).sign());
        for(int i=1;i<=6;i++) saved.stock().sweep(100+200L*i,64,(x,z)->1000);
        assertEquals(0,saved.stock().size());
    }

    @Test void giftsAndMinedGarnetsCannotOpenTheRiverPage() throws Exception {
        var base=Path.of("src/main/resources");
        var page=base.resolve("data/realistic_worldgen/advancement/prospecting/pyrope.json");
        var note=JsonParser.parseString(Files.readString(page)).getAsJsonObject();
        assertEquals("realistic_worldgen:prospecting/pan",note.get("parent").getAsString());
        var criteria=note.getAsJsonObject("criteria");
        assertEquals(1,criteria.size());
        assertEquals("minecraft:impossible",criteria.getAsJsonObject(StreamGarnet.CRITERION).get("trigger").getAsString());
        var display=note.getAsJsonObject("display");
        assertFalse(display.get("announce_to_chat").getAsBoolean());
        assertFalse(display.get("show_toast").getAsBoolean());
        var file=base.resolve("assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        for(var s:List.of(TRACE,GEM,SPENT)) assertTrue(lang.has(s.key()));
        for(var key:List.of("title","description"))
            assertTrue(lang.has(display.getAsJsonObject(key).get("translate").getAsString()));
    }
}
