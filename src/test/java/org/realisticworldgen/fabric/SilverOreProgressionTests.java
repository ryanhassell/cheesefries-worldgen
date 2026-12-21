package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class SilverOreProgressionTests {
    private static final String ID="realistic_worldgen:";
    private JsonObject read(String path) throws IOException {
        try(var stream=getClass().getResourceAsStream("/data/"+path+".json")) {
            assertNotNull(stream,path);
            return JsonParser.parseString(new String(stream.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    private void tag(String path,String member) throws IOException {
        assertTrue(read(path).getAsJsonArray("values").contains(new JsonPrimitive(member)),path);
    }

    private JsonObject unlocked(String folder,String name,String trigger) throws IOException {
        var adv=read("realistic_worldgen/advancement/recipes/"+folder+"/"+name);
        var criteria=adv.getAsJsonObject("criteria");
        var event=criteria.getAsJsonObject("has_ingredient");
        assertEquals("minecraft:inventory_changed",event.get("trigger").getAsString());
        var items=event.getAsJsonObject("conditions").getAsJsonArray("items");
        assertEquals(ID+trigger,items.get(0).getAsJsonObject().get("items").getAsString());
        var prior=criteria.getAsJsonObject("has_the_recipe").getAsJsonObject("conditions");
        assertEquals(ID+name,prior.get("recipes").getAsString());
        assertEquals(ID+name,adv.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        assertEquals(1,adv.getAsJsonArray("requirements").size());
        assertEquals(2,adv.getAsJsonArray("requirements").get(0).getAsJsonArray().size());
        return read("realistic_worldgen/recipe/"+name);
    }

    @Test void ironPickCanReachBothRawAndSilkTouchBranches() throws IOException {
        tag("minecraft/tags/block/mineable/pickaxe","#"+ID+"host_ores");
        tag("realistic_worldgen/tags/block/host_ores","#"+ID+"host_ores/silver");
        tag("minecraft/tags/block/needs_iron_tool","#"+ID+"host_ores/silver");
        tag("realistic_worldgen/tags/block/host_ores/silver",ID+"calcite_silver_ore");
        var loot=read("realistic_worldgen/loot_table/blocks/calcite_silver_ore");
        var alternatives=loot.getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries")
                .get(0).getAsJsonObject().getAsJsonArray("children");
        var silk=alternatives.get(0).getAsJsonObject();
        assertEquals("minecraft:tool/can_silk_touch",silk.get("condition").getAsString());
        assertEquals(ID+"calcite_silver_ore",silk.get("name").getAsString());
        assertEquals(ID+"raw_silver",alternatives.get(1).getAsJsonObject().get("name").getAsString());
    }

    @Test void rawAndSilkTouchSamplesTeachTheirOwnFurnaceAndBlastRecipes() throws IOException {
        tag("realistic_worldgen/tags/item/host_ores/silver",ID+"calcite_silver_ore");
        for(String method:new String[]{"smelting","blasting"}) {
            String prefix="silver_ingot_from_"+method+"_";
            var raw=unlocked("misc",prefix+"raw_silver","raw_silver");
            var ore=unlocked("misc",prefix+"host_silver_ores","calcite_silver_ore");
            assertEquals(ID+"raw_silver",raw.get("ingredient").getAsString());
            assertEquals("#"+ID+"host_ores/silver",ore.get("ingredient").getAsString());
            for(var recipe:new JsonObject[]{raw,ore}) {
                assertEquals("minecraft:"+method,recipe.get("type").getAsString());
                assertEquals(ID+"silver_ingot",recipe.getAsJsonObject("result").get("id").getAsString());
            }
        }
    }

    @Test void ingotsFinishTheLoopToNuggetsAndAUsefulTool() throws IOException {
        var nuggets=unlocked("misc","silver_nuggets_from_ingot","silver_ingot");
        assertEquals(ID+"silver_ingot",nuggets.getAsJsonArray("ingredients").get(0).getAsString());
        assertEquals(ID+"silver_nugget",nuggets.getAsJsonObject("result").get("id").getAsString());
        assertEquals(9,nuggets.getAsJsonObject("result").get("count").getAsInt());
        tag("realistic_worldgen/tags/item/silver_tool_materials",ID+"silver_ingot");
        var sword=unlocked("combat","silver_sword","silver_ingot");
        assertEquals("#"+ID+"silver_tool_materials",sword.getAsJsonObject("key").get("X").getAsString());
        assertEquals(ID+"silver_sword",sword.getAsJsonObject("result").get("id").getAsString());
    }
}
