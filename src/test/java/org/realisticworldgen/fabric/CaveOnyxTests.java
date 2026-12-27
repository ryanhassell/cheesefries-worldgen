package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CaveOnyxTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void oneDecisionPerNetworkRegardlessOfVisitOrder() {
        int picked=0;
        for(long seed:new long[]{0,1,2,5,7,9,11,13}) {
            assertFalse(CaveDressing.onyxSystem(seed,-1));
            boolean[] seen=new boolean[256];
            int count=0;
            for(int i=0;i<seen.length;i++) {
                seen[i]=CaveDressing.onyxSystem(seed,i);
                if(seen[i]) count++;
            }
            for(int i=seen.length-1;i>=0;i--) assertEquals(seen[i],CaveDressing.onyxSystem(seed,i));
            assertTrue(count>0&&count<=128);
            picked+=count;
        }
        assertTrue(picked>204&&picked<=512);
    }

    @Test void theSurfaceOpenShaftAndWetShaftAreNotRockCover() {
        class Column implements CaveDressing.Store {
            int reads;
            BlockState cap=Blocks.AIR.defaultBlockState();
            public BlockState get(int x,int y,int z) {
                assertEquals(-16,x);
                assertEquals(15,z);
                assertTrue(y>20&&y<=23);
                reads++;
                return y==23?cap:Blocks.AIR.defaultBlockState();
            }
            public void set(int x,int y,int z,BlockState s) {fail("cover probe wrote a block");}
        }
        var c=new Column();
        assertFalse(c.caveOnyx());
        for(int top=20;top<23;top++) assertFalse(CaveDressing.onyxCover(c,-16,20,15,top));
        assertEquals(0,c.reads);
        for(var cap:new net.minecraft.world.level.block.Block[]{Blocks.AIR,Blocks.GLASS,Blocks.WATER}) {
            c.cap=cap.defaultBlockState();
            assertFalse(CaveDressing.onyxCover(c,-16,20,15,23));
        }
        c.cap=Blocks.STONE.defaultBlockState();
        assertTrue(CaveDressing.onyxCover(c,-16,20,15,23));
        assertEquals(12,c.reads);
    }

    @Test void columnTilesAndEndTurns() throws IOException {
        var root=Path.of("src/main/resources/assets/realistic_worldgen");
        var variants=JsonParser.parseString(Files.readString(root.resolve("blockstates/cave_onyx.json")))
                .getAsJsonObject().getAsJsonObject("variants");
        assertEquals(12,variants.size());
        int used=0;
        for(int x=-16;x<=16;x++) {
            int tile=CaveOnyxBlock.variantAt(x,-17);
            used|=1<<tile;
            var states=variants.getAsJsonArray("axis=y,variant="+tile);
            assertEquals(2,states.size());
            for(int i=0;i<2;i++) {
                var state=states.get(i).getAsJsonObject();
                assertEquals(i*180,state.has("y")?state.get("y").getAsInt():0);
                assertEquals("realistic_worldgen:block/cave_onyx_v"+(tile+1),state.get("model").getAsString());
            }
        }
        assertEquals(15,used);
    }

    @Test void pickaxeQuarriesOneWholeBlock() throws IOException {
        var data=Path.of("src/main/resources/data");
        var tag=data.resolve("minecraft/tags/block/mineable/pickaxe.json");
        String id="realistic_worldgen:cave_onyx";
        assertTrue(JsonParser.parseString(Files.readString(tag)).getAsJsonObject()
                .getAsJsonArray("values").contains(new JsonPrimitive(id)));
        var loot=data.resolve("realistic_worldgen/loot_table/blocks/cave_onyx.json");
        var pools=JsonParser.parseString(Files.readString(loot)).getAsJsonObject().getAsJsonArray("pools");
        assertEquals(1,pools.size());
        var pool=pools.get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        var entries=pool.getAsJsonArray("entries");
        assertEquals(1,entries.size());
        assertEquals(id,entries.get(0).getAsJsonObject().get("name").getAsString());
    }
}
