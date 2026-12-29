package org.realisticworldgen.fabric.wood;

import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.bird.BirdEggs;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TreeHollowInventoryTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void eachDirectDepositReturnsExactlyOneAndNaturalRollsAreUnchanged() {
        assertNotEquals(BirdEggs.HOLE_DEFAULT,TreeHollowBlock.SINGLE_ITEM);
        int kinds=0;
        for(var held:Held.values()) {
            if(held.itemId()==null||!(held.store()||held.litter())) continue;
            kinds++;
            var original=RandomSource.create(99);
            var natural=RandomSource.create(99);
            var deposited=RandomSource.create(99);
            for(int i=0;i<128;i++) {
                assertEquals(1,held.takes(deposited,TreeHollowBlock.SINGLE_ITEM),held.name());
                assertEquals(held.takes(original),held.takes(natural,BirdEggs.HOLE_DEFAULT),held.name());
            }
        }
        assertEquals(11,kinds);
    }

    @Test void aPlayersLitterIsKeptButTheTreesOwnLitterCanStillBeCleared() {
        int deposits=0;
        for(var held:Held.values()) {
            if(held.store()||held.find()) {
                assertTrue(held.kept(BirdEggs.HOLE_DEFAULT),held.name());
                continue;
            }
            assertFalse(held.kept(BirdEggs.HOLE_DEFAULT),held.name());
            if(held.litter()&&held.itemId()!=null) {
                assertTrue(held.kept(TreeHollowBlock.SINGLE_ITEM),held.name());
                deposits++;
            } else assertFalse(held.kept(TreeHollowBlock.SINGLE_ITEM),held.name());
        }
        assertEquals(8,deposits);
    }

    @Test void speciesOnEggsNestsAndFindsNeverMeansADeposit() {
        for(var held:Held.values()) {
            if(held.eggs()>0||held.nest()||held.find()||held.itemId()==null)
                for(var species:TreeHollowBlock.SPECIES.getPossibleValues())
                    assertFalse(held.single(species),held.name());
        }
    }

    @Test void theRecessTakesChipsButTheOutsideStillAllowsBlockPlacement() {
        var at=new BlockPos(-16,65,31);
        var centre=Vec3.atCenterOf(at);
        for(var face:Direction.Plane.HORIZONTAL) {
            var cavity=TreeHollowBlock.cut(TreeHollowBlock.OPEN,face);
            var start=centre.relative(face,2);
            var back=cavity.clip(start,centre.relative(face.getOpposite(),1),at);
            var floor=cavity.clip(start,centre.add(0,-.30,0),at);
            assertNotNull(back);
            assertNotNull(floor);
            assertTrue(TreeHollowBlock.insideCavity(back));
            assertTrue(TreeHollowBlock.insideCavity(floor));
            for(var side:Direction.values()) {
                var target=side==face?centre.add(0,.375,0):centre;
                var bark=cavity.clip(target.relative(side,2),target,at);
                assertNotNull(bark);
                assertFalse(TreeHollowBlock.insideCavity(bark),face+" from "+side);
            }
        }
    }

    @Test void onePlainChipBedOnlyFitsAnEmptyHollowAndSurvivesTheClutch() {
        var empty=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE)
                .add(TreeHollowBlock.HELD,TreeHollowBlock.SPECIES)
                .create(Block::defaultBlockState,BlockState::new).any()
                .setValue(TreeHollowBlock.HELD,Held.EMPTY).setValue(TreeHollowBlock.SPECIES,BirdEggs.Species.ROBIN);
        var bed=Held.CHIPS;
        // A vanilla stack stands in for the already matched item in this registry-free check.
        var stack=new ItemStack(Holder.direct(Items.STICK),2);
        for(var held:Held.values()) {
            var result=TreeHollowBlock.chipBed(empty.setValue(TreeHollowBlock.HELD,held),stack);
            if(held!=Held.EMPTY) {assertNull(result,held.name());continue;}
            assertSame(bed,result.getValue(TreeHollowBlock.HELD));
            assertSame(BirdEggs.HOLE_DEFAULT,result.getValue(TreeHollowBlock.SPECIES));
            for(int count=1;count<=TreeHollowBlock.CLUTCH;count++)
                for(int stage=0;stage<=2;stage++)
                    assertSame(bed,bed.withEggs(count).withCrack(stage).withEggs(0));
            assertEquals(1,bed.takes(RandomSource.create(1),BirdEggs.HOLE_DEFAULT));
        }
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("Kept"));
        assertNull(TreeHollowBlock.chipBed(empty,stack));
        assertNull(TreeHollowBlock.chipBed(empty,ItemStack.EMPTY));
        assertEquals(2,stack.getCount());
        assertFalse(TreeHollowBlock.placedOne(false,stack,false));
        assertTrue(TreeHollowBlock.placedOne(true,stack,true));
        assertEquals(2,stack.getCount());
        assertTrue(TreeHollowBlock.placedOne(true,stack,false));
        assertEquals(1,stack.getCount());
    }

    @Test void breakingAHollowOnlyMultipliesNaturalFoodCaches() throws IOException {
        var path="/data/realistic_worldgen/loot_table/blocks/tree_hollow.json";
        var stream=getClass().getResourceAsStream(path);
        assertNotNull(stream);
        var caches=new HashSet<String>();
        try(var input=new InputStreamReader(stream,StandardCharsets.UTF_8)) {
            var pools=JsonParser.parseReader(input).getAsJsonObject().getAsJsonArray("pools");
            for(var pool:pools) for(var entry:pool.getAsJsonObject().getAsJsonArray("entries")) {
                var children=entry.getAsJsonObject().getAsJsonArray("children");
                if(children==null) continue;
                for(var child:children) {
                    var item=child.getAsJsonObject();
                    if(!item.has("modifier")) continue;
                    var modifier=item.getAsJsonObject("modifier");
                    if(!modifier.get("type").getAsString().equals("minecraft:set_count")) continue;
                    assertEquals(3,modifier.get("count").getAsInt());
                    var guard=modifier.getAsJsonObject("condition");
                    assertEquals("minecraft:inverted",guard.get("type").getAsString());
                    var match=guard.getAsJsonObject("term");
                    assertEquals("minecraft:match_block",match.get("type").getAsString());
                    assertEquals("realistic_worldgen:tree_hollow",match.get("blocks").getAsString());
                    assertEquals(TreeHollowBlock.SINGLE_ITEM.getSerializedName(),
                            match.getAsJsonObject("state").get("species").getAsString());
                    caches.add(item.get("name").getAsString());
                }
            }
        }
        assertEquals(Set.of(Held.NUTS.itemId(),Held.CONES.itemId(),Held.BERRIES.itemId()),caches);
    }
}
