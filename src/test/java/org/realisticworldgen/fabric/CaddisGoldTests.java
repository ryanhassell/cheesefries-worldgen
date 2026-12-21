package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.CaddisBlock.*;

class CaddisGoldTests {
    @BeforeAll static void prepare() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for(var item:List.of(Items.STICK,Items.FLINT,Items.STONE)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static StateDefinition<Block,BlockState> legacyStates() {
        // Use a private state definition without registering mod blocks in the vanilla test bootstrap.
        return new StateDefinition.Builder<Block,BlockState>(Blocks.STONE)
                .add(TUBES,WATERLOGGED,BED,PLACED,STORED_FLECKS)
                .create(Block::defaultBlockState,BlockState::new);
    }

    @Test void naturalCasesNeverRollLootAndPlacedCasesKeepTheirStoredFlecks() {
        var states=legacyStates().getPossibleStates();
        assertEquals(240,states.size());
        for(var state:states) {
            if(!state.getValue(PLACED)) {
                assertTrue(CaddisGold.drops(state,()->fail("natural case rolled loot")).isEmpty());
                continue;
            }
            int tubes=state.getValue(TUBES);
            var drops=CaddisGold.drops(state,()->List.of(new ItemStack(Items.STONE,tubes)));
            assertEquals(tubes,drops.stream().mapToInt(ItemStack::getCount).sum());
            assertEquals(Math.min(tubes,state.getValue(STORED_FLECKS)),
                    drops.stream().filter(CaddisGold::marked).mapToInt(ItemStack::getCount).sum());
        }
    }

    @Test void oldStacksRemainPlaceableButCannotHarvestNaturalTubesByStacking() {
        var state=legacyStates().any().setValue(TUBES,1).setValue(WATERLOGGED,true);
        var sand=Blocks.SAND.defaultBlockState();
        var one=CaddisBlock.placed(state,Blocks.WATER.defaultBlockState(),sand,true);
        assertTrue(one.getValue(PLACED));
        assertTrue(one.getValue(WATERLOGGED));
        assertEquals(CaddisContent.Bed.SAND,one.getValue(BED));
        var two=CaddisBlock.placed(one.setValue(TUBES,2),one,sand,false);
        assertEquals(2,two.getValue(TUBES));
        assertEquals(1,two.getValue(STORED_FLECKS));
        var wild=state.setValue(PLACED,false).setValue(TUBES,3).setValue(STORED_FLECKS,0);
        for(boolean marked:new boolean[]{false,true}) {
            var laid=CaddisBlock.placed(wild.setValue(TUBES,4),wild,sand,marked);
            assertTrue(laid.getValue(PLACED));
            assertEquals(1,laid.getValue(TUBES));
            assertEquals(marked?1:0,laid.getValue(STORED_FLECKS));
        }
    }

    @Test void templatePastesUncoverOnlyNaturalCasesAndKeepSourceWater() {
        var water=Fluids.WATER.getSource();
        for(var state:legacyStates().getPossibleStates()) {
            for(var destination:new FluidState[]{null,Fluids.EMPTY.defaultFluidState(),Fluids.LAVA.getSource(),
                    Fluids.WATER.getFlowing(4),water}) {
                var actual=CaddisBlock.templateState(state,destination);
                if(state.getValue(PLACED)) assertSame(state,actual);
                else assertSame((state.getValue(WATERLOGGED)||destination==water?Blocks.WATER:Blocks.AIR)
                        .defaultBlockState(),actual);
            }
        }
    }

    @Test void mixedTubesPreserveLootCountsAndOtherDrops() {
        // Vanilla items stand in for a mod block item in the plain registry bootstrap.
        var first=new ItemStack(Items.STICK);
        var others=new ItemStack(Items.STICK,3);
        var bonus=new ItemStack(Items.FLINT);
        for(int n=0;n<=4;n++) {
            var result=CaddisGold.split(Items.STICK,List.of(first,bonus,others),n);
            assertSame(bonus,result.get(1));
            assertEquals(4,result.stream().filter(s->s.is(Items.STICK)).mapToInt(ItemStack::getCount).sum());
            assertEquals(n,result.stream().filter(CaddisGold::marked).mapToInt(ItemStack::getCount).sum());
            for(var s:result) if(CaddisGold.marked(s)) {
                assertTrue(s.get(DataComponents.ITEM_NAME).toString().contains("caddis_case.gold"));
                assertEquals(1,s.get(DataComponents.LORE).lines().size());
            }
        }
        assertFalse(CaddisGold.marked(first)||CaddisGold.marked(others));
        assertEquals(1,CaddisGold.split(Items.STICK,List.of(first),4).getFirst().getCount());
        assertTrue(CaddisGold.split(Items.STICK,List.of(),4).isEmpty());
    }

    @Test void retiredNoteCannotUnlockAndLegacyModelsAndItemNamesRemain() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var notes=root.resolve("data/realistic_worldgen/advancement/prospecting");
        var note=JsonParser.parseString(Files.readString(notes.resolve("caddis.json"))).getAsJsonObject();
        assertFalse(note.has("display"));
        var criteria=note.getAsJsonObject("criteria");
        assertFalse(criteria.keySet().isEmpty());
        for(var criterion:criteria.entrySet())
            assertEquals("minecraft:impossible",criterion.getValue().getAsJsonObject().get("trigger").getAsString());
        assertFalse(Files.readString(notes.resolve("root.json")).contains("realistic_worldgen:caddis_case"));
        for(var key:List.of("gold","gold.hint")) assertTrue(lang.has("item.realistic_worldgen.caddis_case."+key));
        var parts=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/blockstates/caddis_case.json")))
                .getAsJsonObject().getAsJsonArray("multipart");
        assertEquals(12,parts.size());
        for(var part:parts) assertEquals(java.util.Set.of("bed","tubes"),part.getAsJsonObject().getAsJsonObject("when").keySet());
    }
}
