package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.*;
import static org.junit.jupiter.api.Assertions.*;

class GreisenPocketTests {
    private static final Deposit BODY=new Deposit(Type.GREISEN_TIN,847,8,8,70,32,46,1.7,0,3,10,.18,.16,true,true,null);

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void sparseDrawIgnoresOrderAndWrapping() {
        var copy=BODY.shifted(512,-256);
        GreisenPocket first=null,last=null;
        int hits=0;
        for(int n=0;n<65536;n++) {
            int x=(n&15)-16,z=(n>>4)&15,y=(n>>8)-80;
            var draw=GreisenPocket.consider(null,BODY,x,y,z);
            if(draw!=null) {
                hits++;
                assertEquals(draw.rank(),GreisenPocket.consider(null,copy,x+512,y,z-256).rank());
            }
            first=GreisenPocket.consider(first,BODY,x,y,z);
            last=GreisenPocket.consider(last,BODY,-17-x,95-y,15-z);
        }
        assertTrue(hits>=15&&hits<=53,"Draws before contact checks "+hits);
        assertEquals(first,last);
    }

    private static final class Bed implements DepositBlocks.Store {
        final Map<BlockPos,BlockState> cells=new HashMap<>();
        int seeds;
        public BlockState get(int x,int y,int z) {
            assertTrue((x>>4)==0&&(z>>4)==0,"No neighbour reads");
            return cells.getOrDefault(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState());
        }
        public void set(int x,int y,int z,BlockState s) {cells.put(new BlockPos(x,y,z),s);}
        public void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> table) {
            assertNotEquals(0,seed);
            assertEquals(GreisenPocket.TABLE,table);
            assertTrue(get(x,y,z).is(Blocks.SUSPICIOUS_GRAVEL));
            seeds++;
        }
        void finish(GreisenPocket p) {
            p.finish(this,Blocks.STONE,Blocks.IRON_ORE,Blocks.SUSPICIOUS_GRAVEL.defaultBlockState());
        }
    }

    @Test void contactRequiresAnActualOreFaceInTheSameChunkAndCantBeReseeded() {
        var bed=new Bed();
        assertFalse(bed.greisenPockets());
        bed.set(0,60,0,Blocks.STONE.defaultBlockState());
        bed.finish(new GreisenPocket(BODY,0,60,0,1));
        assertEquals(0,bed.seeds);
        for(int y=25;y<=70;y++) for(int x=1;x<15;x++) for(int z=1;z<15;z++) {
            if(BODY.part(x,y,z)!=Part.GANGUE) continue;
            for(var dir:Direction.values()) {
                var q=new BlockPos(x,y,z).relative(dir);
                if(BODY.part(q.getX(),q.getY(),q.getZ())!=Part.ORE) continue;
                var pocket=new GreisenPocket(BODY,x,y,z,2);
                bed.set(x,y,z,Blocks.STONE.defaultBlockState());
                bed.finish(pocket); // ore carved away
                bed.cells.put(q,Blocks.IRON_ORE.defaultBlockState());
                bed.set(x,y,z,Blocks.AIR.defaultBlockState());
                bed.finish(pocket); // host gone
                assertEquals(0,bed.seeds);
                bed.set(x,y,z,Blocks.STONE.defaultBlockState());
                bed.finish(pocket);
                bed.finish(pocket);
                assertEquals(1,bed.seeds);
                assertTrue(bed.cells.get(q).is(Blocks.IRON_ORE));
                return;
            }
        }
        fail("Missing vein contact in fixture");
    }

    @Test void sealedRollIsServerOnlyAndSurvivesReload() {
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var pos=new BlockPos(1,50,3);
        var state=Blocks.SUSPICIOUS_GRAVEL.defaultBlockState();
        var be=new BrushableBlockEntity(pos,state);
        be.setLootTable(GreisenPocket.TABLE,718L);
        var copy=assertInstanceOf(BrushableBlockEntity.class,BlockEntity.loadStatic(pos,state,be.saveWithFullMetadata(access),access));
        var saved=copy.saveWithFullMetadata(access);
        assertEquals("realistic_worldgen:archaeology/rock_pocket",saved.getStringOr("LootTable",""));
        assertEquals(718L,saved.getLongOr("LootTableSeed",0));
        var update=copy.getUpdateTag(access);
        assertTrue(copy.getItem().isEmpty());
        for(String tag:Set.of("LootTable","LootTableSeed","item")) assertFalse(update.contains(tag));
    }

    @Test void singleFindNoNamesOrBonuses() throws IOException {
        var base=Path.of("src/main/resources/data/realistic_worldgen/loot_table");
        var table=JsonParser.parseString(Files.readString(base.resolve("archaeology/rock_pocket.json"))).getAsJsonObject();
        assertEquals("minecraft:archaeology",table.get("type").getAsString());
        assertEquals(Set.of("type","pools"),table.keySet());
        assertEquals(1,table.getAsJsonArray("pools").size());
        var pool=table.getAsJsonArray("pools").get(0).getAsJsonObject();
        assertEquals(Set.of("rolls","entries"),pool.keySet());
        assertEquals(1,pool.get("rolls").getAsInt());
        var weights=new HashMap<String,Integer>();
        for(var e:pool.getAsJsonArray("entries")) {
            var item=e.getAsJsonObject();
            assertEquals(Set.of("name","type","weight"),item.keySet());
            assertEquals("minecraft:item",item.get("type").getAsString());
            assertNull(weights.put(item.get("name").getAsString(),item.get("weight").getAsInt()));
        }
        assertEquals(Map.of("realistic_worldgen:rock_crystal_shard",54,"realistic_worldgen:mica_flake",25,
                "realistic_worldgen:fluorite",20,"minecraft:emerald",1),weights);
        assertFalse(Files.exists(base.resolve("blocks/rock_pocket.json")));
        assertNull(SampleCatalog.family(Identifier.parse("realistic_worldgen:rock_pocket")));
        assertEquals("fluorite",SampleCatalog.family(Identifier.parse("realistic_worldgen:fluorite")));
    }
}
