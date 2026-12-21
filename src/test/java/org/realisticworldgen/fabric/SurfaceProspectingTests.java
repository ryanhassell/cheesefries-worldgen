package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceProspecting.Stain.*;

class SurfaceProspectingTests {
    private static Deposit body(Type type) {
        return new Deposit(type,931,0,0,57,30,20,2,.2,2,8,0,.15,true,false,null);
    }

    private static SurfaceProspecting sample(Deposit body,Ore ore,int depth,int x0,int z0) {
        var out=new SurfaceProspecting();
        for(int i=0;i<256;i++) out.record(i,depth,ore,body,x0+(i&15),z0+(i>>4));
        return out;
    }

    private static Set<Integer> check(SurfaceProspecting surface,boolean dry,SurfaceProspecting.Stain expected) {
        var hits=new HashSet<Integer>();
        for(int i=0;i<256;i++) {
            var stain=surface.stain(i,i%16,i/16,(x,z)->dry);
            if(stain!=null) {
                assertEquals(expected,stain);
                hits.add(i);
            }
        }
        return hits;
    }

    @Test void missingDeepAndUnrelatedSourcesStaySilent() {
        var body=body(Type.GOLD_LODE);
        assertTrue(check(new SurfaceProspecting(),true,null).isEmpty());
        for(int depth:new int[]{0,25,100})
            assertTrue(check(sample(body,Ore.GOLD,depth,0,0),false,null).isEmpty());
        for(Ore ore:new Ore[]{null,Ore.DIAMOND,Ore.URANIUM,Ore.COAL,Ore.REDSTONE})
            assertTrue(check(sample(body,ore,3,0,0),true,null).isEmpty());
        for(Type type:new Type[]{Type.IRON_CRUST,Type.LATERITE_IRON})
            assertTrue(check(sample(body(type),Ore.IRON,2,0,0),true,null).isEmpty());
        var limit=check(sample(body,Ore.GOLD,24,0,0),false,RUST);
        assertFalse(limit.isEmpty());
        assertTrue(check(sample(body,Ore.GOLD,1,0,0),false,RUST).containsAll(limit));
    }

    @Test void secondarySilverAndZincAlsoLeaveRust() {
        for(var ore:new Ore[]{Ore.SILVER,Ore.ZINC,Ore.LEAD,Ore.TIN,Ore.IRON,Ore.GOLD}) {
            var type=switch(ore) {
                case SILVER,GOLD->Type.EPITHERMAL_GOLD;
                case ZINC,LEAD->Type.GALENA_ZINC;
                case TIN->Type.GREISEN_TIN;
                default->Type.BANDED_IRON;
            };
            assertFalse(check(sample(body(type),ore,9,0,0),true,RUST).isEmpty());
        }
    }

    @Test void copperTracksClimateAndFracturesAcrossWrap() {
        var body=body(Type.PORPHYRY_COPPER);
        var source=sample(body,Ore.COPPER,3,0,0);
        var shape=check(source,false,GREEN);
        assertEquals(shape,check(source,true,BLUE));
        assertEquals(shape,check(sample(body.shifted(-4096,4096),Ore.COPPER,3,-4096,4096),true,BLUE));
        assertTrue(shape.size()>5&&shape.size()<220);
        assertTrue(shape.stream().anyMatch(i->!shape.contains((i%16)*16+i/16)),"equal radius, different stain");
    }

    @Test void shallowerShowingWinsInEitherOrder() {
        var gold=body(Type.GOLD_LODE);
        var copper=body(Type.REDBED_COPPER);
        var first=sample(gold,Ore.GOLD,11,0,0);
        var second=sample(copper,Ore.COPPER,4,0,0);
        for(int i=0;i<256;i++) {
            first.record(i,4,Ore.COPPER,copper,i%16,i/16);
            second.record(i,11,Ore.GOLD,gold,i%16,i/16);
        }
        var expected=check(first,false,GREEN);
        assertFalse(expected.isEmpty());
        assertEquals(expected,check(second,false,GREEN));
    }

    @Test void bothCopperSamplesCanBeMinedAndKept() throws IOException {
        var resources=Path.of("src/main/resources");
        var assets=resources.resolve("assets/realistic_worldgen");
        var lang=JsonParser.parseString(Files.readString(assets.resolve("lang/en_us.json"))).getAsJsonObject();
        for(String id:new String[]{"gossan_green","gossan_blue"}) {
            for(String folder:new String[]{"blockstates","models/block","items"})
                assertTrue(Files.readString(assets.resolve(folder+"/"+id+".json")).contains("realistic_worldgen:block/"+id));
            assertTrue(Files.size(assets.resolve("textures/block/"+id+".png"))>0);
            for(String tag:new String[]{"mineable/pickaxe","blocks_motion_no_leaves"})
                assertTrue(Files.readString(resources.resolve("data/minecraft/tags/block/"+tag+".json")).contains("realistic_worldgen:"+id));
            assertTrue(lang.has("block.realistic_worldgen."+id));
            assertTrue(lang.has("tooltip.realistic_worldgen.prospect."+id));
            var table=JsonParser.parseString(Files.readString(resources.resolve("data/realistic_worldgen/loot_table/blocks/"+id+".json")));
            var entries=table.getAsJsonObject().getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries");
            assertEquals(1,entries.size());
            assertEquals("realistic_worldgen:"+id,entries.get(0).getAsJsonObject().get("name").getAsString());
        }
    }
}
