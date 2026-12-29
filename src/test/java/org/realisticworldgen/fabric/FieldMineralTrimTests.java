package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldMineralTrimTests {
    private static final Path RES = Path.of("src/main/resources");
    private static final String ASSETS = "assets/realistic_worldgen/";
    private static final List<String> NAMES = List.of("nickel", "ilmenite", "apatite", "scheelite",
            "kyanite", "rhodochrosite", "topaz", "tourmaline", "ruby", "sapphire", "jade", "opal", "fluorite");

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static JsonObject read(String path) throws IOException {
        return JsonParser.parseString(Files.readString(RES.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void componentSelectsTheSameMaterialThatSmithingAndSavedArmourUse() throws IOException {
        // Observe vanilla's deferred key without registering test items in the global registry.
        class Ingredient extends Item.Properties {
            ResourceKey<?> key;
            @Override public <T> Item.Properties delayedHolderComponent(DataComponentType<Holder<T>> type, ResourceKey<T> value) {
                if (type.equals(DataComponents.PROVIDES_TRIM_MATERIAL)) key = value;
                return super.delayedHolderComponent(type, value);
            }
        }
        assertEquals(NAMES, FieldMineralTrims.MATERIALS.stream().map(k -> k.identifier().getPath()).toList());
        // Sample construction must leave other specimens and host blocks alone.
        for (var other : List.of("cobaltite", "graphite", "barite", "celestine", "pyrolusite", "magnesite",
                "zircon", "monazite", "molybdenite", "bismuthinite", "spodumene", "columbite",
                "nickel", "pentlandite", "mica_schist", "dolostone", "dunite", "rhyolite", "granitic_pegmatite")) {
            var props = new Ingredient();
            assertSame(props, FieldMineralTrims.sample(props, other));
            assertNull(props.key, other);
        }
        var materials = new MappedRegistry<>(Registries.TRIM_MATERIAL, Lifecycle.stable());
        var patterns = new MappedRegistry<>(Registries.TRIM_PATTERN, Lifecycle.stable());
        try (var in = getClass().getResourceAsStream("/data/minecraft/trim_pattern/coast.json")) {
            assertNotNull(in);
            var json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            Registry.register(patterns, Identifier.parse("coast"), TrimPattern.DIRECT_CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        }
        var lang = read(ASSETS + "lang/en_us");
        for (var name : NAMES) {
            var id = Identifier.parse("realistic_worldgen:" + name);
            var props = new Ingredient();
            assertSame(props, FieldMineralTrims.trim(props, name));
            assertEquals(ResourceKey.create(Registries.TRIM_MATERIAL, id), props.key);
            if (List.of("kyanite", "rhodochrosite", "topaz", "tourmaline").contains(name)) {
                var specimen = new Ingredient();
                assertSame(specimen, FieldMineralTrims.sample(specimen, name));
                assertEquals(props.key, specimen.key);
            }
            var row = read("data/realistic_worldgen/trim_material/" + name);
            var material = TrimMaterial.DIRECT_CODEC.parse(JsonOps.INSTANCE, row).getOrThrow();
            assertEquals(id.withPrefix("trim/"), material.paletteId());
            var key = row.getAsJsonObject("description").get("translate").getAsString();
            assertEquals("trim_material.realistic_worldgen." + name, key);
            assertEquals(Character.toUpperCase(name.charAt(0)) + name.substring(1), lang.get(key).getAsString());
            Registry.register(materials, id, material);
        }
        var ops = new RegistryAccess.ImmutableRegistryAccess(List.of(materials.freeze(), patterns.freeze()))
                .createSerializationContext(JsonOps.INSTANCE);
        var coast = patterns.getOrThrow(ResourceKey.create(Registries.TRIM_PATTERN, Identifier.parse("coast")));
        var helmet = new ItemStack(Holder.direct(Items.IRON_HELMET));
        var blank = new ItemStack(Holder.direct(Items.STICK));
        assertTrue(SmithingTrimRecipe.applyTrim(helmet, blank, coast).isEmpty());
        for (var name : NAMES) {
            var id = Identifier.parse("realistic_worldgen:" + name);
            var additive = blank.copy();
            additive.set(DataComponents.PROVIDES_TRIM_MATERIAL, materials.getOrThrow(ResourceKey.create(Registries.TRIM_MATERIAL, id)));
            var result = SmithingTrimRecipe.applyTrim(helmet, additive, coast);
            var trim = result.get(DataComponents.TRIM);
            assertNotNull(trim);
            var saved = ArmorTrim.CODEC.encodeStart(ops, trim).getOrThrow();
            assertEquals(id.toString(), saved.getAsJsonObject().get("material").getAsString());
            assertEquals(trim, ArmorTrim.CODEC.parse(ops, saved).getOrThrow());
            assertTrue(SmithingTrimRecipe.applyTrim(result, additive, coast).isEmpty());
        }
        assertNull(helmet.get(DataComponents.TRIM));
        assertThrows(IllegalArgumentException.class, () -> FieldMineralTrims.trim(new Ingredient(), "pentlandite"));
    }

    @Test void paletteStepsAreOpaqueDistinctAndOrderedLikeTheVanillaKey() throws IOException {
        var colours = new HashSet<Integer>();
        for (var name : List.of("chromium", "nickel", "ilmenite", "apatite", "scheelite",
                "kyanite", "rhodochrosite", "topaz", "tourmaline", "ruby", "sapphire", "jade", "opal", "fluorite")) {
            var png = RES.resolve(ASSETS + "textures/palettes/trim/" + name + ".png");
            var image = ImageIO.read(png.toFile());
            assertEquals(8, image.getWidth());
            assertEquals(1, image.getHeight());
            int previous = 256000;
            for (int i = 0; i < 8; i++) {
                int pixel = image.getRGB(i, 0);
                assertEquals(255, pixel >>> 24);
                assertTrue(colours.add(pixel), name);
                int light = 299 * (pixel >> 16 & 255) + 587 * (pixel >> 8 & 255) + 114 * (pixel & 255);
                assertTrue(light < previous, name);
                previous = light;
            }
        }
    }

    @Test void fluoriteUsesTheLooseGemsOwnMintAndViolet() throws IOException {
        var gem = ImageIO.read(RES.resolve(ASSETS + "textures/item/fluorite.png").toFile());
        var colours = new HashSet<Integer>();
        for (int y = 0; y < gem.getHeight(); y++)
            for (int x = 0; x < gem.getWidth(); x++) colours.add(gem.getRGB(x, y));
        var trim = ImageIO.read(RES.resolve(ASSETS + "textures/palettes/trim/fluorite.png").toFile());
        for (int x = 0; x < 8; x++) assertTrue(colours.contains(trim.getRGB(x, 0)));
        assertEquals(0xFF52CDBC, trim.getRGB(1, 0));
        assertEquals(0xFFA889F2, trim.getRGB(2, 0));
    }

    @Test void everyFieldIconUsesItsMatchingAtlasPermutationAndArmourLayer() throws IOException {
        var source = read("assets/minecraft/atlases/items").getAsJsonArray("sources").get(0).getAsJsonObject();
        assertEquals("minecraft:paletted_permutations", source.get("type").getAsString());
        assertEquals("minecraft:trim_base", source.get("palette_key").getAsString());
        for (var name : NAMES) {
            String suffix = "realistic_worldgen_" + name;
            assertEquals("realistic_worldgen:trim/" + name, source.getAsJsonObject("permutations").get(suffix).getAsString());
            for (var slot : List.of("helmet", "chestplate", "leggings", "boots")) {
                var sprite = "minecraft:trims/items/" + slot + "_trim";
                assertTrue(source.getAsJsonArray("textures").asList().stream().anyMatch(v -> sprite.equals(v.getAsString())));
                for (var set : List.of("leather", "chainmail", "copper", "iron", "golden", "diamond", "netherite",
                        "turtle", "bronze", "lead")) {
                    if (set.equals("turtle") && !slot.equals("helmet")) continue;
                    var base = set + "_" + slot;
                    var model = read(ASSETS + "models/item/" + name + "_trim/" + base);
                    var namespace = set.equals("bronze") || set.equals("lead") ? "realistic_worldgen" : "minecraft";
                    assertEquals(namespace + ":item/" + base, model.get("parent").getAsString());
                    var layers = model.getAsJsonObject("textures");
                    assertEquals(1, layers.size());
                    assertEquals(sprite + "_" + suffix, layers.get(set.equals("leather") ? "layer2" : "layer1").getAsString());
                }
            }
        }
    }
}
