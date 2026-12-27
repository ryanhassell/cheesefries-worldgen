package org.realisticworldgen.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FieldMineralsTests {
    private static final String NS="realistic_worldgen:";
    private static final String ART="assets/realistic_worldgen/";
    private static final String DATA="data/realistic_worldgen/";
    private static final List<String> ROCKS=List.of("gabbro","anorthosite","phosphorite");
    private static final Map<String,String> ORES=Map.of("gabbro_nickel_ore","pentlandite",
            "anorthosite_titanium_ore","ilmenite","phosphorite_apatite_ore","apatite","skarn_tungsten_ore","scheelite");
    private static final List<String> SAMPLES=List.of("pentlandite","ilmenite","apatite","scheelite","nickel_ingot");

    private static JsonObject read(String key) throws IOException {
        try(var stream=FieldMineralsTests.class.getResourceAsStream("/"+key+".json")) {
            assertNotNull(stream,key);
            return JsonParser.parseString(new String(stream.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Set<String> entries(JsonElement list) {
        Set<String> out=new LinkedHashSet<>();
        for(var entry:list.getAsJsonArray()) {
            String key=entry.isJsonObject()?entry.getAsJsonObject().get("id").getAsString():entry.getAsString();
            assertTrue(out.add(key),key);
        }
        return out;
    }

    private static Set<String> tag(String path) throws IOException {
        var tag=read("data/"+path);
        assertFalse(tag.has("replace")&&tag.get("replace").getAsBoolean(),path);
        return entries(tag.get("values"));
    }

    private static Set<String> blocks() {
        var result=new LinkedHashSet<>(ROCKS);
        result.addAll(ORES.keySet());
        return result;
    }

    @Test void publicFieldsMatchRegisteredPaths() throws Exception {
        for(var type:List.of(Block.class,Item.class)) {
            for(var key:type==Block.class?blocks():SAMPLES) {
                var field=FieldMinerals.class.getField(key.toUpperCase(Locale.ROOT));
                assertEquals(type,field.getType());
                assertTrue(Modifier.isStatic(field.getModifiers())&&Modifier.isFinal(field.getModifiers()));
            }
        }
    }

    @Test void hostItemsRemainCubesAndFacesHaveNoInventoryForms() throws IOException {
        var names=read(ART+"lang/en_us");
        for(var key:blocks()) {
            String model=NS+"block/"+key;
            var state=read(ART+"blockstates/"+key).getAsJsonObject("variants");
            assertEquals(1,state.size());
            assertEquals(model,state.getAsJsonObject("").get("model").getAsString());
            var cube=read(ART+"models/block/"+key);
            assertEquals("minecraft:block/cube_all",cube.get("parent").getAsString());
            assertEquals(model,cube.getAsJsonObject("textures").get("all").getAsString());
            assertTrue(names.has("block.realistic_worldgen."+key));
            if(ROCKS.contains(key)) {
                var form=read(ART+"items/"+key).getAsJsonObject("model");
                assertEquals("minecraft:model",form.get("type").getAsString());
                assertEquals(model,form.get("model").getAsString());
            } else {
                assertNull(getClass().getResource("/"+ART+"items/"+key+".json"));
                assertNull(getClass().getResource("/"+ART+"models/item/"+key+".json"));
                assertFalse(names.has("item.realistic_worldgen."+key));
            }
        }
        for(var key:SAMPLES) {
            String model=NS+"item/"+key;
            assertTrue(names.has("item.realistic_worldgen."+key));
            var form=read(ART+"items/"+key).getAsJsonObject("model");
            assertEquals("minecraft:model",form.get("type").getAsString());
            assertEquals(model,form.get("model").getAsString());
            var icon=read(ART+"models/item/"+key);
            assertEquals("minecraft:item/generated",icon.get("parent").getAsString());
            assertEquals(model,icon.getAsJsonObject("textures").get("layer0").getAsString());
        }
    }

    @Test void onlyHostsCanBeReplacedAndCrafted() throws IOException {
        var picks=tag("minecraft/tags/block/mineable/pickaxe");
        var solid=tag("minecraft/tags/block/blocks_motion_no_leaves");
        var stone=tag("minecraft/tags/block/needs_stone_tool");
        var iron=tag("minecraft/tags/block/needs_iron_tool");
        for(var key:blocks()) {
            String id=NS+key;
            assertTrue(picks.contains(id)&&solid.contains(id),key);
            assertEquals(key.equals("phosphorite_apatite_ore"),stone.contains(id),key);
            assertEquals(ORES.containsKey(key)&&!key.equals("phosphorite_apatite_ore"),iron.contains(id),key);
            for(String path:List.of("block/base_stone_overworld","block/stone_ore_replaceables",
                    "item/stone_crafting_materials","item/stone_tool_materials"))
                assertEquals(ROCKS.contains(key),tag("minecraft/tags/"+path).contains(id),path+" "+key);
        }
    }

    @Test void ordinaryDropsAndFortuneUseTheSameMineralEvenWithSilkTouch() throws IOException {
        for(String key:blocks()) {
            var loot=read(DATA+"loot_table/blocks/"+key);
            assertEquals("minecraft:block",loot.get("type").getAsString());
            assertEquals(NS+"blocks/"+key,loot.get("random_sequence").getAsString());
            var pools=loot.getAsJsonArray("pools");
            assertEquals(1,pools.size());
            var pool=pools.get(0).getAsJsonObject();
            assertEquals(1,pool.get("rolls").getAsInt());
            assertEquals(1,pool.getAsJsonArray("entries").size());
            var entry=pool.getAsJsonArray("entries").get(0).getAsJsonObject();
            assertEquals("minecraft:item",entry.get("type").getAsString());
            assertEquals(NS+ORES.getOrDefault(key,key),entry.get("name").getAsString());
            if(ROCKS.contains(key)) {
                assertEquals("minecraft:survives_explosion",pool.getAsJsonObject("condition").get("type").getAsString());
            } else {
                assertFalse(loot.toString().contains("silk_touch"));
                var mods=entry.getAsJsonArray("modifier");
                assertEquals(2,mods.size());
                var bonus=mods.get(0).getAsJsonObject();
                assertEquals("minecraft:apply_bonus",bonus.get("type").getAsString());
                assertEquals("minecraft:fortune",bonus.get("enchantment").getAsString());
                assertEquals("minecraft:ore_drops",bonus.get("formula").getAsString());
                assertEquals("minecraft:explosion_decay",mods.get(1).getAsJsonObject().get("type").getAsString());
            }
        }
    }

    private static JsonObject unlocked(String path,String category,String material) throws IOException {
        var unlock=read(DATA+"advancement/recipes/"+category+"/"+path);
        var rules=unlock.getAsJsonObject("criteria");
        assertEquals("minecraft:inventory_changed",rules.getAsJsonObject("has_ingredient").get("trigger").getAsString());
        var items=rules.getAsJsonObject("has_ingredient").getAsJsonObject("conditions").getAsJsonArray("items");
        assertEquals(NS+material,items.get(0).getAsJsonObject().get("items").getAsString());
        var known=rules.getAsJsonObject("has_the_recipe");
        assertEquals("minecraft:recipe_unlocked",known.get("trigger").getAsString());
        assertEquals(NS+path,known.getAsJsonObject("conditions").get("recipes").getAsString());
        assertEquals(1,unlock.getAsJsonArray("requirements").size());
        assertEquals(Set.of("has_ingredient","has_the_recipe"),entries(unlock.getAsJsonArray("requirements").get(0)));
        assertEquals(Set.of(NS+path),entries(unlock.getAsJsonObject("rewards").get("recipes")));
        return read(DATA+"recipe/"+path);
    }

    @Test void aBlastProducesOneIngotOrOneDyeWithoutAnOrdinaryFurnacePath() throws IOException {
        for(boolean metal:new boolean[]{true,false}) {
            String item=metal?"pentlandite":"ilmenite";
            String product=metal?"nickel_ingot":"white_dye";
            String name=product+"_from_blasting_"+item;
            var recipe=unlocked(name,"misc",item);
            assertEquals("minecraft:blasting",recipe.get("type").getAsString());
            assertEquals(NS+item,recipe.get("ingredient").getAsString());
            assertEquals(metal?200:100,recipe.get("cookingtime").getAsInt());
            assertEquals(metal?.7:.1,recipe.get("experience").getAsDouble(),.00001);
            var out=recipe.getAsJsonObject("result");
            assertEquals((metal?NS:"minecraft:")+product,out.get("id").getAsString());
            assertEquals(1,out.has("count")?out.get("count").getAsInt():1);
            assertNull(getClass().getResource("/"+DATA+"recipe/"+name.replace("blasting","smelting")+".json"));
        }
    }

    @Test void compassKeepsItsRedstoneAndOtherMetalsStayOut() throws IOException {
        var recipe=unlocked("compass_from_nickel","tools","nickel_ingot");
        var vanilla=read("data/minecraft/recipe/compass");
        assertEquals("minecraft:crafting_shaped",recipe.get("type").getAsString());
        assertEquals(vanilla.get("pattern"),recipe.get("pattern"));
        var keys=recipe.getAsJsonObject("key");
        assertEquals(Set.of("#","X"),keys.keySet());
        assertEquals("minecraft:redstone",keys.get("X").getAsString());
        assertEquals(NS+"nickel_ingot",keys.get("#").getAsString());
        assertEquals("minecraft:iron_ingot",vanilla.getAsJsonObject("key").get("#").getAsString());
        assertEquals("minecraft:compass",recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1,recipe.getAsJsonObject("result").get("count").getAsInt());
        assertEquals(Set.of(NS+"nickel_ingot"),tag("c/tags/item/ingots/nickel"));
        assertTrue(tag("c/tags/item/ingots").contains("#c:ingots/nickel"));
        for(var key:List.of("pentlandite","ilmenite","apatite","scheelite")) {
            String group=key.equals("pentlandite")||key.equals("ilmenite")?"raw_materials":"gems";
            assertTrue(tag("c/tags/item/"+group).contains("#c:"+group+"/"+key));
            assertEquals(Set.of(NS+key),tag("c/tags/item/"+group+"/"+key));
        }
    }
}
