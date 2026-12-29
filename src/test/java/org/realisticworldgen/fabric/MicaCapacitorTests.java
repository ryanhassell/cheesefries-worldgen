package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MicaCapacitorTests {
    @Test void eachSettingDischargesInFifteenStepsAndStops() {
        for (int rate = 1; rate <= 3; rate++) {
            int power = MicaFade.next(0, true, false);
            int interval = MicaFade.interval(rate);
            assertEquals(15, power);
            for (int step = 1; step <= 15; step++) {
                assertEquals(power, MicaFade.next(power, false, false), "neighbor update");
                power = MicaFade.next(power, false, true);
                assertEquals(15 - step, power);
            }
            assertEquals(List.of(30, 60, 120).get(rate - 1).intValue(), 15 * interval);
            assertEquals(0, MicaFade.next(power, false, true));
        }
    }

    @Test void powerRestoresAFullChargeEvenDuringAPendingTick() {
        for (int power = 0; power <= 15; power++) {
            assertEquals(15, MicaFade.next(power, true, false));
            assertEquals(15, MicaFade.next(power, true, true));
        }
    }

    private static JsonObject read(String name) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources", name + ".json"))).getAsJsonObject();
    }

    @Test void recoverOneRockOrOneFlakeWithoutChangingCassiterite() throws IOException {
        String data = "data/realistic_worldgen/";
        var pools = read(data + "loot_table/blocks/greisen").getAsJsonArray("pools");
        assertEquals(1, pools.size());
        var pool = pools.get(0).getAsJsonObject();
        assertEquals(1, pool.get("rolls").getAsInt());
        var entries = pool.getAsJsonArray("entries");
        assertEquals(1, entries.size());
        var choice = entries.get(0).getAsJsonObject();
        assertEquals("minecraft:alternatives", choice.get("type").getAsString());
        var drops = choice.getAsJsonArray("children");
        assertEquals("minecraft:tool/can_silk_touch", drops.get(0).getAsJsonObject().get("condition").getAsString());
        for (int i : List.of(0, 2))
            assertEquals("realistic_worldgen:greisen", drops.get(i).getAsJsonObject().get("name").getAsString());
        var split = drops.get(1).getAsJsonObject();
        assertEquals("minecraft:alternatives", split.get("type").getAsString());
        assertEquals("#minecraft:pickaxes", split.getAsJsonObject("condition").getAsJsonObject("predicate").get("items").getAsString());
        var flake = split.getAsJsonArray("children").get(0).getAsJsonObject();
        assertEquals("realistic_worldgen:mica_flake", flake.get("name").getAsString());
        var roll = flake.getAsJsonObject("condition");
        assertEquals("minecraft:fortune", roll.get("enchantment").getAsString());
        assertEquals(JsonParser.parseString("[0.25,0.33333334,0.5,1.0]"), roll.get("chances"));
        assertFalse(read(data + "loot_table/blocks/greisen_tin_ore").toString().contains("mica_flake"));
        assertEquals("realistic_worldgen:tin_ingot",
                read(data + "recipe/tin_ingot_from_smelting_raw_tin").getAsJsonObject("result").get("id").getAsString());
    }

    @Test void outputArrowAndVisibleSelectorMatchAllTwelveSettings() throws IOException {
        String assets = "assets/realistic_worldgen/";
        var states = read(assets + "blockstates/mica_capacitor").getAsJsonObject("variants");
        assertEquals(12, states.size());
        for (int rate = 1; rate <= 3; rate++) {
            String name = "block/mica_capacitor_" + rate;
            int angle = 0;
            for (String direction : List.of("north", "east", "south", "west")) {
                var entry = states.getAsJsonObject("facing=" + direction + ",rate=" + rate);
                assertEquals("realistic_worldgen:" + name, entry.get("model").getAsString());
                assertEquals(angle, entry.get("y").getAsInt());
                angle += 90;
            }
            var elements = read(assets + "models/" + name).getAsJsonArray("elements");
            var tab = elements.get(3).getAsJsonObject();
            assertEquals(4 * rate - 1, tab.getAsJsonArray("from").get(0).getAsInt());
            assertEquals(JsonParser.parseString("[7,0,9,2]"),
                    tab.getAsJsonObject("faces").getAsJsonObject("up").get("uv"));
        }
    }
}
