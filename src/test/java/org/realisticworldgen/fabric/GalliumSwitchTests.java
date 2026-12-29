package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.DoubleSupplier;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GalliumSwitchTests {
    private static final DoubleSupplier NO_SKY = () -> fail("Unnecessary sky sample");
    private static final String DATA = "data/realistic_worldgen/";
    private static final String ID = "realistic_worldgen:gallium_switch";

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void thresholdsRetainThePreviousPhaseBetweenSwitchPoints() {
        boolean molten = false;
        double[] air = {27, 29, 29.99, 30, 29, 28.01, 28, 29};
        boolean[] expected = {false, false, false, true, true, true, false, false};
        for (int i = 0; i < air.length; i++) {
            molten = GalliumSwitchBlock.melted(molten, air[i], false, NO_SKY);
            assertEquals(expected[i], molten);
        }
        for (boolean before : List.of(true, false))
            assertEquals(before, GalliumSwitchBlock.melted(before, Double.NaN, true, NO_SKY));
        assertEquals(40, GalliumSwitchBlock.PERIOD);
    }

    @Test void sunAddsEightDegreesOnlyOnOpenBrightDays() {
        assertFalse(GalliumSwitchBlock.melted(false, 21.99, true, NO_SKY));
        assertTrue(GalliumSwitchBlock.melted(false, 22, true, () -> 0.5));
        assertFalse(GalliumSwitchBlock.melted(false, 22, true, () -> 0.51));
        assertFalse(GalliumSwitchBlock.melted(false, 22, false, NO_SKY));
        assertTrue(GalliumSwitchBlock.melted(true, 20.01, true, () -> 0));
        assertFalse(GalliumSwitchBlock.melted(true, 20, true, () -> 0));
        assertTrue(GalliumSwitchBlock.melted(false, 31, true, NO_SKY));
    }

    @Test void contactHeatExcludesColdCampfiresAndOrdinaryLightSources() {
        for (var b : List.of(Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.LAVA, Blocks.MAGMA_BLOCK))
            assertTrue(GalliumSwitchBlock.hot(b.defaultBlockState()));
        for (var b : List.of(Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE))
            for (boolean burning : List.of(true, false))
                assertEquals(burning, GalliumSwitchBlock.hot(b.defaultBlockState().setValue(BlockStateProperties.LIT, burning)));
        for (var b : List.of(Blocks.WATER, Blocks.AIR, Blocks.TORCH, Blocks.REDSTONE_BLOCK, Blocks.GLOWSTONE))
            assertFalse(GalliumSwitchBlock.hot(b.defaultBlockState()));
    }

    @Test void unloadedEdgesAndCornersDeferTheReading() {
        int[] coords = {-17, -16, -15, -9, -2, -1, 0, 1, 8, 14, 15, 16};
        for (int x : coords) for (int z : coords) {
            var at = new BlockPos(x, 60, z);
            var visits = new ArrayList<BlockPos>();
            assertTrue(GalliumSwitchBlock.ready(at, visits::add));
            var expected = new java.util.HashSet<Long>();
            for (int dx : new int[]{-2, 0, 2}) for (int dz : new int[]{-2, 0, 2})
                expected.add(BlockPos.asLong((x + dx) >> 4, 0, (z + dz) >> 4));
            assertEquals(expected.size(), visits.size());
            for (var p : visits) {
                assertTrue(expected.remove(BlockPos.asLong(p.getX() >> 4, 0, p.getZ() >> 4)));
                assertFalse(GalliumSwitchBlock.ready(at, q -> !q.equals(p)));
            }
            assertTrue(expected.isEmpty());
        }
    }

    private static JsonObject json(String path) throws IOException {
        try (var stream = GalliumSwitchTests.class.getResourceAsStream("/" + path + ".json")) {
            assertNotNull(stream, path);
            return JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void oneSwitchRequiresTheExactFiveInputs() throws IOException {
        var data = json(DATA + "recipe/gallium_switch");
        assertEquals("minecraft:crafting_shaped", data.get("type").getAsString());
        assertEquals("redstone", data.get("category").getAsString());
        assertFalse(data.get("show_notification").getAsBoolean());
        assertEquals(List.of(" P ", "BGB", " R "), data.getAsJsonArray("pattern").asList()
                .stream().map(e -> e.getAsString()).toList());
        var keys = data.getAsJsonObject("key");
        assertEquals(Set.of("P", "B", "G", "R"), keys.keySet());
        assertEquals("minecraft:glass_pane", keys.get("P").getAsString());
        assertEquals("realistic_worldgen:brass_ingot", keys.get("B").getAsString());
        assertEquals("realistic_worldgen:gallium_nugget", keys.get("G").getAsString());
        assertEquals("minecraft:redstone", keys.get("R").getAsString());
        assertEquals(ID, data.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, data.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void brassUnlocksTheDeviceAndBothFacesRecoverTheSameBlock() throws IOException {
        var unlock = json(DATA + "advancement/recipes/redstone/gallium_switch");
        assertFalse(unlock.toString().contains("gallium_nugget"));
        var criteria = unlock.getAsJsonObject("criteria");
        assertEquals(Set.of("has_brass", "has_the_recipe"), criteria.keySet());
        assertEquals("realistic_worldgen:brass_ingot", criteria.getAsJsonObject("has_brass").getAsJsonObject("conditions")
                .getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
        assertEquals(ID, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        var pool = json(DATA + "loot_table/blocks/gallium_switch").getAsJsonArray("pools").get(0).getAsJsonObject();
        assertEquals(1, pool.get("rolls").getAsInt());
        assertEquals(ID, pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
        var assets = "assets/realistic_worldgen/";
        assertEquals("Heat Switch", json(assets + "lang/en_us").get("block.realistic_worldgen.gallium_switch").getAsString());
        var variants = json(assets + "blockstates/gallium_switch").getAsJsonObject("variants");
        var model = "realistic_worldgen:block/gallium_switch_";
        assertEquals(model + "solid", json(assets + "items/gallium_switch").getAsJsonObject("model").get("model").getAsString());
        for (boolean melted : List.of(false, true)) {
            var phase = melted ? "melted" : "solid";
            assertEquals(model + phase, variants.getAsJsonObject("melted=" + melted).get("model").getAsString());
            var cube = json(assets + "models/block/gallium_switch_" + phase);
            assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
            assertEquals(model + "a_" + phase, cube.getAsJsonObject("textures").get("all").getAsString());
            try (var stream = getClass().getResourceAsStream("/" + assets + "textures/block/gallium_switch_a_" + phase + ".png")) {
                assertNotNull(stream);
                var image = javax.imageio.ImageIO.read(stream);
                assertEquals(16, image.getWidth());
                assertEquals(16, image.getHeight());
            }
        }
    }
}
