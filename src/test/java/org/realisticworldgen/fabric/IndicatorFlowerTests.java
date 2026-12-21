package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceProspecting.Flower.*;

class IndicatorFlowerTests {
    private static final Path RES=Path.of("src/main/resources");
    private static final Path ASSETS=RES.resolve("assets/realistic_worldgen");
    private static final Path DATA=RES.resolve("data/realistic_worldgen");

    private void verify(Type type,Ore ore,SurfaceProspecting.Flower expected,int depth) {
        var surface=new SurfaceProspecting();
        var body=new Deposit(type,879,8,8,55,16,18,3,.3,2,7,0,.12,true,false,null);
        int count=0;
        for(int i=0;i<256;i++) {
            assertNull(surface.flower(i));
            surface.record(i,depth,ore,body,i%16,i/16);
            if(surface.stain(i,i%16,i/16,(x,z)->false)!=null) continue;
            var flower=surface.flower(i);
            if(flower==null) continue;
            assertEquals(expected,flower);
            count++;
        }
        if(expected==null) assertEquals(0,count);
        else assertTrue(count>0&&count<100,"sparse wild plants in soil gaps "+count);
    }

    @Test void flowersRequireMatchingShallowOre() {
        verify(Type.PORPHYRY_COPPER,Ore.COPPER,COPPER,5);
        verify(Type.GALENA_ZINC,Ore.LEAD,VIOLET,12);
        verify(Type.SKARN_LEAD_ZINC,Ore.ZINC,VIOLET,8);
        verify(Type.REEF_PLATINUM,Ore.PLATINUM,ALYSSUM,24);
        verify(Type.SERPENTINE_JADE,Ore.JADE,ALYSSUM,9);
        verify(Type.GRANITE_URANIUM,Ore.URANIUM,MILKVETCH,6);
        verify(Type.GRANITE_URANIUM,Ore.URANIUM,null,25);
        verify(Type.GOLD_LODE,Ore.GOLD,null,1);
        verify(Type.KIMBERLITE_PIPE,Ore.DIAMOND,null,2);
    }

    private static JsonObject json(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    @Test void everySpecimenHasTwoWildLooksAndAnItem() throws IOException {
        for(var species:SurfaceProspecting.Flower.values()) {
            String path=species.path;
            var variants=json(ASSETS.resolve("blockstates/"+path+".json")).getAsJsonObject("variants").getAsJsonArray("");
            assertEquals(2,variants.size());
            for(int i=0;i<2;i++) {
                var name=path+(i==0?"_a":"_b");
                assertEquals("realistic_worldgen:block/"+name,variants.get(i).getAsJsonObject().get("model").getAsString());
                var model=json(ASSETS.resolve("models/block/"+name+".json"));
                assertEquals("minecraft:block/cross",model.get("parent").getAsString());
                assertTrue(Files.size(ASSETS.resolve("textures/block/"+name+".png"))>0);
            }
            assertTrue(Files.isRegularFile(ASSETS.resolve("items/"+path+".json")));
            assertTrue(Files.readString(DATA.resolve("loot_table/blocks/"+path+".json")).contains("realistic_worldgen:"+path));
            for(String tag:new String[]{"block/flowers","block/bee_attractive","item/flowers","item/bee_food"})
                assertTrue(Files.readString(RES.resolve("data/minecraft/tags/"+tag+".json")).contains("realistic_worldgen:"+path));
        }
    }

    @Test void anyFirstFindOpensTheQuietFieldNotes() throws IOException {
        var dir=DATA.resolve("advancement/prospecting");
        var root=json(dir.resolve("root.json"));
        var lang=json(ASSETS.resolve("lang/en_us.json"));
        for(String note:new String[]{"root","pan","flakes","black_sand","rust","copper","copper_flower",
                "zinc_violet","serpentine_alyssum","milkvetch"}) {
            var entry=json(dir.resolve(note+".json"));
            var display=entry.getAsJsonObject("display");
            assertFalse(display.get("announce_to_chat").getAsBoolean());
            assertFalse(display.get("show_toast").getAsBoolean());
            for(String part:new String[]{"title","description"})
                assertTrue(lang.has(display.getAsJsonObject(part).get("translate").getAsString()));
            if(!note.equals("root")) {
                var parent=entry.get("parent").getAsString().split("/")[1];
                assertTrue(Files.isRegularFile(dir.resolve(parent+".json")));
            }
            var sample=entry.getAsJsonObject("criteria").getAsJsonObject("sample");
            assertEquals("minecraft:inventory_changed",sample.get("trigger").getAsString());
            for(var item:sample.getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("items"))
                assertTrue(root.get("criteria").toString().contains(item.toString()));
        }
    }
}
