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
import static org.realisticworldgen.planet.PlacerHost.*;

class StreamTinTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static class Fork extends ProspectingPanTests.Bar {
        int branch=19,calls;
        double bar=1;
        Fork() {gold=0;}
        @Override public int cell(int x,int z) {return 20;}
        @Override public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample sample) {
            calls++;
            return branch<0?null:new PlacerTraps.Site(branch,.5,-.3,.01,.8,0,0,0,bar,0,0,0,0,0,0);
        }
    }

    private static StreamTin.Sample sample(Fork in,PlacerHost host,int reach) {
        return StreamTin.sample(in,0,80,0,host,c->c==19?1:0,c->reach);
    }

    @Test void onlyTheFeedingChannelCountsEvenWithNoGoldOrDiamond() {
        var in=new Fork();
        var sample=sample(in,COARSE,1);
        assertNull(sample.gold());
        assertEquals(1,sample.tin().richness());
        assertTrue(sample.tin().coarse());
        assertEquals(1,in.calls);
        var draw=StreamTin.draw(new PanStock(),sample,COARSE,0,0,0,.99,0);
        assertTrue(draw.showsTin()&&draw.recovered());
        assertTrue(draw.line().toString().contains("stream_tin.coarse"));
        in.branch=18;
        sample=sample(in,COARSE,1);
        assertNull(sample.tin());
        var stock=new PanStock();
        draw=StreamTin.draw(stock,sample,COARSE,0,0,0,0,0);
        assertFalse(draw.showsTin()||draw.recovered());
        assertEquals(0,stock.size());
    }

    @Test void dryBanksLakesFalseBedsAndUnsortedWaterDoNotQueryTin() {
        var in=new Fork();
        IntToDoubleFunction none=c->{throw new AssertionError("unexpected transport");};
        for(double water:new double[]{Double.NEGATIVE_INFINITY,Double.NaN,87}) {
            in.water=water;
            assertNull(StreamTin.sample(in,0,80,0,SAND,none,c->1).tin());
        }
        in.water=82;
        for(int y:new int[]{76,81})
            assertNull(StreamTin.sample(in,0,y,0,COARSE,none,c->1).tin());
        for(int y=77;y<=80;y++)
            assertNotNull(StreamTin.sample(in,0,y,0,COARSE,c->1,c->1).tin());
        for(var host:List.of(BLACK_SAND,FINE))
            assertNull(StreamTin.sample(in,0,80,0,host,none,c->1).tin());
        in.boulder=true;
        assertNull(StreamTin.sample(in,0,80,0,SAND,none,c->1).tin());
        in.boulder=false;
        in.bar=0;
        assertNull(StreamTin.sample(in,0,80,0,SAND,none,c->1).tin());
        in.branch=-1;
        assertNull(StreamTin.sample(in,0,80,0,SAND,none,c->1).tin());
    }

    @Test void hostPreferenceTurnsAsGrainsFineAndThinOut() {
        var in=new Fork();
        assertTrue(sample(in,COARSE,6).tin().richness()>sample(in,SAND,6).tin().richness());
        assertTrue(sample(in,COARSE,7).tin().richness()<sample(in,SAND,7).tin().richness());
        for(double value:new double[]{0,.01,Double.NaN})
            assertNull(StreamTin.sample(in,0,80,0,SAND,c->value,c->7).tin());
        var far=StreamTin.sample(in,0,80,0,SAND,c->.08,c->23);
        var trace=StreamTin.draw(new PanStock(),far,SAND,0,0,0,0,.5);
        assertFalse(trace.recovered());
        assertTrue(trace.showsTin());
        assertTrue(trace.line().toString().contains("stream_tin.fine"));
    }

    @Test void sharedDepletionSurvivesReloadAndFloods() {
        var sample=sample(new Fork(),COARSE,0);
        var data=new GoldPanSavedData();data.touch(100);
        var first=StreamTin.draw(data.stock(),sample,COARSE,0,0,100,0,.4);
        assertTrue(first.recovered());
        var json=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow();
        var saved=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow();
        assertEquals(.7,saved.stock().stock(0,0,100),1e-6);
        assertEquals(.85,saved.stock().stock(0,1,100),1e-6);
        assertFalse(StreamTin.draw(saved.stock(),sample,COARSE,0,0,100,0,.4).recovered());
        for(int i=0;i<2;i++) assertTrue(StreamTin.draw(saved.stock(),sample,COARSE,0,0,100,0,0).recovered());
        var low=StreamTin.draw(saved.stock(),sample,COARSE,0,0,100,0,0);
        assertFalse(low.recovered());
        assertTrue(low.line().toString().contains("gold_pan.panned_out"));
        for(int i=1;i<=6;i++) saved.stock().sweep(100+i*200L,64,(x,z)->1000);
        assertEquals(0,saved.stock().size());
        assertTrue(StreamTin.draw(saved.stock(),sample,COARSE,0,0,1300,0,.4).recovered());
    }

    @Test void mixedBedCannotReplaceGoldOrChargeTwice() {
        var in=new Fork();in.gold=.75;
        var sample=sample(in,COARSE,1);
        assertEquals(1,in.calls);
        assertNotNull(sample.tin());
        for(double u:new double[]{0,.999}) for(double pocket:new double[]{0,.999}) {
            var stock=new PanStock();
            var draw=StreamTin.draw(stock,sample,COARSE,0,0,50,u,pocket);
            assertEquals(PanYield.pan(sample.gold(),COARSE,1,u,pocket),draw.gold());
            assertEquals(.7,stock.stock(0,0,50),1e-6);
            assertEquals(.85,stock.stock(0,1,50),1e-6);
            assertEquals(u>.99&&pocket==0,draw.recovered());
            assertEquals(draw.recovered(),draw.showsTin());
        }
    }

    @Test void oneNuggetTableAndExistingBronzePath() throws Exception {
        var data=Path.of("src/main/resources/data/realistic_worldgen");
        var loot=JsonParser.parseString(Files.readString(data.resolve("loot_table/pan/pan_tin.json"))).getAsJsonObject();
        var pools=loot.getAsJsonArray("pools");
        assertEquals(1,pools.size());
        var pool=pools.get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        var entries=pool.getAsJsonArray("entries");
        assertEquals(1,entries.size());
        assertEquals("realistic_worldgen:tin_nugget",entries.get(0).getAsJsonObject().get("name").getAsString());
        for(String id:List.of("tin_ingot_from_nuggets","bronze_ingot_from_copper_and_tin")) {
            var file=data.resolve("advancement/recipes/misc/"+id+".json");
            var adv=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            assertEquals("realistic_worldgen:"+id,adv.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        }
    }
}
