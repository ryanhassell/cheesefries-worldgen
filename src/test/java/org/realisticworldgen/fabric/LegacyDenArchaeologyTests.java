package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyDenArchaeologyTests {
    private static JsonObject resource(String path) throws IOException {
        var root = Path.of("src/main/resources/data/realistic_worldgen");
        return JsonParser.parseString(Files.readString(root.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void savedBrushableKeysStillResolveWithoutMobs() throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var tags = new HashMap<TagKey<Item>, List<Holder<Item>>>();
        for (String material : List.of("bear_fat", "bear_hide")) {
            String path = "legacy_den/" + material;
            var data = resource("tags/item/" + path);
            assertEquals(1, TagFile.CODEC.parse(JsonOps.INSTANCE, data).getOrThrow().entries().size());
            var value = data.getAsJsonArray("values").get(0).getAsJsonObject();
            assertEquals("realistic_worldgen:" + material, value.get("id").getAsString());
            assertFalse(value.get("required").getAsBoolean());
            tags.put(TagKey.create(Registries.ITEM, Identifier.parse("realistic_worldgen:" + path)), List.of());
        }
        // Resolve the optional tags against a private, pending lookup without changing the global registry.
        var items = BuiltInRegistries.ITEM.prepareTagReload(new TagLoader.LoadResult<>(Registries.ITEM, tags));
        var vanilla = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var lookup = HolderLookup.Provider.create(Stream.concat(
                vanilla.listRegistries().filter(reg -> reg.key() != Registries.ITEM), Stream.of(items.lookup())));
        for (String key : List.of("bear_den_stash", "bear_den_old_find")) {
            var data = resource("loot_table/archaeology/" + key);
            assertEquals("minecraft:archaeology", data.get("type").getAsString());
            LootTable.DIRECT_CODEC.parse(lookup.createSerializationContext(JsonOps.INSTANCE), data).getOrThrow();
            var pools = data.getAsJsonArray("pools");
            assertEquals(1, pools.size());
            var pool = pools.get(0).getAsJsonObject();
            assertEquals(1, pool.get("rolls").getAsInt());
            int total = 0, optional = 0;
            for (var value : pool.getAsJsonArray("entries")) {
                var entry = value.getAsJsonObject();
                int weight = entry.get("weight").getAsInt();
                total += weight;
                if ("minecraft:tag".equals(entry.get("type").getAsString())) {
                    assertTrue(entry.get("expand").getAsBoolean(), "Empty tags must have no selection weight");
                    optional += weight;
                }
            }
            assertEquals(100, total);
            assertEquals(key.equals("bear_den_stash") ? 16 : 0, optional);
        }
    }
}
