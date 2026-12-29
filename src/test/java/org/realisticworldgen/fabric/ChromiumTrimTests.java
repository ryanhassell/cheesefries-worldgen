package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ChromiumTrimTests {
    private static final Path RES = Path.of("src/main/resources");
    private static final String ASSETS = "assets/realistic_worldgen/";
    private static final String PALETTE = "realistic_worldgen:trim/chromium";

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static JsonObject read(String path) throws IOException {
        return JsonParser.parseString(Files.readString(RES.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void additiveSmithingIngredientOnly() throws IOException {
        var tag = read("data/minecraft/tags/item/trim_materials");
        assertFalse(tag.get("replace").getAsBoolean());
        assertEquals(List.of("realistic_worldgen:chromium_ingot", "realistic_worldgen:nickel_ingot",
                        "realistic_worldgen:ilmenite", "realistic_worldgen:apatite", "realistic_worldgen:scheelite",
                        "realistic_worldgen:kyanite", "realistic_worldgen:rhodochrosite", "realistic_worldgen:topaz",
                        "realistic_worldgen:tourmaline", "realistic_worldgen:ruby", "realistic_worldgen:sapphire",
                        "realistic_worldgen:jade", "realistic_worldgen:opal", "realistic_worldgen:fluorite"),
                tag.getAsJsonArray("values").asList().stream().map(v -> v.getAsString()).toList());
        assertEquals("realistic_worldgen:chromium_ingot", tag.getAsJsonArray("values").get(0).getAsString());
        assertTrue(read("fabric.mod").getAsJsonObject("entrypoints").getAsJsonArray("client").asList().stream()
                .anyMatch(value -> value.getAsString().equals("org.realisticworldgen.client.ChromiumTrimModels")));
    }

    @Test void savedTrimResolvesToTheSamePaletteAndTranslation() throws IOException {
        var materials = new MappedRegistry<>(Registries.TRIM_MATERIAL, Lifecycle.stable());
        var patterns = new MappedRegistry<>(Registries.TRIM_PATTERN, Lifecycle.stable());
        var row = read("data/realistic_worldgen/trim_material/chromium");
        var material = TrimMaterial.DIRECT_CODEC.parse(JsonOps.INSTANCE, row).getOrThrow();
        assertEquals(Identifier.parse(PALETTE), material.paletteId());
        var translation = row.getAsJsonObject("description").get("translate").getAsString();
        assertEquals("Chromium", read(ASSETS + "lang/en_us").get(translation).getAsString());
        Registry.register(materials, Identifier.parse("realistic_worldgen:chromium"), material);
        try (var in = getClass().getResourceAsStream("/data/minecraft/trim_pattern/coast.json")) {
            assertNotNull(in);
            var pattern = JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
            Registry.register(patterns, Identifier.parse("coast"), TrimPattern.DIRECT_CODEC.parse(JsonOps.INSTANCE, pattern).getOrThrow());
        }
        var ops = new RegistryAccess.ImmutableRegistryAccess(List.of(materials.freeze(), patterns.freeze()))
                .createSerializationContext(JsonOps.INSTANCE);
        var saved = JsonParser.parseString("{\"material\":\"realistic_worldgen:chromium\",\"pattern\":\"minecraft:coast\"}");
        var result = ArmorTrim.CODEC.parse(ops, saved).getOrThrow();
        assertSame(material, result.material().value());
        assertEquals(saved, ArmorTrim.CODEC.encodeStart(ops, result).getOrThrow());
        var png = RES.resolve(ASSETS + "textures/palettes/trim/chromium.png");
        var image = javax.imageio.ImageIO.read(png.toFile());
        assertEquals(8, image.getWidth());
        assertEquals(1, image.getHeight());
        for (int i = 0; i < 8; i++) assertEquals(255, image.getRGB(i, 0) >>> 24);
    }

    @Test void everyIconInheritsItsOwnBaseWithTheSamePalette() throws IOException {
        var source = read("assets/minecraft/atlases/items").getAsJsonArray("sources").get(0).getAsJsonObject();
        assertEquals("minecraft:trim_base", source.get("palette_key").getAsString());
        assertEquals(PALETTE, source.getAsJsonObject("permutations").get("realistic_worldgen_chromium").getAsString());
        for (var slot : List.of("helmet", "chestplate", "leggings", "boots")) {
            var sprite = "minecraft:trims/items/" + slot + "_trim";
            assertTrue(source.getAsJsonArray("textures").asList().stream().anyMatch(v -> sprite.equals(v.getAsString())));
            for (var set : List.of("leather", "chainmail", "copper", "iron", "golden", "diamond", "netherite",
                    "turtle", "bronze", "lead")) {
                if (set.equals("turtle") && !slot.equals("helmet")) continue;
                var name = set + "_" + slot;
                var model = read(ASSETS + "models/item/chromium_trim/" + name);
                var namespace = set.equals("bronze") || set.equals("lead") ? "realistic_worldgen" : "minecraft";
                assertEquals(namespace + ":item/" + name, model.get("parent").getAsString());
                var layers = model.getAsJsonObject("textures");
                assertEquals(1, layers.size());
                assertEquals(sprite + "_realistic_worldgen_chromium",
                        layers.get(set.equals("leather") ? "layer2" : "layer1").getAsString());
            }
        }
    }
}
