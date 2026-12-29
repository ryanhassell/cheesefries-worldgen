package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

public final class WorkshopGameTests {
    @GameTest public void recipesAndCuts(GameTestHelper h) {
        var level=h.getLevel();
        var iron=new ItemStack(Items.IRON_INGOT);
        var log=new ItemStack(Items.SPRUCE_LOG);
        var plank=new ItemStack(Items.BIRCH_PLANKS);
        var brick=new ItemStack(Items.BRICK);
        var empty=ItemStack.EMPTY;
        var bench=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,log,empty,log));
        var kiln=CraftingInput.of(3,2,List.of(brick,brick,brick,brick,new ItemStack(Items.FURNACE),brick));
        h.assertTrue(craft(level,bench).is(Workshop.CUTTER.asItem()),"woodcutter recipe");
        h.assertTrue(craft(level,kiln).is(Workshop.KILN.asItem()),"kiln recipe");
        var shapes=new HashSet<>();
        int inputs=0;
        for(var item:BuiltInRegistries.ITEM) {
            var cuts=Workshop.cuts(new ItemStack(item));
            if(cuts.isEmpty())continue;
            inputs++;
            h.assertTrue(cuts.size()==6,"all six options");
            for(var cut:cuts) {
                h.assertTrue(!cut.stack().isEmpty()&&cut.stack().getCount()==cut.amount(),"registered result");
                shapes.add(cut.block());
            }
        }
        h.assertTrue(inputs==26&&shapes.size()==84,"all 14 wood families and bark blocks");
        h.assertTrue(Workshop.cuts(log).equals(Workshop.cuts(new ItemStack(Items.SPRUCE_WOOD))),"bark wood");
        h.assertTrue(Workshop.cuts(plank).isEmpty(),"no planks");
        h.succeed();
    }

    @GameTest public void logFencesAndGatesUseCommonWoodenTags(GameTestHelper h) {
        var seen=new HashSet<>();
        for(var item:BuiltInRegistries.ITEM)for(var cut:Workshop.cuts(new ItemStack(item))) {
            boolean gate=cut.block() instanceof FenceGateBlock;
            if(!gate&&!(cut.block() instanceof FenceBlock))continue;
            if(!seen.add(cut.block()))continue;
            var state=cut.block().defaultBlockState();
            var stack=cut.stack();
            h.assertTrue(state.is(gate?ConventionalBlockTags.WOODEN_FENCE_GATES:ConventionalBlockTags.WOODEN_FENCES)
                    &&state.is(gate?ConventionalBlockTags.FENCE_GATES:ConventionalBlockTags.FENCES),
                    "common block tags for "+cut.block());
            h.assertTrue(stack.is(gate?ConventionalItemTags.WOODEN_FENCE_GATES:ConventionalItemTags.WOODEN_FENCES)
                    &&stack.is(gate?ConventionalItemTags.FENCE_GATES:ConventionalItemTags.FENCES),
                    "common item tags for "+cut.block());
        }
        h.assertTrue(seen.size()==28,"fence and gate for each log family");
        h.succeed();
    }

    private static ItemStack craft(ServerLevel level,CraftingInput input) {
        return level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,level)
                .orElseThrow().value().assemble(input);
    }

    @GameTest public void woodcutterAcceptsDatePalmLogsInEitherLeg(GameTestHelper h) {
        var empty=ItemStack.EMPTY;
        var iron=new ItemStack(Items.IRON_INGOT);
        var plank=new ItemStack(Items.BIRCH_PLANKS);
        var logs=List.of(new ItemStack(Items.OAK_LOG),new ItemStack(OasisContent.DATE_PALM_LOG));
        for(var left:logs)for(var right:logs) {
            var input=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,left,empty,right));
            h.assertTrue(craft(h.getLevel(),input).is(Workshop.CUTTER.asItem()),"woodcutter legs "+left+" and "+right);
        }
        h.succeed();
    }

    @GameTest public void bambooCanBuildTheWoodcutterBeforeItIsSawn(GameTestHelper h) {
        var empty=ItemStack.EMPTY;
        var iron=new ItemStack(Items.IRON_INGOT);
        var plank=new ItemStack(Items.BAMBOO_PLANKS);
        var whole=new ItemStack(Items.BAMBOO_BLOCK);
        var stripped=new ItemStack(Items.STRIPPED_BAMBOO_BLOCK);
        var legs=List.of(whole,stripped,new ItemStack(Items.OAK_LOG));
        for(var left:legs)for(var right:legs) {
            var input=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,left,empty,right));
            h.assertTrue(ItemStack.matches(craft(h.getLevel(),input),new ItemStack(Workshop.CUTTER)),
                    "One woodcutter with legs "+left+" and "+right);
        }
        for(var invalid:List.of(new ItemStack(Items.BAMBOO),plank,empty)) {
            var input=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,whole,empty,invalid));
            h.assertTrue(h.getLevel().getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,h.getLevel())
                    .filter(r->r.value().assemble(input).is(Workshop.CUTTER.asItem())).isEmpty(),"Invalid leg "+invalid);
        }
        h.assertTrue(Workshop.cuts(whole).size()==6&&Workshop.cuts(stripped).isEmpty(),"Only whole bamboo keeps its bark");
        h.succeed();
    }

    @GameTest public void woodcutterChargesOneLogAndKeepsUncutStock(GameTestHelper h) {
        var player=h.makeMockServerPlayerInLevel();
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(2,2,2));
        level.setBlockAndUpdate(pos,Workshop.CUTTER.defaultBlockState());
        player.snapTo(net.minecraft.world.phys.Vec3.atCenterOf(pos));
        var menu=new WoodcutterMenu(1,player.getInventory(),ContainerLevelAccess.create(level,pos));
        h.assertFalse(menu.clickMenuButton(player,0),"cannot cut air");
        menu.getSlot(0).set(new ItemStack(Items.OAK_LOG,3));
        h.assertFalse(menu.clickMenuButton(player,-1)||menu.clickMenuButton(player,6),"invalid cut");
        h.assertTrue(menu.clickMenuButton(player,0),"select fence");
        var fence=Workshop.cuts(new ItemStack(Items.OAK_LOG)).getFirst().block().asItem();
        var take=menu.quickMoveStack(player,1);
        h.assertTrue(take.is(fence)&&take.getCount()==3&&player.getInventory().countItem(fence)==3,"one batch");
        h.assertTrue(menu.getSlot(0).getItem().getCount()==2&&menu.getSlot(1).getItem().getCount()==3,
                "one log spent and same cut ready");
        menu.getSlot(0).set(new ItemStack(Items.BIRCH_LOG,2));
        h.assertTrue(menu.getSlot(1).getItem().isEmpty()&&menu.selected()==-1,"no stale oak result");
        menu.clickMenuButton(player,3);
        var slab=menu.getSlot(1).getItem().getItem();
        for(int i=0;i<36;i++)player.getInventory().setItem(i,new ItemStack(Items.STONE,64));
        player.getInventory().setItem(0,new ItemStack(slab,62));
        h.assertTrue(menu.quickMoveStack(player,1).isEmpty()&&menu.getSlot(0).getItem().getCount()==2
                &&player.getInventory().countItem(slab)==62,"reject partial transfer");
        player.getInventory().setItem(0,ItemStack.EMPTY);
        menu.removed(player);
        h.assertTrue(player.getInventory().countItem(Items.BIRCH_LOG)==2,"return unused logs only");
        h.succeed();
    }

    @GameTest public void kilnAcceptsLocalStoneAndIgnoresOreRecipes(GameTestHelper h) {
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(3,2,3));
        level.setBlockAndUpdate(pos,Workshop.KILN.defaultBlockState());
        var kiln=(Kiln)level.getBlockEntity(pos);
        var shale=BuiltInRegistries.ITEM.getOptional(Workshop.id("shale")).orElseThrow();
        var menu=kiln.createMenu(2,h.makeMockServerPlayerInLevel().getInventory());
        h.assertTrue(menu.getSlot(0).mayPlace(new ItemStack(shale))
                &&menu.getSlot(0).mayPlace(new ItemStack(Items.RESIN_CLUMP)),"shale and resin");
        h.assertFalse(menu.getSlot(0).mayPlace(new ItemStack(Items.REDSTONE_ORE)),"even ores in vanilla's blocks category");
        kiln.setItem(0,new ItemStack(shale));
        kiln.setItem(1,new ItemStack(Items.COAL));
        for(int i=0;i<100;i++)AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
        h.assertTrue(kiln.getItem(2).is(Items.STONE),"shale fires into stone");
        h.succeed();
    }

    @GameTest public void kilnFiresEightGlassPerCoalInEightHundredTicks(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var level=h.getLevel();
        level.setBlockAndUpdate(pos,Workshop.KILN.defaultBlockState());
        var kiln=(Kiln)level.getBlockEntity(pos);
        h.assertTrue(kiln.canPlaceItemThroughFace(0,new ItemStack(Items.SAND),Direction.UP)
                &&kiln.canPlaceItem(0,new ItemStack(Items.CLAY_BALL))
                &&!kiln.canPlaceItem(0,new ItemStack(OasisContent.DATE_PALM_LOG)),"building inputs");
        h.assertFalse(kiln.canPlaceItem(0,new ItemStack(Items.RAW_IRON))
                ||kiln.canPlaceItem(0,new ItemStack(Items.BEEF))||kiln.canPlaceItem(0,new ItemStack(Items.IRON_ORE)),
                "no meals or ores");
        kiln.setItem(0,new ItemStack(Items.SAND,9));
        kiln.setItem(1,new ItemStack(Items.COAL));
        for(int i=1;i<=801;i++) {
            AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
            if(i==99)h.assertTrue(kiln.getItem(2).isEmpty()&&level.getBlockState(pos).getValue(AbstractFurnaceBlock.LIT),"heating");
            if(i==100)h.assertTrue(kiln.getItem(2).is(Items.GLASS),"glass at five seconds");
        }
        h.assertTrue(kiln.getItem(2).getCount()==8&&kiln.getItem(0).getCount()==1&&kiln.getItem(1).isEmpty()
                &&!level.getBlockState(pos).getValue(AbstractFurnaceBlock.LIT),"one coal, eight blocks, fire out");
        h.succeed();
    }
}
