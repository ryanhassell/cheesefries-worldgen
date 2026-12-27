package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.BlastByproducts;

import static org.junit.jupiter.api.Assertions.*;

final class ChromitePodTests {
    @BeforeAll static void init() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Small 847. The standing square is at the edge of the chunk.
    private static final BlockPos TIP=new BlockPos(-7442,168,-2834);
    private static final BlockPos FEET=TIP.south();

    private static final class Wall implements DepositBlocks.Store {
        final Map<BlockPos,BlockState> states=new HashMap<>();
        final Set<BlockPos> laid=new HashSet<>();
        boolean clear=true;
        Wall() {
            states.put(FEET,Blocks.AIR.defaultBlockState());
            states.put(FEET.above(),Blocks.CAVE_AIR.defaultBlockState());
        }
        static int top(int x,int z) {
            assertEquals(-7456,x&~15);
            assertEquals(-2848,z&~15);
            return 177;
        }
        public boolean openForRib(int x,int y,int z) {return clear;}
        public BlockState get(int x,int y,int z) {
            top(x,z);
            return states.getOrDefault(new BlockPos(x,y,z),Blocks.STONE.defaultBlockState());
        }
        public void set(int x,int y,int z,BlockState state) {
            var p=new BlockPos(x,y,z);
            assertTrue(get(x,y,z).is(Blocks.STONE));
            assertTrue(state.is(Blocks.IRON_ORE));
            assertTrue(laid.add(p));
            states.put(p,state);
        }
        public void brushable(int x,int y,int z,long seed,net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> table) {
            fail("no archaeology");
        }
        boolean place(ChromitePod.Mantle mantle) {
            return ChromitePod.place(-7456,-2848,63,Wall::top,this,Blocks.STONE,Blocks.IRON_ORE,mantle);
        }
    }

    @Test void allRockIsConnectedToAReachableTip() {
        var wall=new Wall();
        assertTrue(ChromitePod.sample(847,-7456,-2848));
        assertTrue(wall.place((x,z)->true));
        assertTrue(wall.laid.contains(TIP));
        var todo=new ArrayDeque<BlockPos>();todo.add(TIP);
        var visited=new HashSet<BlockPos>();
        while(!todo.isEmpty()) {
            var p=todo.remove();
            if(visited.add(p))
                for(var d:Direction.values()) if(wall.laid.contains(p.relative(d))) todo.add(p.relative(d));
        }
        assertEquals(14,visited.size());
        assertEquals(wall.laid,visited);
        assertFalse(wall.place((x,z)->true));
    }

    @Test void refuseIncompletePodOrUnsafeExposureBeforeWritingAnything() {
        for(var p:List.of(TIP,TIP.north(3),TIP.north(2).above(),TIP.north(5))) {
            var wall=new Wall();
            wall.states.put(p,Blocks.GOLD_ORE.defaultBlockState());
            assertFalse(wall.place((x,z)->true));
            assertTrue(wall.laid.isEmpty());
        }
        for(var p:List.of(FEET,FEET.above(),FEET.below())) {
            var wall=new Wall();
            wall.states.put(p,Blocks.WATER.defaultBlockState());
            assertFalse(wall.place((x,z)->true));
            assertTrue(wall.laid.isEmpty());
        }
        var wall=new Wall();
        assertFalse(wall.place((x,z)->z!=TIP.getZ()-4));
        wall.clear=false;
        assertFalse(wall.place((x,z)->true));
        assertTrue(wall.laid.isEmpty());
    }

    @Test void cliffTipNeedsAnIntactBackAndARealStandingSquare() {
        // A cliff may have a single cap at the exposure. A free-standing
        // spur without four blocks of cover at the far end cannot qualify.
        for(int cover:new int[]{3,4}) {
            var wall=new Wall();
            DepositBlocks.Top cliff=(x,z)->z==TIP.getZ()?169:168+cover;
            boolean found=ChromitePod.place(-7456,-2848,63,cliff,wall,Blocks.STONE,Blocks.IRON_ORE,(x,z)->true);
            assertEquals(cover==4,found);
            assertEquals(found?14:0,wall.laid.size());
        }
        var wall=new Wall();
        assertFalse(ChromitePod.place(-7456,-2848,63,(x,z)->z==FEET.getZ()?166:177,wall,
                Blocks.STONE,Blocks.IRON_ORE,(x,z)->true));
        assertTrue(wall.laid.isEmpty());
        assertFalse(ChromitePod.sample(847,24080,-22656));
    }

    @Test void byproductSpaceControlsOutputButNeverChangesFluxConsumption() {
        String metal="realistic_worldgen:chromium_nugget";
        var actual=RandomSource.create(847);
        var expected=RandomSource.create(847);
        for(int i=0;i<128;i++) {
            String id=switch(i%4) {case 0->null; case 1,2->metal; default->"minecraft:iron_nugget";};
            int count=i%4==2?64:1;
            var out=Chromite.recover(id,count,64,actual);
            assertEquals(i%4<2?metal:null,out.byproduct());
            assertEquals(expected.nextDouble()<BlastByproducts.FLUX_SPENT,out.spendFlux());
        }
    }

    @Test void ironHostAndPrimaryBlastAreDistinctFromTheNewByproduct()throws IOException {
        var base=Path.of("src/main/resources/data/realistic_worldgen");
        var blast=JsonParser.parseString(Files.readString(base.resolve("recipe/iron_nugget_from_blasting_raw_chromite.json"))).getAsJsonObject();
        assertEquals("minecraft:blasting",blast.get("type").getAsString());
        assertEquals("realistic_worldgen:raw_chromite",blast.get("ingredient").getAsString());
        assertEquals("minecraft:iron_nugget",blast.getAsJsonObject("result").get("id").getAsString());
        var legacy=Files.readString(base.resolve("loot_table/blocks/peridotite_iron_ore.json"));
        assertTrue(legacy.contains("minecraft:raw_iron"));
        assertFalse(legacy.contains("raw_chromite"));
        var loot=JsonParser.parseString(Files.readString(base.resolve("loot_table/blocks/massive_chromite.json"))).getAsJsonObject();
        assertEquals("realistic_worldgen:raw_chromite",loot.getAsJsonArray("pools").get(0).getAsJsonObject()
                .getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test void onlyIronGearGetsItsOwnDurabilityFactor() {
        assertEquals(500,StainlessRecipe.durability(Items.IRON_PICKAXE,250));
        assertEquals(500,StainlessRecipe.durability(Items.IRON_SPEAR,250));
        assertEquals(264,StainlessRecipe.durability(Items.IRON_HELMET,165));
        assertEquals(312,StainlessRecipe.durability(Items.IRON_BOOTS,195));
        assertEquals(0,StainlessRecipe.durability(Items.SHEARS,238));
        assertEquals(0,StainlessRecipe.durability(Items.STONE_PICKAXE,131));
    }

    @Test void twoConversionsAreLosslessAndUnlockByRecipeId() throws IOException {
        var data=Path.of("src/main/resources/data/realistic_worldgen");
        String nugget="realistic_worldgen:chromium_nugget",ingot="realistic_worldgen:chromium_ingot";
        for(boolean pack:new boolean[]{true,false}) {
            String name=pack?"chromium_ingot_from_nuggets":"chromium_nuggets_from_ingot";
            var row=JsonParser.parseString(Files.readString(data.resolve("recipe/"+name+".json"))).getAsJsonObject();
            var input=row.getAsJsonArray("ingredients");
            assertEquals(pack?9:1,input.size());
            for(var item:input) assertEquals(pack?nugget:ingot,item.getAsString());
            var out=row.getAsJsonObject("result");
            assertEquals(pack?ingot:nugget,out.get("id").getAsString());
            assertEquals(pack?1:9,out.get("count").getAsInt());
            var unlock=JsonParser.parseString(Files.readString(data.resolve("advancement/recipes/misc/"+name+".json"))).getAsJsonObject();
            assertEquals("realistic_worldgen:"+name,unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        }
        assertFalse(Files.exists(data.resolve("recipe/iron_nugget_from_smelting_raw_chromite.json")));
    }
}
