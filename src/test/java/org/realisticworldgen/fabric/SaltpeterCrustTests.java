package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveDecorDials;
import org.realisticworldgen.planet.CaveEnvironment;
import org.realisticworldgen.planet.CaveSolver;

import static org.junit.jupiter.api.Assertions.*;

final class SaltpeterCrustTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static CaveEnvironment.Seg room(CaveSolver.Water water,double humidity,double drip,double cold) {
        return new CaveEnvironment.Seg(0,CaveSolver.Type.ROOM,water,0,humidity,drip,1,cold,.2,
                1,10,15,5,0,0,0,0,0,0,0,0);
    }

    @Test void needsDryUnfrozenAirEvenWhenThereIsLimestone() {
        var air=CaveSolver.Water.AIR;
        assertTrue(CaveDressing.dryForSaltpeter(room(air,.489,.003,0)));
        assertTrue(CaveDressing.dryForSaltpeter(room(air,.55,.05,0)));
        assertFalse(CaveDressing.dryForSaltpeter(room(air,.56,0,0)));
        assertFalse(CaveDressing.dryForSaltpeter(room(air,.40,.06,0)));
        assertFalse(CaveDressing.dryForSaltpeter(room(air,.40,0,CaveDecorDials.COLD_FROST)));
        for(var water:new CaveSolver.Water[]{CaveSolver.Water.FLOODED,CaveSolver.Water.LAKE})
            assertFalse(CaveDressing.dryForSaltpeter(room(water,.40,0,0)));
    }

    @Test void interveningWaterAndUnknownFacesVetoTheCrust() {
        class Slice implements CaveDressing.Store {
            int reads;
            BlockPos wet;
            public BlockState get(int x,int y,int z) {
                assertEquals(-1,x>>4);assertEquals(0,z>>4);assertTrue(y>=90&&y<=110);
                reads++;
                return new BlockPos(x,y,z).equals(wet)?Blocks.WATER.defaultBlockState():Blocks.STONE.defaultBlockState();
            }
            public void set(int x,int y,int z,BlockState state) {fail("probe wrote a block");}
        }
        var slice=new Slice();
        for(int x:new int[]{-16,-1}) assertFalse(CaveDressing.dryWall(slice,x,100,6,90,110));
        for(int z:new int[]{0,15}) assertFalse(CaveDressing.dryWall(slice,-7,100,z,90,110));
        for(int y:new int[]{90,110}) assertFalse(CaveDressing.dryWall(slice,-7,y,6,90,110));
        assertEquals(0,slice.reads);
        assertTrue(CaveDressing.dryWall(slice,-7,100,6,90,110));
        assertEquals(6,slice.reads);
        for(var d:Direction.values()) {
            slice.wet=new BlockPos(-7,100,6).relative(d);
            assertFalse(CaveDressing.dryWall(slice,-7,100,6,90,110));
        }
    }

    private static JsonObject json(String file)throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources",file+".json"))).getAsJsonObject();
    }

    @Test void onePickaxeRollAndAQuietProspectingGoalUseTheSameExistingItem()throws IOException {
        var data="data/realistic_worldgen/";
        var pools=json(data+"loot_table/blocks/saltpeter_crust").getAsJsonArray("pools");
        assertEquals(1,pools.size());
        var pool=pools.get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        var when=pool.getAsJsonObject("condition");
        assertEquals("minecraft:match_tool",when.get("type").getAsString());
        assertEquals("#minecraft:pickaxes",when.getAsJsonObject("predicate").get("items").getAsString());
        assertEquals(1,pool.getAsJsonArray("entries").size());
        var entry=pool.getAsJsonArray("entries").get(0).getAsJsonObject();
        var item="realistic_worldgen:saltpeter";
        assertEquals(item,entry.get("name").getAsString());
        var modifier=entry.getAsJsonObject("modifier");
        assertEquals("minecraft:set_count",modifier.get("type").getAsString());
        var count=modifier.getAsJsonObject("count");
        assertEquals("minecraft:uniform",count.get("type").getAsString());
        assertEquals(1,count.get("min").getAsInt());assertEquals(3,count.get("max").getAsInt());
        assertTrue(json("data/minecraft/tags/block/mineable/pickaxe").getAsJsonArray("values")
                .contains(new com.google.gson.JsonPrimitive("realistic_worldgen:saltpeter_crust")));
        var goal=json(data+"advancement/prospecting/saltpeter");
        assertEquals("realistic_worldgen:prospecting/root",goal.get("parent").getAsString());
        var display=goal.getAsJsonObject("display");
        assertFalse(display.get("show_toast").getAsBoolean());assertFalse(display.get("announce_to_chat").getAsBoolean());
        assertEquals("minecraft:stone_pickaxe",display.getAsJsonObject("icon").get("id").getAsString());
        var sample=goal.getAsJsonObject("criteria").getAsJsonObject("sample");
        assertEquals("minecraft:inventory_changed",sample.get("trigger").getAsString());
        assertEquals(item,sample.getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
    }
}
