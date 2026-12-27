package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AdditionalMineralsTests {
    private static final String NS="realistic_worldgen:";
    private static final String ART="assets/realistic_worldgen/";
    private static final String DATA="data/realistic_worldgen/";
    private static final List<String> ROCKS=List.of("mica_schist","dolostone","dunite","rhyolite","granitic_pegmatite");
    private static final Set<String> STONE=Set.of("graphite","kyanite","barite","celestine","rhodochrosite",
            "pyrolusite","magnesite");

    private static String face(String key) {
        return AdditionalMinerals.host(key)+"_"+key+"_ore";
    }

    private static JsonObject read(String path) throws IOException {
        try(var in=AdditionalMineralsTests.class.getResourceAsStream("/"+path+".json")) {
            assertNotNull(in,path);
            return JsonParser.parseString(new String(in.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Set<String> tag(String path) throws IOException {
        var json=read("data/"+path);
        assertFalse(json.has("replace")&&json.get("replace").getAsBoolean(),path);
        var ids=new HashSet<String>();
        for(var entry:json.getAsJsonArray("values")) {
            var key=entry.isJsonObject()?entry.getAsJsonObject().get("id").getAsString():entry.getAsString();
            assertTrue(ids.add(key),key);
        }
        return ids;
    }

    @Test void stableCatalogueKeepsGraniteAndSandstoneAsVanillaHosts() {
        var expected=new LinkedHashMap<String,String>();
        for(var key:List.of("cobaltite","graphite","kyanite")) expected.put(key,"mica_schist");
        for(var key:List.of("barite","celestine","rhodochrosite","pyrolusite")) expected.put(key,"dolostone");
        expected.put("magnesite","dunite");
        for(var key:List.of("zircon","monazite")) expected.put(key,"sandstone");
        for(var key:List.of("molybdenite","bismuthinite")) expected.put(key,"granite");
        expected.put("topaz","rhyolite");
        for(var key:List.of("spodumene","columbite","tourmaline")) expected.put(key,"granitic_pegmatite");
        assertIterableEquals(expected.keySet(),AdditionalMinerals.ids());
        expected.forEach((key,host)->assertEquals(host,AdditionalMinerals.host(key)));
        assertNull(AdditionalMinerals.host("pentlandite"));
        assertThrows(UnsupportedOperationException.class,()->AdditionalMinerals.ids().remove("graphite"));
    }

    private static void cube(String path,JsonObject lang) throws IOException {
        String model=NS+"block/"+path;
        var state=read(ART+"blockstates/"+path).getAsJsonObject("variants");
        assertEquals(Set.of(""),state.keySet());
        assertEquals(model,state.getAsJsonObject("").get("model").getAsString());
        var cube=read(ART+"models/block/"+path);
        assertEquals("minecraft:block/cube_all",cube.get("parent").getAsString());
        assertEquals(model,cube.getAsJsonObject("textures").get("all").getAsString());
        assertTrue(lang.has("block.realistic_worldgen."+path),path);
    }

    private static void form(String path,String expected) throws IOException {
        var definition=read(ART+"items/"+path).getAsJsonObject("model");
        assertEquals("minecraft:model",definition.get("type").getAsString());
        assertEquals(NS+expected+path,definition.get("model").getAsString());
    }

    @Test void everyFaceHasOnlyAWorldModelAndEverySampleHasItsOwnIcon() throws IOException {
        var lang=read(ART+"lang/en_us");
        for(var rock:ROCKS) {
            cube(rock,lang);
            form(rock,"block/");
        }
        for(var key:AdditionalMinerals.ids()) {
            String block=face(key);
            cube(block,lang);
            for(String folder:List.of("items/","models/item/"))
                assertNull(getClass().getResource("/"+ART+folder+block+".json"),block);
            assertFalse(lang.has("item.realistic_worldgen."+block),block);
            assertTrue(lang.has("item.realistic_worldgen."+key),key);
            form(key,"item/");
            var model=read(ART+"models/item/"+key);
            assertEquals("minecraft:item/generated",model.get("parent").getAsString());
            assertEquals(NS+"item/"+key,model.getAsJsonObject("textures").get("layer0").getAsString());
        }
    }

    @Test void facesAreSolidWallsExcludedFromReplaceableStoneAndCrafting() throws IOException {
        var faces=tag("realistic_worldgen/tags/block/field_mineral_faces");
        var stone=tag("minecraft/tags/block/needs_stone_tool");
        var iron=tag("minecraft/tags/block/needs_iron_tool");
        var blocks=new HashSet<>(ROCKS);
        for(var key:AdditionalMinerals.ids()) {
            String block=face(key);
            assertTrue(blocks.add(block));
            assertEquals(STONE.contains(key),stone.contains(NS+block),block);
            assertEquals(!STONE.contains(key),iron.contains(NS+block),block);
        }
        var picks=tag("minecraft/tags/block/mineable/pickaxe");
        var solid=tag("minecraft/tags/block/blocks_motion_no_leaves");
        for(var block:blocks) {
            String id=NS+block;
            assertTrue(picks.contains(id)&&solid.contains(id),block);
            assertEquals(!ROCKS.contains(block),faces.contains(id),block);
            if(ROCKS.contains(block)) assertFalse(stone.contains(id)||iron.contains(id),block);
        }
        for(var path:List.of("block/base_stone_overworld","block/stone_ore_replaceables",
                "item/stone_crafting_materials","item/stone_tool_materials")) {
            var list=tag("minecraft/tags/"+path);
            for(var block:blocks) assertEquals(ROCKS.contains(block),list.contains(NS+block),path+" "+block);
            for(var sample:AdditionalMinerals.ids()) assertFalse(list.contains(NS+sample),path+" "+sample);
        }
    }

    @Test void rawMaterialsAndGemsContainOnlyLooseSpecimens() throws IOException {
        var gems=tag("c/tags/item/gems");
        var raw=tag("c/tags/item/raw_materials");
        for(var key:AdditionalMinerals.ids()) {
            boolean gem=gems.contains("#c:gems/"+key);
            assertNotEquals(gem,raw.contains("#c:raw_materials/"+key),key);
            assertEquals(Set.of(NS+key),tag("c/tags/item/"+(gem?"gems/":"raw_materials/")+key));
        }
    }

    private static JsonObject pool(String block) throws IOException {
        var json=read(DATA+"loot_table/blocks/"+block);
        assertEquals("minecraft:block",json.get("type").getAsString());
        assertEquals(NS+"blocks/"+block,json.get("random_sequence").getAsString());
        var pools=json.getAsJsonArray("pools");
        assertEquals(1,pools.size());
        var pool=pools.get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        assertEquals(1,pool.getAsJsonArray("entries").size());
        return pool;
    }

    @Test void stonesDropThemselvesAndSilkTouchNeverCreatesAPlaceableOre() throws IOException {
        for(var rock:ROCKS) {
            var pool=pool(rock);
            assertEquals("minecraft:survives_explosion",pool.getAsJsonObject("condition").get("type").getAsString());
            assertEquals(NS+rock,pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
        }
        for(var key:AdditionalMinerals.ids()) {
            var entry=pool(face(key)).getAsJsonArray("entries").get(0).getAsJsonObject();
            assertEquals("minecraft:item",entry.get("type").getAsString());
            assertEquals(NS+key,entry.get("name").getAsString());
            var modifiers=entry.getAsJsonArray("modifier");
            assertEquals(2,modifiers.size());
            var fortune=modifiers.get(0).getAsJsonObject();
            assertEquals("minecraft:apply_bonus",fortune.get("type").getAsString());
            assertEquals("minecraft:fortune",fortune.get("enchantment").getAsString());
            assertEquals("minecraft:ore_drops",fortune.get("formula").getAsString());
            assertEquals("minecraft:explosion_decay",modifiers.get(1).getAsJsonObject().get("type").getAsString());
        }
    }
}
