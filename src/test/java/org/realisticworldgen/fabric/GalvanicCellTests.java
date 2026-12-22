package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.biome.Biome;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.GalvanicCellReading.*;

class GalvanicCellTests {
    private static final BlockPos CELL = new BlockPos(15, 80, -1);
    private static final String ID = "realistic_worldgen:galvanic_cell";

    @Test void dryOceanDoesNotPowerAndLocalRainTestsTheAirAboveTheCell() {
        var visited = new HashSet<BlockPos>();
        assertEquals(0, measure(CELL, p -> true, p -> {
            assertTrue(visited.add(p));
            assertEquals(1, CELL.distManhattan(p));
            return DRY;
        }, p -> fail("dry ocean needs no biome lookup"), p -> false));
        assertEquals(6, visited.size());
        assertEquals(7, measure(CELL, p -> true, p -> DRY, p -> fail(), CELL.above()::equals));
    }

    @Test void planetRoofSnowAndDryLocalColumnStayOff() {
        for (var phase : Biome.Precipitation.values()) {
            for (boolean exposed : new boolean[]{false, true}) {
                int result = measure(CELL, p -> true, p -> DRY, p -> fail(),
                        p -> PlanetGlobalWeather.exposed(exposed, () -> phase) == Biome.Precipitation.RAIN);
                assertEquals(exposed && phase == Biome.Precipitation.RAIN ? 7 : 0, result);
            }
        }
    }

    @Test void eachWaterFaceUsesCellBiomeEvenAcrossTheCoast() {
        for (Direction direction : Direction.values()) {
            var water = CELL.relative(direction);
            assertEquals(7, measure(CELL, p -> true, p -> p.equals(water) ? WATER : DRY,
                    water::equals, p -> fail("no weather lookup while wet")));
            assertEquals(15, measure(CELL, p -> true, p -> p.equals(water) ? WATER : DRY,
                    CELL::equals, p -> fail()));
        }
    }

    @Test void caveBrineOverridesFreshWaterInEitherOrderWithoutConsultingWeatherOrBiome() {
        for (Direction direction : Direction.values()) {
            assertEquals(15, measure(CELL, p -> true, p -> p.equals(CELL.relative(direction)) ? SALT : WATER,
                    p -> fail(), p -> fail()));
        }
    }

    @Test void unloadingAndReloadingAtChunkCornerNeverReadsMissingContactsOrRetainsSalt() {
        assertEquals(0, measure(CELL, p -> false, p -> fail(), p -> fail(), p -> fail()));
        for (boolean loaded : new boolean[]{true, false, true}) {
            int power = measure(CELL, p -> loaded || p.getX() < 16 && p.getZ() < 0, p -> {
                assertTrue(loaded || p.getX() < 16 && p.getZ() < 0);
                return p.equals(CELL.east()) ? SALT : DRY;
            }, p -> fail(), p -> false);
            assertEquals(loaded ? 15 : 0, power);
        }
    }

    private static JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources", path + ".json"))).getAsJsonObject();
    }

    @Test void storedOutputHasAnUnambiguousLocalizedReadingEvenForCustomStates() throws IOException {
        var lang = json("assets/realistic_worldgen/lang/en_us");
        for (int power = 0; power <= 15; power++) {
            String key = messageKey(power);
            var message = lang.get(key).getAsString();
            assertEquals(1, message.split("%s", -1).length - 1, key);
            switch (power) {
                case 0 -> assertTrue(message.contains("Dry"));
                case 7 -> assertTrue(message.contains("Rain or fresh water"));
                case 15 -> assertTrue(message.contains("Salt or ocean water"));
                default -> assertEquals("block.realistic_worldgen.galvanic_cell.signal", key);
            }
        }
    }

    @Test void zincAndCopperPlatesSandwichSaltAndUnlockOneCell() throws IOException {
        String data = "data/realistic_worldgen/";
        var recipe = json(data + "recipe/galvanic_cell");
        assertEquals("[\"ZZZ\",\" S \",\"CCC\"]", recipe.get("pattern").toString());
        var keys = recipe.getAsJsonObject("key");
        assertEquals("realistic_worldgen:zinc_ingot", keys.get("Z").getAsString());
        assertEquals("realistic_worldgen:salt", keys.get("S").getAsString());
        assertEquals("minecraft:copper_ingot", keys.get("C").getAsString());
        assertEquals(ID, recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, recipe.getAsJsonObject("result").get("count").getAsInt());
        var unlock = json(data + "advancement/recipes/redstone/galvanic_cell");
        assertEquals(ID, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        assertEquals(ID, json(data + "loot_table/blocks/galvanic_cell").getAsJsonArray("pools").get(0)
                .getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test void itemAndAllPowerStatesUseOneOpaqueCube() throws IOException {
        String root = "assets/realistic_worldgen/", model = "realistic_worldgen:block/galvanic_cell";
        assertEquals(model, json(root + "items/galvanic_cell").getAsJsonObject("model").get("model").getAsString());
        assertEquals(model, json(root + "blockstates/galvanic_cell").getAsJsonObject("variants")
                .getAsJsonObject("").get("model").getAsString());
        var cube = json(root + "models/block/galvanic_cell");
        assertEquals("minecraft:block/cube", cube.get("parent").getAsString());
        var textures = new HashSet<String>();
        for (String key : new String[]{"north", "south", "east", "west", "up", "down", "particle"}) {
            String id = cube.getAsJsonObject("textures").get(key).getAsString();
            assertTrue(id.startsWith(model + "_"));
            if (!textures.add(id)) continue;
            var image = ImageIO.read(Path.of("src/main/resources", root, "textures", id.split(":")[1] + ".png").toFile());
            assertEquals(16, image.getWidth());
            assertEquals(16, image.getHeight());
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++)
                assertEquals(255, image.getRGB(x, y) >>> 24);
        }
        assertEquals(4, textures.size());
    }
}
