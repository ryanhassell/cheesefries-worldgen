package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KaolinTradeTests {
    private static final String OFFER = "realistic_worldgen:prospector/kaolin";

    @Test void keepEveryApprenticeListingEvenWhenAMapCanBeMade() throws IOException {
        for (int level = 1; level <= 5; level++) {
            var file = ProspectorTests.DATA.resolve("trade_set/prospector/level_" + level + ".json");
            var set = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            var trades = set.getAsJsonArray("trades").asList().stream().map(e -> e.getAsString()).toList();
            if (level != 2) {
                assertFalse(trades.contains(OFFER));
                continue;
            }
            assertEquals(List.of("realistic_worldgen:prospector/flint", "realistic_worldgen:prospector/lens",
                    "realistic_worldgen:prospector/workings", OFFER), trades);
            assertFalse(set.get("allow_duplicates").getAsBoolean());
            assertEquals(trades.size(), set.get("amount").getAsInt());
            assertEquals("realistic_worldgen:trade_set/prospector/level_2", set.get("random_sequence").getAsString());
        }
    }

    @Test void fourWholeClayBlocksStillNeedFiring() throws IOException {
        var data = ProspectorTests.DATA;
        var sale = JsonParser.parseString(Files.readString(data.resolve("villager_trade/prospector/kaolin.json"))).getAsJsonObject();
        assertEquals(JsonParser.parseString("{\"id\":\"minecraft:emerald\",\"count\":2}"), sale.get("wants"));
        assertEquals(JsonParser.parseString("{\"id\":\"realistic_worldgen:kaolin\",\"count\":4}"), sale.get("gives"));
        assertFalse(sale.has("additional_wants") || sale.has("given_item_modifier") || sale.has("merchant_predicate"));
        assertEquals(4, sale.get("max_uses").getAsInt());
        assertEquals(5, sale.get("xp").getAsInt());
        var fire = JsonParser.parseString(Files.readString(data.resolve("recipe/polished_kaolin.json"))).getAsJsonObject();
        assertEquals("minecraft:smelting", fire.get("type").getAsString());
        assertEquals(sale.getAsJsonObject("gives").get("id"), fire.get("ingredient"));
        assertEquals(200, fire.get("cookingtime").getAsInt());
        assertNull(SampleCatalog.family(net.minecraft.resources.Identifier.parse("realistic_worldgen:kaolin")));
    }
}
