package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.HashSet;
import javax.imageio.ImageIO;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.RangeSelectItemModel;
import net.minecraft.resources.Identifier;
import java.util.Locale;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Radiation;

import static org.junit.jupiter.api.Assertions.*;

final class FeverThermometerTests {
    private static final String ASSETS = "assets/realistic_worldgen/";
    private static final String DATA = "data/realistic_worldgen/";
    private static final String TOOL = "realistic_worldgen:fever_thermometer";
    private static final Path RES = Path.of("src/main/resources");

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static JsonObject json(String name) throws IOException {
        return JsonParser.parseString(Files.readString(RES.resolve(name + ".json"))).getAsJsonObject();
    }

    @Test void earlyWarningAndSicknessBoundaries() {
        assertEquals(1, FeverThermometerItem.band(0));
        assertEquals(2, FeverThermometerItem.band(.01));
        assertEquals(2, FeverThermometerItem.band(Math.nextDown(Radiation.TIER_1)));
        assertEquals(3, FeverThermometerItem.band(Radiation.TIER_1));
        assertEquals(3, FeverThermometerItem.band(Math.nextDown(Radiation.TIER_2)));
        assertEquals(4, FeverThermometerItem.band(Radiation.TIER_2));
        assertEquals(4, FeverThermometerItem.band(Radiation.TIER_3));
    }

    @Test void enteringAndLeavingAFieldDoesNotInstantlyChangeTheReading() {
        double rate = Radiation.rate(1, 0, 0, 0);
        double dose = 0;
        assertEquals(1, FeverThermometerItem.band(dose));
        dose = Radiation.step(dose, rate);
        assertEquals(2, FeverThermometerItem.band(dose));
        for (int i = 1; i < 150; i++) dose = Radiation.step(dose, rate);
        assertEquals(3, FeverThermometerItem.band(dose));
        dose = Radiation.step(dose, 0);
        assertEquals(3, FeverThermometerItem.band(dose));
        for (int i = 1; i < Radiation.HALF_LIFE_SECONDS; i++) dose = Radiation.step(dose, 0);
        assertEquals(2, FeverThermometerItem.band(dose));
    }

    @Test void aSingleToolConsumesOneCompleteBatch() throws IOException {
        var recipe = json(DATA + "recipe/fever_thermometer");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        var costs = new java.util.HashMap<String, Integer>();
        for (var ingredient : recipe.getAsJsonArray("ingredients"))
            costs.merge(ingredient.getAsString(), 1, Integer::sum);
        assertEquals(java.util.Map.of("realistic_worldgen:gallium_nugget", 3, "realistic_worldgen:tin_nugget", 1,
                "realistic_worldgen:brass_ingot", 1, "minecraft:glass_bottle", 1), costs);
        var result = recipe.getAsJsonObject("result");
        assertEquals(1, result.has("count") ? result.get("count").getAsInt() : 1);
        assertFalse(result.has("components"));
    }

    @Test void brassTeachesOneQuietRecipeWithoutNamingTheFinds() throws IOException {
        var unlock = json(DATA + "advancement/recipes/tools/fever_thermometer");
        assertFalse(unlock.has("display"));
        var criteria = unlock.getAsJsonObject("criteria");
        assertEquals(Set.of("has_brass", "has_the_recipe"), criteria.keySet());
        assertEquals("realistic_worldgen:brass_ingot", criteria.getAsJsonObject("has_brass")
                .getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
        assertEquals(JsonParser.parseString("[[\"has_brass\",\"has_the_recipe\"]]"), unlock.get("requirements"));
        assertEquals(JsonParser.parseString("{\"recipes\":[\"" + TOOL + "\"]}"), unlock.get("rewards"));
        var recipe = json(DATA + "recipe/fever_thermometer");
        assertFalse(recipe.get("show_notification").getAsBoolean());
        assertEquals(TOOL, recipe.getAsJsonObject("result").get("id").getAsString());
        var labels = json(ASSETS + "lang/en_us");
        for (var key : List.of("item.", "tooltip.")) {
            String line = labels.get(key + "realistic_worldgen.fever_thermometer").getAsString();
            assertFalse(line.isBlank() || line.toLowerCase(Locale.ROOT).matches(".*(gallium|tin|bauxite|[0-9%]).*"));
        }
        assertFalse(labels.keySet().stream().anyMatch(k -> k.startsWith("message.realistic_worldgen.fever_thermometer")));
    }

    @Test void sameFourReadableHeightsInHandAndInventory() throws IOException {
        var entry = json(ASSETS + "items/fever_thermometer").getAsJsonObject("model");
        var face = Identifier.parse(entry.get("model").getAsString());
        var base = new CuboidItemModelWrapper.Unbaked(face, Optional.empty(), List.of());
        var stock = new ClientItem(base, ClientItem.Properties.DEFAULT);
        var id = Identifier.parse(TOOL);
        var instrument = FeverThermometerModels.extend(id, stock);
        var gauge = assertInstanceOf(RangeSelectItemModel.Unbaked.class, instrument.model());
        assertSame(base, gauge.fallback().orElseThrow());
        assertEquals(1f, gauge.scale());
        assertEquals(4, gauge.entries().size());
        var models = new HashSet<Identifier>();
        gauge.resolveDependencies(models::add);
        assertEquals(5, models.size());
        int last = 16;
        for (int i = 0; i <= 4; i++) {
            var model = i == 0 ? face : face.withSuffix("_" + i);
            assertTrue(models.contains(model));
            if (i > 0) {
                var choice = gauge.entries().get(i - 1);
                assertEquals((float) i, choice.threshold());
                assertEquals(model, assertInstanceOf(CuboidItemModelWrapper.Unbaked.class, choice.model()).model());
            }
            var asset = json(ASSETS + "models/" + model.getPath());
            assertEquals("minecraft:item/generated", asset.get("parent").getAsString());
            var texture = Identifier.parse(asset.getAsJsonObject("textures").get("layer0").getAsString());
            assertEquals("realistic_worldgen", texture.getNamespace());
            var tile = ImageIO.read(RES.resolve(ASSETS + "textures/" + texture.getPath() + ".png").toFile());
            assertEquals(16, tile.getWidth());
            assertEquals(16, tile.getHeight());
            // First pale row of the liquid in the centre of the dark glass tube.
            int top = 2;
            while (top < 14 && (tile.getRGB(8, top) & 255) < 190) top++;
            assertTrue(top <= last - 2, "Two or more pixels of rise at step " + i);
            last = top;
        }
        assertEquals(2, last);
    }

    @Test void respectsReplacedModelsAndOnlyHooksThisInstrument() throws IOException {
        var entries = json("fabric.mod").getAsJsonObject("entrypoints");
        assertTrue(entries.getAsJsonArray("client").asList().stream()
                .anyMatch(e -> e.getAsString().equals(FeverThermometerModels.class.getName())));
        var custom = new ClientItem(new CuboidItemModelWrapper.Unbaked(Identifier.parse("pack:item/meter"),
                Optional.empty(), List.of()), ClientItem.Properties.DEFAULT);
        var id = Identifier.parse(TOOL);
        assertSame(custom, FeverThermometerModels.extend(id, custom));
        var ours = new ClientItem(new CuboidItemModelWrapper.Unbaked(id.withPrefix("item/"),
                Optional.empty(), List.of()), ClientItem.Properties.DEFAULT);
        assertSame(ours, FeverThermometerModels.extend(Identifier.parse("realistic_worldgen:thermometer"), ours));
        var changed = FeverThermometerModels.extend(id, ours);
        assertSame(changed, FeverThermometerModels.extend(id, changed));
    }
}
