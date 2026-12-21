package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SilverFieldNotesTests {
    private JsonObject read(String path) throws IOException {
        try(var stream=getClass().getResourceAsStream(path+".json")) {
            assertNotNull(stream,path);
            return JsonParser.parseString(new String(stream.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void theFirstNuggetOrRawSampleOpensQuietNotesWithoutClaimingRiverOrigin() throws IOException {
        var folder="/data/realistic_worldgen/advancement/prospecting/";
        var note=read(folder+"silver");
        assertEquals("realistic_worldgen:prospecting/root",note.get("parent").getAsString());
        for(var adv:new JsonObject[]{note,read(folder+"root")}) {
            var display=adv.getAsJsonObject("display");
            assertFalse(display.get("show_toast").getAsBoolean());
            assertFalse(display.get("announce_to_chat").getAsBoolean());
            var trigger=adv.getAsJsonObject("criteria").getAsJsonObject("sample");
            assertEquals("minecraft:inventory_changed",trigger.get("trigger").getAsString());
            var samples=trigger.getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("items");
            for(String id:new String[]{"silver_nugget","raw_silver"})
                assertTrue(samples.contains(new com.google.gson.JsonPrimitive("realistic_worldgen:"+id)));
        }
        var lang=read("/assets/realistic_worldgen/lang/en_us");
        for(String key:new String[]{"title","description"}) {
            var id=note.getAsJsonObject("display").getAsJsonObject(key).get("translate").getAsString();
            assertFalse(lang.get(id).getAsString().isBlank());
        }
    }

    @Test void nuggetUnlocksTwoExistingRecipesWithRealOutputs() throws IOException {
        for(var entry:Map.of("combat/silver_arrow",4,"misc/silver_ingot_from_nuggets",1).entrySet()) {
            String path=entry.getKey(),id=path.substring(path.indexOf('/')+1);
            var unlock=read("/data/realistic_worldgen/advancement/recipes/"+path);
            assertEquals("realistic_worldgen:"+id,unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
            var has=unlock.getAsJsonObject("criteria").getAsJsonObject("has_ingredient").getAsJsonObject("conditions");
            assertEquals("realistic_worldgen:silver_nugget",has.getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
            var recipe=read("/data/realistic_worldgen/recipe/"+id);
            assertTrue(recipe.toString().contains("realistic_worldgen:silver_nugget"));
            var result=recipe.getAsJsonObject("result");
            assertEquals(entry.getValue(),result.get("count").getAsInt());
            assertEquals("realistic_worldgen:"+(entry.getValue()==4?"silver_arrow":"silver_ingot"),result.get("id").getAsString());
        }
    }
}
