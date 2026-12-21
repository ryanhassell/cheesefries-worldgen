package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class VeinFieldNotesTests {
    private JsonObject read(String path) throws IOException {
        try(var file=getClass().getResourceAsStream(path+".json")) {
            assertNotNull(file,path);
            return JsonParser.parseString(new String(file.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static final String NOTES="/data/realistic_worldgen/advancement/prospecting/";

    @Test void bothSamplesRequiredInEitherOrderAndTheKitAlsoOpensTheParent() throws IOException {
        var note=read(NOTES+"veins");
        var root=read(NOTES+"root");
        assertEquals("realistic_worldgen:prospecting/root",note.get("parent").getAsString());
        var rules=note.getAsJsonArray("requirements");
        assertEquals(2,rules.size());
        assertNotEquals(rules.get(0),rules.get(1));
        for(var group:rules) {
            assertEquals(1,group.getAsJsonArray().size());
            var criterion=note.getAsJsonObject("criteria").getAsJsonObject(group.getAsJsonArray().get(0).getAsString());
            assertEquals("minecraft:inventory_changed",criterion.get("trigger").getAsString());
        }
        var sample=root.getAsJsonObject("criteria").getAsJsonObject("sample").getAsJsonObject("conditions")
                .getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("items");
        var criteria=note.getAsJsonObject("criteria");
        var field=criteria.getAsJsonObject("field_sample").getAsJsonObject("conditions")
                .getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("items");
        var stones=criteria.getAsJsonObject("vein_rock").getAsJsonObject("conditions")
                .getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonArray("items");
        assertTrue(field.contains(new JsonPrimitive("realistic_worldgen:gold_pan")));
        for(var item:field) {
            assertTrue(sample.contains(item));
            assertFalse(stones.contains(item));
        }
        assertEquals(2,stones.size());
        assertTrue(stones.contains(new JsonPrimitive("minecraft:calcite")));
        assertTrue(stones.contains(new JsonPrimitive("realistic_worldgen:greisen")));
    }

    @Test void discoveryIsQuietTranslatedAndGivesNoLoot() throws IOException {
        var note=read(NOTES+"veins");
        assertFalse(note.has("rewards"));
        var display=note.getAsJsonObject("display");
        assertFalse(display.get("announce_to_chat").getAsBoolean());
        assertFalse(display.get("show_toast").getAsBoolean());
        var lang=read("/assets/realistic_worldgen/lang/en_us");
        for(String key:new String[]{"title","description"}) {
            var id=display.getAsJsonObject(key).get("translate").getAsString();
            assertFalse(lang.get(id).getAsString().isBlank());
        }
    }
}
