package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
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

class AmberSeamsTests {
    private static final Path RES=Path.of("src/main/resources");
    private static final Deposit BODY=new Deposit(Type.COAL_SEAM,55,8,8,52,120,90,3.4,.7,.05,-.07,9,0,true,true,null);

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // No Fabric registrar in the isolated JVM. Use vanilla's registered brushable for the store and save round trip.
    static final class Bed implements DepositBlocks.Store {
        final Map<BlockPos,BlockState> blocks=new HashMap<>();
        final Map<BlockPos,Long> finds=new HashMap<>();
        public BlockState get(int x,int y,int z) {
            return blocks.getOrDefault(new BlockPos(x,y,z),Blocks.STONE.defaultBlockState());
        }
        public void set(int x,int y,int z,BlockState state) {
            assertTrue(get(x,y,z).is(Blocks.STONE));
            blocks.put(new BlockPos(x,y,z),state);
        }
        public void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> table) {
            assertTrue(get(x,y,z).is(Blocks.SUSPICIOUS_GRAVEL));
            assertEquals("realistic_worldgen:archaeology/amber",table.identifier().toString());
            assertNotEquals(0,seed);
            assertNull(finds.put(new BlockPos(x,y,z),seed));
        }
        void finish(AmberSeams pending,BitSet claimed) {
            pending.finish(this,claimed,Blocks.SUSPICIOUS_GRAVEL.defaultBlockState(),
                    s->s.is(Blocks.STONE)||s.is(Blocks.COAL_ORE));
        }
    }

    @Test void actualCoreGapsKeepEveryCoalCellAndWrappedRoll() {
        var bed=new Bed();
        var pending=new AmberSeams();
        var copy=BODY.shifted(-4096,4096);
        var image=new Bed();
        var wrapped=new AmberSeams();
        int coal=0,gaps=0;
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=BODY.minY;y<=BODY.maxY;y++) {
            var part=BODY.part(x,y,z);
            assertEquals(part,copy.part(x-4096,y,z+4096));
            if(part==Part.ORE) {
                bed.set(x,y,z,Blocks.COAL_ORE.defaultBlockState());
                image.set(x-4096,y,z+4096,Blocks.COAL_ORE.defaultBlockState());
                coal++;
            }
            if(!AmberSeams.eligible(part,BODY.type.ore)) continue;
            assertEquals(Part.AMBER,part);
            int claim=y*256+z*16+x;
            pending.remember(BODY,x,y,z,claim,bed.get(x,y,z));
            wrapped.remember(copy,x-4096,y,z+4096,claim,image.get(x-4096,y,z+4096));
            gaps++;
        }
        bed.finish(pending,null);
        image.finish(wrapped,null);
        assertEquals(1434,coal);
        assertEquals(28,gaps);
        assertEquals(coal,bed.blocks.values().stream().filter(s->s.is(Blocks.COAL_ORE)).count());
        assertEquals(27,bed.finds.size()); // One stacked pair.
        assertEquals(bed.finds.size(),new HashSet<>(bed.finds.values()).size());
        assertEquals(bed.finds.size(),image.finds.size());
        bed.finds.forEach((p,seed)->{
            assertEquals(Part.AMBER,BODY.part(p.getX(),p.getY(),p.getZ()));
            assertEquals(seed,image.finds.get(p.offset(-4096,0,4096)));
        });
    }

    @Test void onlyStableUnclaimedCellsSurvive() {
        for(var part:Part.values()) for(var ore:Ore.values())
            assertEquals(part==Part.AMBER&&(ore==Ore.COAL||ore==Ore.LIGNITE),AmberSeams.eligible(part,ore));
        var bed=new Bed();
        var pending=new AmberSeams();
        var blocked=new BitSet();
        blocked.set(6); // Later body claimed the same rock state.
        var below=new Block[]{Blocks.AIR,Blocks.WATER,Blocks.GRAVEL,
                Blocks.SUSPICIOUS_GRAVEL,Blocks.STONE_SLAB,Blocks.STONE,Blocks.STONE,Blocks.COAL_ORE,Blocks.STONE};
        for(int x=0;x<below.length;x++) {
            bed.set(x,49,1,below[x].defaultBlockState());
            pending.remember(BODY,x,50,1,x,bed.get(x,50,1));
        }
        bed.set(5,50,1,Blocks.DIAMOND_ORE.defaultBlockState());
        pending.remember(BODY,7,50,1,7,bed.get(7,50,1)); // Duplicate seam.
        pending.remember(BODY,8,51,1,9,bed.get(8,51,1)); // No tower of falling blocks.
        bed.set(9,50,1,Blocks.CINNABAR.defaultBlockState());
        pending.remember(BODY,9,50,1,10,bed.get(9,50,1));
        bed.finish(pending,blocked);
        assertEquals(Set.of(new BlockPos(7,50,1),new BlockPos(8,50,1)),bed.finds.keySet());
        assertTrue(bed.get(5,50,1).is(Blocks.DIAMOND_ORE));
    }

    @Test void untouchedFindKeepsTableAndSeedAcrossReload() {
        var registries=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var state=Blocks.SUSPICIOUS_GRAVEL.defaultBlockState();
        var at=new BlockPos(8,47,6);
        var entity=new BrushableBlockEntity(at,state);
        entity.setLootTable(AmberSeams.TABLE,128947L);
        var saved=entity.saveWithFullMetadata(registries);
        var restored=BlockEntity.loadStatic(at,state,saved,registries);
        assertInstanceOf(BrushableBlockEntity.class,restored);
        var again=restored.saveWithFullMetadata(registries);
        assertEquals("realistic_worldgen:archaeology/amber",again.getStringOr("LootTable",""));
        assertEquals(128947L,again.getLongOr("LootTableSeed",0));
    }

    @Test void oneAmberWithOnlyTheThreeNamedInclusions() throws IOException {
        var table=JsonParser.parseString(Files.readString(RES.resolve("data/realistic_worldgen/loot_table/archaeology/amber.json"))).getAsJsonObject();
        var lang=JsonParser.parseString(Files.readString(RES.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertEquals("minecraft:archaeology",table.get("type").getAsString());
        assertEquals(1,table.getAsJsonArray("pools").size());
        var pool=table.getAsJsonArray("pools").get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        var names=new HashSet<String>();
        int total=0;
        for(var element:pool.getAsJsonArray("entries")) {
            var row=element.getAsJsonObject();
            assertEquals("realistic_worldgen:amber",row.get("name").getAsString());
            int weight=row.get("weight").getAsInt();
            total+=weight;
            if(row.has("modifier")) {
                var fn=row.getAsJsonObject("modifier");
                assertEquals("minecraft:set_components",fn.get("type").getAsString());
                var components=fn.getAsJsonObject("components");
                var key=components.getAsJsonObject("minecraft:item_name").get("translate").getAsString();
                names.add(lang.get(key).getAsString());
                String suffix=key.substring(key.lastIndexOf('.')+1);
                String model="amber_"+suffix;
                assertEquals("realistic_worldgen:"+model,components.get("minecraft:item_model").getAsString());
                var assets=RES.resolve("assets/realistic_worldgen");
                var item=JsonParser.parseString(Files.readString(assets.resolve("items/"+model+".json"))).getAsJsonObject();
                assertEquals("realistic_worldgen:item/"+model,item.getAsJsonObject("model").get("model").getAsString());
                var icon=JsonParser.parseString(Files.readString(assets.resolve("models/item/"+model+".json"))).getAsJsonObject();
                assertEquals("realistic_worldgen:item/"+model,icon.getAsJsonObject("textures").get("layer0").getAsString());
                var textures=assets.resolve("textures/item");
                assertNotEquals(-1L,Files.mismatch(textures.resolve("amber.png"),textures.resolve(model+".png")));
                assertEquals(1,weight);
            } else assertEquals(61,weight);
            // The offline bootstrap has only vanilla IDs. Validate the rest of the table through the real loot codec.
            row.addProperty("name","minecraft:resin_clump");
        }
        assertEquals(64,total);
        assertEquals(Set.of("Amber with a Fossil Leaf","Amber with a Fossil Seed","Amber with a Fossil Feather"),names);
        var ops=RegistryOps.create(JsonOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var decoded=LootTable.DIRECT_CODEC.parse(ops,table).getOrThrow();
        var saved=LootTable.DIRECT_CODEC.encodeStart(ops,decoded).getOrThrow().toString();
        for(String kind:Set.of("leaf","seed","feather")) {
            assertTrue(saved.contains("item.realistic_worldgen.amber."+kind),saved);
            assertTrue(saved.contains("realistic_worldgen:amber_"+kind),saved);
        }
    }
}
