package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.security.MessageDigest;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MicroGeodeTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Wall implements MicroGeodeBlocks.Store {
        final Map<BlockPos, BlockState> changed = new HashMap<>();
        BlockState rock = Blocks.CALCITE.defaultBlockState();
        int ground = 70;
        public BlockState get(BlockPos p) {
            assertEquals(-1, p.getX() >> 4);
            assertEquals(1, p.getZ() >> 4);
            return changed.getOrDefault(p, rock);
        }
        public void set(BlockPos p, BlockState s) { fail("partial write during preflight"); }
        public int top(int x, int z) { return ground; }
    }

    @Test void completeShellOrNothingOnAllFourWalls() {
        var h = new BlockPos(-9, 45, 22);
        for (var out : Direction.Plane.HORIZONTAL) {
            var wall = new Wall();
            var s = new MicroGeodeBlocks.Site(h.relative(out), out, 1023);
            assertEquals(h, s.center());
            var shell = s.shell();
            assertEquals(shell.size(), new HashSet<>(shell).size());
            assertFalse(shell.contains(h));
            assertFalse(shell.contains(s.wall().relative(out)));
            for (var d : Direction.values()) assertTrue(shell.contains(h.relative(d)));
            assertTrue(s.fits(-16, 16, wall, false, p -> true));
            assertFalse(s.fits(-16, 16, wall, true, p -> true));
            shell.add(h);
            for (var p : shell) {
                assertFalse(s.fits(-16, 16, wall, false, q -> !q.equals(p)));
                for (var bad : new net.minecraft.world.level.block.Block[]{Blocks.AIR, Blocks.WATER, Blocks.LAVA,
                        Blocks.GOLD_ORE, Blocks.CHEST, Blocks.BEDROCK, Blocks.STONE_BRICKS}) {
                    wall.changed.put(p, bad.defaultBlockState());
                    assertFalse(s.fits(-16, 16, wall, false, q -> true));
                }
                wall.changed.clear();
            }
            wall.changed.put(h.above(2), Blocks.WATER.defaultBlockState());
            assertFalse(s.fits(-16, 16, wall, false, p -> true));
            wall.changed.clear();
            wall.ground = h.getY() + 4;
            assertFalse(s.fits(-16, 16, wall, false, p -> true));
            wall.ground = 70;
            wall.rock = Blocks.BASALT.defaultBlockState();
            assertTrue(s.fits(-16, 16, wall, true, p -> true));
            assertFalse(s.fits(-16, 16, wall, false, p -> true));
        }
    }

    @Test void negativeSeamsAndCompetingPockets() {
        var wall = new Wall();
        var choices = new ArrayList<MicroGeodeBlocks.Site>();
        for (int x = -16; x < 0; x++) for (int z = 16; z < 32; z++) {
            var h = new BlockPos(x, 42, z);
            for (var d : Direction.Plane.HORIZONTAL) {
                var site = new MicroGeodeBlocks.Site(h.relative(d), d, h.asLong() >>> 1);
                boolean safe = x >= -13 && x <= -4 && z >= 19 && z <= 28;
                assertEquals(safe, site.fits(-16, 16, wall, false, p -> true));
                if (safe) choices.add(site);
            }
        }
        var sizes = new HashSet<Integer>();
        for (long seed = 0; seed < 24; seed++) {
            var chosen = MicroGeodeBlocks.choose(choices, seed, -16, 16);
            sizes.add(chosen.size());
            var occupied = new HashSet<BlockPos>();
            for (var s : chosen) {
                assertTrue(occupied.add(s.center()));
                for (var p : s.shell()) assertTrue(occupied.add(p));
            }
        }
        assertEquals(java.util.Set.of(1, 2, 3), sizes);
    }

    @Test void sparseStableChunkDraw() {
        int count = 0;
        for (long seed = 0; seed < 8; seed++) for (int x = -16; x < 16; x++) for (int z = -16; z < 16; z++) {
            if (MicroGeodeBlocks.selected(seed, x * 16, z * 16)) count++;
        }
        assertTrue(count > 390 && count < 600, "chunk gates, not a natural occurrence rate");
    }

    @Test void approvedCubeModelsAndSelfDrops() throws Exception {
        var assets = Path.of("src/main/resources/assets/realistic_worldgen");
        var pins = Map.of(
                "banded_agate_b1", "fac0f2020dd530025d93176e3b9e4964453395a30b9c681ecc594e817e20269d",
                "banded_agate_b2", "b898ec010928d7919bc37b62e74d750ceba8fabd062a6ec6ed41fc03c9541368",
                "banded_agate_b3", "2fb905d019fce3c003aeaa5832c71cad5b9c42c26f770bc98e8eb7740f9ee718",
                "banded_agate_b4", "cbe3fbd32f8b5276bbca2cdaa3b6a897ff265019e38927873086546389c90d5f",
                "geode_rind_a", "dc6db35599523c89f943d2e4dbedf9ded79cf229dc1545ec300c62d31fa02d47",
                "geode_rind_a2", "f1f2d73fbb262125b984bb4ced4eace4614cd454d7b7e61c077ad37c7c3a718a"
        );
        for (String name : new String[]{"geode_rind", "banded_agate"}) {
            var variants = JsonParser.parseString(Files.readString(assets.resolve("blockstates/" + name + ".json")))
                    .getAsJsonObject().getAsJsonObject("variants").getAsJsonArray("");
            assertEquals(name.equals("geode_rind") ? 2 : 4, variants.size());
            var item = JsonParser.parseString(Files.readString(assets.resolve("items/" + name + ".json")))
                    .getAsJsonObject().getAsJsonObject("model");
            assertEquals("realistic_worldgen:block/" + name + "_1", item.get("model").getAsString());
            for (int i = 1; i <= variants.size(); i++) {
                String model = "block/" + name + "_" + i;
                assertEquals("realistic_worldgen:" + model, variants.get(i - 1).getAsJsonObject().get("model").getAsString());
                var cube = JsonParser.parseString(Files.readString(assets.resolve("models/" + model + ".json"))).getAsJsonObject();
                assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
                String tex = cube.getAsJsonObject("textures").get("all").getAsString().replace("realistic_worldgen:block/", "");
                byte[] bytes = Files.readAllBytes(assets.resolve("textures/block/" + tex + ".png"));
                assertEquals(pins.get(tex), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            }
            var loot = Path.of("src/main/resources/data/realistic_worldgen/loot_table/blocks/" + name + ".json");
            var entry = JsonParser.parseString(Files.readString(loot)).getAsJsonObject().getAsJsonArray("pools")
                    .get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject();
            assertEquals("realistic_worldgen:" + name, entry.get("name").getAsString());
        }
    }
}
