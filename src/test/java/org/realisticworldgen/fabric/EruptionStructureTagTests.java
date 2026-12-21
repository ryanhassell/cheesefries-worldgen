package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.EruptionWrites.*;
import static org.realisticworldgen.fabric.EruptionWrites.Verdict.*;

class EruptionStructureTagTests {
    // Resolve the shipped additive block tags, including both vanilla and Worldgen lanterns.
    private static Set<String> blocks(String tag) throws IOException {
        Set<String> result=new HashSet<>();
        var files=EruptionStructureTagTests.class.getClassLoader().getResources(
                "data/"+tag.replace(":","/tags/block/")+".json");
        assertTrue(files.hasMoreElements(),tag);
        while(files.hasMoreElements()) {
            try(var reader=new InputStreamReader(files.nextElement().openStream(),StandardCharsets.UTF_8)) {
                for(var value:JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("values")) {
                    String id=value.getAsString();
                    if(id.startsWith("#"))result.addAll(blocks(id.substring(1)));
                    else result.add(id);
                }
            }
        }
        return result;
    }

    /** One structure block at x=0. The bomb lands on the other side of the chunk boundary. */
    private record Site(boolean protectedBlock,boolean container) implements World {
        public boolean loaded(int cx,int cz) {return true;}
        public boolean ticking(int cx,int cz) {return true;}
        public long inhabited(int cx,int cz) {return 0;}
        public Occupant occupant(int x,int y,int z) {
            if(container&&x==0&&y==64&&z==0)return Occupant.BLOCK_ENTITY;
            return playerBuilt(x,y,z)?Occupant.PLAYER_BUILT:Occupant.FREE;
        }
        public boolean playerBuilt(int x,int y,int z) {return protectedBlock&&x==0&&y==64&&z==0;}
        public void scanBuilt(int cx,int cz,CellSink sink) {
            if(protectedBlock&&cx==0&&cz==0)sink.accept(0,64,0);
        }
        public boolean flammable(int x,int y,int z) {return false;}
        public boolean ownedLava(int x,int y,int z) {return false;}
        public int minY() {return -64;}
        public int maxY() {return 319;}
    }

    private static void verify(Set<String> ids,boolean container) throws IOException {
        var built=blocks("realistic_worldgen:player_built");
        assertFalse(ids.isEmpty());
        for(String id:ids) {
            var policy=new EruptionWrites(new Site(built.contains(id),container));
            policy.sync(10,Gates.defaults());
            assertEquals(NEVER_REPLACE,policy.check(Channel.WRITE,0,64,0),id);
            assertEquals(DENY_BOX,policy.check(Channel.WRITE,-6,68,0),id);
            assertEquals(OK,policy.check(Channel.WRITE,-7,64,0),id);
            assertEquals(OK,policy.check(Channel.WRITE,-6,69,0),id);
            assertEquals(BUILD_NEAR_FIRE,policy.checkFire(-16,64,0),id);
        }
    }

    @Test void chestGuardsItsSurroundingsAsWellAsItsInventory() throws IOException {
        var ids=blocks("minecraft:copper_chests");
        ids.add("realistic_worldgen:lead_lined_chest");
        verify(ids,true);
    }

    @Test void lanternsKeepProtectionThroughOxidationAndWaxing() throws IOException {
        var ids=blocks("minecraft:lanterns");
        assertTrue(ids.contains("minecraft:waxed_oxidized_copper_lantern"));
        assertTrue(ids.contains("realistic_worldgen:bronze_lantern"));
        verify(ids,false);
    }

    @Test void standingAndWallTorchesAndCraftedPaneAreProtected() throws IOException {
        verify(Set.of("minecraft:copper_torch","minecraft:copper_wall_torch",
                "minecraft:redstone_torch","minecraft:redstone_wall_torch","realistic_worldgen:uranium_glass_pane"),false);
    }

    @Test void craftedMetalSlabsAndStairsKeepProtectionThroughEveryStage() throws IOException {
        var ids=blocks("realistic_worldgen:bronze_ladder");
        ids.addAll(blocks("realistic_worldgen:silver_ladder"));
        ids.removeIf(id->!id.endsWith("_slab")&&!id.endsWith("_stairs"));
        assertEquals(24,ids.size());
        verify(ids,false);
    }

    @Test void ordinaryPlanksStayProtectedAndNaturalTerrainStaysWritable() throws IOException {
        verify(Set.of("minecraft:oak_planks","minecraft:torch","minecraft:glass_pane"),false);
        var built=blocks("realistic_worldgen:player_built");
        for(String id:Set.of("minecraft:stone","minecraft:copper_ore","minecraft:sea_lantern","minecraft:oak_log")) {
            assertFalse(built.contains(id),id);
        }
    }
}
