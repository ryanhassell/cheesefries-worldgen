package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorTests.DATA;

class ProspectorWorkshopTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @ParameterizedTest
    @ValueSource(strings = {"plains", "taiga", "snowy", "savanna", "desert"})
    void workshopAndRuinAreCompactAndAccessible(String style) throws IOException {
        checkHouse(style, false);
        checkHouse(style, true);
        // Old starts store a template ID and a rotated origin. Moving the resident or table
        // across a chunk boundary can duplicate or omit it when the next chunk generates.
        var old = NbtIo.readCompressed(DATA.resolve("structure/village/" + style + "/prospector.nbt"),
                NbtAccounter.unlimitedHeap());
        assertEquals(new BlockPos(9, style.equals("desert") ? 6 : 9, 10), pos(old.getListOrEmpty("size")));
        var people = old.getListOrEmpty("entities");
        assertEquals(1, people.size());
        assertEquals(new BlockPos(5, 1, 5), pos(people.getCompoundOrEmpty(0).getListOrEmpty("blockPos")));
        var markers = new HashMap<String, BlockPos>();
        for (var entry : old.getListOrEmpty("blocks")) {
            var block = (CompoundTag) entry;
            var state = old.getListOrEmpty("palette").getCompoundOrEmpty(block.getIntOr("state", -1));
            String id = state.getStringOr("id", "");
            if (id.equals("minecraft:jigsaw") || id.equals("realistic_worldgen:prospecting_table"))
                assertNull(markers.put(id, pos(block.getListOrEmpty("pos"))));
        }
        assertEquals(new BlockPos(4, 0, 0), markers.get("minecraft:jigsaw"));
        assertEquals(new BlockPos(6, 1, 5), markers.get("realistic_worldgen:prospecting_table"));
    }

    private static BlockPos pos(ListTag xyz) {
        assertEquals(3, xyz.size());
        return new BlockPos(xyz.getInt(0).orElseThrow(), xyz.getInt(1).orElseThrow(), xyz.getInt(2).orElseThrow());
    }

    private static void checkPool(String path, String template, String style, boolean abandoned) throws IOException {
        var pool = JsonParser.parseString(Files.readString(DATA.resolve("worldgen/template_pool/" + path + ".json")))
                .getAsJsonObject();
        var elements = pool.getAsJsonArray("elements");
        assertEquals(1, elements.size());
        var entry = elements.get(0).getAsJsonObject();
        int weight = entry.get("weight").getAsInt();
        assertTrue(weight >= 2 && weight <= 3, path);
        var element = entry.getAsJsonObject("element");
        assertEquals("minecraft:single_pool_element", element.get("element_type").getAsString());
        assertEquals("rigid", element.get("projection").getAsString());
        assertEquals("realistic_worldgen:" + template, element.get("location").getAsString());
        var processors = element.get("processors");
        if (abandoned) assertEquals("minecraft:zombie_" + style, processors.getAsString());
        else if (style.equals("plains") || style.equals("taiga"))
            assertEquals("minecraft:mossify_10_percent", processors.getAsString());
        else assertTrue(processors.getAsJsonObject().getAsJsonArray("processors").isEmpty());
    }

    private static void checkEntry(String village, CompoundTag join) {
        assertEquals("minecraft:building_entrance", join.getStringOr("name", ""));
        assertEquals("aligned", join.getStringOr("joint", ""));
        assertEquals("minecraft:" + village + "streets", join.getStringOr("pool", ""));
        String step = join.getStringOr("final_state", "");
        assertTrue(step.endsWith("_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]"));
        if (village.equals("village/savanna/zombie/"))
            assertFalse(step.startsWith("minecraft:acacia_stairs["), "Abandoned processor can web the entrance");
    }

    private static void checkHouse(String style, boolean abandoned) throws IOException {
        String village = "village/" + style + "/" + (abandoned ? "zombie/" : "");
        String path = village + (abandoned ? "prospector" : "workshop");
        checkPool(village + "prospector", path, style, abandoned);
        var nbt = NbtIo.readCompressed(DATA.resolve("structure/" + path + ".nbt"), NbtAccounter.unlimitedHeap());
        var size = pos(nbt.getListOrEmpty("size"));
        assertTrue(size.getX() <= 7 && size.getY() <= 8 && size.getZ() <= 7, path);
        var palette = nbt.getListOrEmpty("palette");
        var blocks = new HashMap<BlockPos, BlockState>();
        BlockPos step = null, table = null, foot = null, door = null;
        int beds = 0, doors = 0, lights = 0, webs = 0, banners = 0;
        for (var item : nbt.getListOrEmpty("blocks")) {
            var row = (CompoundTag) item;
            var p = pos(row.getListOrEmpty("pos"));
            assertTrue(p.getX() >= 0 && p.getX() < size.getX() && p.getY() >= 0 && p.getY() < size.getY()
                    && p.getZ() >= 0 && p.getZ() < size.getZ(), path);
            var data = palette.getCompound(row.getIntOr("state", -1)).orElseThrow();
            BlockState state;
            if (data.getStringOr("id", "").equals("realistic_worldgen:prospecting_table")) {
                assertNull(table);
                table = p;
                // Vanilla bootstrap lacks the mod block. Use the same collision shape.
                state = Blocks.CARTOGRAPHY_TABLE.defaultBlockState();
            } else {
                state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, data);
                assertEquals(data, NbtUtils.writeBlockState(state), path);
            }
            assertNull(blocks.put(p, state), path);
            if (state.is(Blocks.JIGSAW)) {
                assertNull(step);
                step = p;
                assertEquals(0, step.getZ());
                assertEquals(0, step.getY());
                assertEquals("north_up", data.getCompoundOrEmpty("properties").getStringOr("orientation", ""));
                checkEntry(village, row.getCompoundOrEmpty("nbt"));
            }
            if (state.getBlock() instanceof BedBlock) {
                beds++;
                if (state.getValue(BedBlock.PART) == BedPart.FOOT) foot = p;
            }
            if (state.getBlock() instanceof DoorBlock) {
                doors++;
                if (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) door = p;
            }
            if (state.is(Blocks.WALL_TORCH) || state.is(Blocks.LANTERN)) lights++;
            if (state.is(Blocks.COBWEB)) webs++;
            if (state.getBlock() instanceof WallBannerBlock) {
                banners++;
                var banner = row.getCompoundOrEmpty("nbt");
                assertEquals("minecraft:banner", banner.getStringOr("id", ""));
                assertFalse(banner.getListOrEmpty("patterns").isEmpty());
            }
        }
        checkSupports(blocks, abandoned);
        assertEquals(abandoned ? 0 : 1, banners);
        assertNotNull(step);
        assertEquals(2, beds);
        assertNotNull(foot);
        assertNotNull(table);
        var mattress = blocks.get(foot);
        var head = foot.relative(mattress.getValue(BedBlock.FACING));
        assertEquals(mattress.setValue(BedBlock.PART, BedPart.HEAD), blocks.get(head));
        assertTrue(solidFloor(blocks, head) && solidFloor(blocks, foot) && solidFloor(blocks, table));
        assertTrue(blocks.get(step.above()).isAir() && blocks.get(step.above(2)).isAir());
        var walk = reachable(blocks, step.above());
        assertTrue(walk.stream().mapToInt(table::distManhattan).anyMatch(d -> d == 1), path);
        assertTrue(walk.stream().anyMatch(p -> p.distManhattan(head) == 1), path);
        var people = nbt.getList("entities").orElseThrow();
        assertEquals(abandoned ? 0 : 1, people.size());
        assertEquals(abandoned ? 0 : 2, doors);
        if (abandoned) {
            assertTrue(webs > 0 && lights == 0, path);
            return;
        }
        assertTrue(lights >= 2);
        assertNotNull(door);
        assertEquals(step.getX(), door.getX());
        assertTrue(walk.contains(door));
        assertEquals(Direction.SOUTH, blocks.get(door).getValue(DoorBlock.FACING));
        assertEquals(blocks.get(door).setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), blocks.get(door.above()));
        checkResident(style, people.getCompoundOrEmpty(0), table, walk);
    }

    private static void checkSupports(Map<BlockPos, BlockState> blocks, boolean abandoned) {
        blocks.forEach((p, state) -> {
            Direction face;
            if (state.is(Blocks.WALL_TORCH)) face = state.getValue(WallTorchBlock.FACING);
            else if (state.getBlock() instanceof WallBannerBlock) face = state.getValue(WallBannerBlock.FACING);
            else if (state.is(Blocks.LANTERN)) face = Direction.DOWN;
            else if (state.is(Blocks.SNOW)) face = Direction.UP;
            else return;
            var support = p.relative(face.getOpposite());
            var base = blocks.get(support);
            assertNotNull(base, p::toString);
            assertTrue(base.isFaceSturdy(EmptyBlockGetter.INSTANCE, support, face), p::toString);
            if (abandoned && state.is(Blocks.SNOW)) {
                assertFalse(base.is(Blocks.SPRUCE_PLANKS) || base.is(Blocks.SPRUCE_SLAB)
                        || base.is(Blocks.STRIPPED_SPRUCE_LOG) || base.is(Blocks.STRIPPED_SPRUCE_WOOD),
                        "Abandoned processor can remove the support beneath snow at " + p);
            }
        });
    }

    private static boolean solidFloor(Map<BlockPos, BlockState> blocks, BlockPos p) {
        var floor = blocks.get(p.below());
        return floor != null && floor.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, p.below());
    }

    // Single-pool templates must explicitly clear both cells, including above the step.
    private static Set<BlockPos> reachable(Map<BlockPos, BlockState> blocks, BlockPos start) {
        var found = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        queue.add(start);
        while (!queue.isEmpty()) {
            var p = queue.remove();
            if (!solidFloor(blocks, p) || !clear(blocks.get(p)) || !clear(blocks.get(p.above())) || !found.add(p)) continue;
            for (var direction : Direction.Plane.HORIZONTAL) queue.add(p.relative(direction));
        }
        return found;
    }

    private static boolean clear(BlockState state) {
        return state != null && (state.isAir() || state.getBlock() instanceof DoorBlock);
    }

    private static void checkResident(String style, CompoundTag resident, BlockPos table, Set<BlockPos> walk) {
        var feet = pos(resident.getListOrEmpty("blockPos"));
        var xyz = resident.getListOrEmpty("pos");
        assertEquals(feet.getX() + .5, xyz.getDoubleOr(0, -1));
        assertEquals(feet.getY(), xyz.getDoubleOr(1, -1));
        assertEquals(feet.getZ() + .5, xyz.getDoubleOr(2, -1));
        assertTrue(walk.contains(feet));
        assertEquals(1, feet.distManhattan(table));
        var person = resident.getCompoundOrEmpty("nbt");
        assertEquals("minecraft:villager", person.getStringOr("id", ""));
        assertEquals(0, person.getIntOr("Age", -1));
        assertFalse(person.contains("UUID"));
        var data = person.getCompoundOrEmpty("VillagerData");
        assertEquals(VillagerProfession.NONE.identifier().toString(), data.getStringOr("profession", ""));
        assertEquals(1, data.getIntOr("level", -1));
        assertEquals("minecraft:" + (style.equals("snowy") ? "snow" : style), data.getStringOr("type", ""));
    }
}
