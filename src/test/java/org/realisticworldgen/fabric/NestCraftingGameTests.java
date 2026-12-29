package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.bird.BirdContent;
import org.realisticworldgen.fabric.bird.BirdEggs;
import org.realisticworldgen.fabric.bird.BirdNestBlock;
import org.realisticworldgen.fabric.bird.EggClock;
import org.realisticworldgen.fabric.bird.BirdHomes;
import org.realisticworldgen.fabric.bird.Nests;
import org.realisticworldgen.fabric.wood.Hollows;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;
import org.realisticworldgen.fabric.wood.Wood;
import org.realisticworldgen.fabric.wood.WoodlandContent;

public final class NestCraftingGameTests {
    private static final InteractionHand MAIN=InteractionHand.MAIN_HAND;

    private static ItemStack craft(ServerLevel level,int width,ItemStack... cells) {
        var grid=CraftingInput.of(width,cells.length/width,List.of(cells));
        return level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level)
                .orElseThrow().value().assemble(grid);
    }

    private static ItemStack cup(ServerLevel level) {
        return craft(level,3,new ItemStack(Items.STICK),new ItemStack(Items.WHEAT),new ItemStack(Items.STICK),
                ItemStack.EMPTY,new ItemStack(Items.STICK),ItemStack.EMPTY);
    }

    @GameTest public void liveExcavationKeepsAttachedCocoaOnItsLog(GameTestHelper h) {
        var level=h.getLevel();
        var log=h.absolutePos(new BlockPos(3,4,3));
        level.setBlockAndUpdate(log.below(3),Blocks.DIRT.defaultBlockState());
        for(int dy=-2;dy<=1;dy++) level.setBlockAndUpdate(log.above(dy),Blocks.JUNGLE_LOG.defaultBlockState());
        h.assertTrue(BirdHomes.wildTrunk(level,log)&&Hollows.bored(level,log)!=null,"ordinary crownless trunk");
        for(var face:Direction.Plane.HORIZONTAL) {
            var side=log.relative(face);
            var pod=Blocks.COCOA.defaultBlockState().setValue(CocoaBlock.FACING,face.getOpposite());
            level.setBlockAndUpdate(side,pod);
            h.assertTrue(pod.canSurvive(level,side)&&Hollows.boreable(level,log),"valid pod with spare faces");
            h.assertFalse(Nests.holds(level,log,BirdNestBlock.Kind.HOLLOW),"skip cocoa support "+face);
            h.assertTrue(Hollows.bored(level,log)==null,"recheck a pod planted after selection "+face);
            var other=side.relative(face);
            level.setBlockAndUpdate(other,Blocks.JUNGLE_LOG.defaultBlockState());
            level.setBlockAndUpdate(side,pod.setValue(CocoaBlock.FACING,face));
            h.assertTrue(level.getBlockState(side).is(Blocks.COCOA)&&Hollows.bored(level,log)!=null,
                    "a pod on a different log does not block excavation");
            level.setBlockAndUpdate(side,Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(other,Blocks.AIR.defaultBlockState());
        }
        h.succeed();
    }

    @GameTest public void allTwentyTrunksRoundTripAsEmptyHollows(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var at=h.absolutePos(new BlockPos(3,3,3));
        player.snapTo(Vec3.atBottomCenterOf(at.south(2)));
        var hit=new BlockHitResult(Vec3.atCenterOf(at.below()),Direction.UP,at.below(),false);
        level.setBlockAndUpdate(at.below(),Blocks.STONE.defaultBlockState());
        for(var wood:Wood.values()) for(boolean bare:new boolean[]{false,true}) {
            var trunk=bare?wood.stripped():wood.log();
            var shell=craft(level,2,new ItemStack(Items.FLINT),new ItemStack(trunk));
            h.assertTrue(shell.is(WoodlandContent.TREE_HOLLOW.asItem())&&shell.getCount()==1,"Craft "+trunk);
            var expected=shell.copy();
            player.setItemInHand(MAIN,shell);
            shell.useOn(new UseOnContext(player,MAIN,hit));
            var placed=level.getBlockState(at);
            h.assertTrue(shell.isEmpty()&&placed.is(WoodlandContent.TREE_HOLLOW),"Place "+trunk);
            h.assertTrue(TreeHollowBlock.log(placed).is(trunk)&&placed.getValue(TreeHollowBlock.HELD)==Held.EMPTY
                    &&placed.getValue(TreeHollowBlock.FACING)==player.getDirection().getOpposite(),"Orientation "+trunk);
            var loot=Block.getDrops(placed,level,at,null,player,new ItemStack(Items.IRON_AXE));
            h.assertTrue(loot.size()==1&&ItemStack.matches(expected,loot.getFirst()),"Only the empty shell for "+trunk);
            level.setBlockAndUpdate(at,Blocks.AIR.defaultBlockState());
        }
        h.succeed();
    }

    @GameTest public void aFinishedCupSitsOnBuiltBranchesAndKeepsItsClutchOnRemoval(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var at=h.absolutePos(new BlockPos(3,3,3));
        var hit=new BlockHitResult(Vec3.atCenterOf(at.below()),Direction.UP,at.below(),false);
        player.snapTo(Vec3.atBottomCenterOf(at.east(2)));
        var cup=cup(level);
        h.assertTrue(ItemStack.matches(cup,new ItemStack(BirdContent.BIRD_NEST)),"One plain nest");
        for(var support:List.of(Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT,true),
                Blocks.BIRCH_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.X),
                Blocks.STONE.defaultBlockState())) {
            level.setBlockAndUpdate(at.below(),support);
            var stack=cup.copy();
            player.setItemInHand(MAIN,stack);
            stack.useOn(new UseOnContext(player,MAIN,hit));
            var placed=level.getBlockState(at);
            h.assertTrue(stack.isEmpty()&&placed==BirdContent.BIRD_NEST.defaultBlockState(),"Finished cup on "+support);
            var drops=Block.getDrops(placed,level,at,null,player,ItemStack.EMPTY);
            h.assertTrue(drops.size()==1&&ItemStack.matches(cup,drops.getFirst()),"Returned cup stacks with crafted cups");
            var brood=BirdNestBlock.laid(placed,BirdEggs.Species.ROCK_DOVE).setValue(BirdNestBlock.HATCH,EggClock.NESTLINGS);
            level.setBlockAndUpdate(at,brood);
            var carried=Block.getDrops(brood,level,at,null,player,ItemStack.EMPTY);
            var saved=carried.getFirst().getOrDefault(DataComponents.BLOCK_STATE,BlockItemStateProperties.EMPTY);
            h.assertTrue(carried.size()==1&&saved.apply(placed)==brood,"Nestlings never become harvestable eggs");
            level.setBlockAndUpdate(at,Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(at.below(),Blocks.AIR.defaultBlockState());
        h.assertFalse(BirdContent.BIRD_NEST.defaultBlockState().canSurvive(level,at),"No floating cup");
        h.succeed();
    }

    @GameTest public void liningAHollowConsumesOnePlainNestOnlyAfterAnAuthorizedWrite(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        var at=h.absolutePos(new BlockPos(3,3,3));
        player.snapTo(Vec3.atBottomCenterOf(at.south(2)));
        var hit=new BlockHitResult(Vec3.atCenterOf(at),Direction.SOUTH,at,false);
        var empty=TreeHollowBlock.of(Blocks.BIRCH_LOG.defaultBlockState(),Direction.SOUTH,Held.EMPTY);
        level.setBlockAndUpdate(at,empty);
        var stack=cup(level).copyWithCount(2);
        player.setItemInHand(MAIN,stack);
        player.setGameMode(GameType.ADVENTURE);
        h.assertTrue(empty.useItemOn(stack,level,player,MAIN,hit)==InteractionResult.FAIL,"No adventure edits");
        player.setGameMode(GameType.SURVIVAL);
        h.assertTrue(empty.useItemOn(stack.copy(),level,player,MAIN,hit)==InteractionResult.FAIL,"No stale hand");
        h.assertTrue(stack.getCount()==2&&level.getBlockState(at)==empty,"No charge for refused writes");
        empty.useItemOn(stack,level,player,MAIN,hit);
        empty.useItemOn(stack,level,player,MAIN,hit);
        var lined=level.getBlockState(at);
        h.assertTrue(lined==empty.setValue(TreeHollowBlock.HELD,Held.NEST)&&stack.getCount()==1,"Single deposit");
        var loot=Block.getDrops(lined,level,at,null,player,new ItemStack(Items.IRON_AXE));
        h.assertTrue(loot.size()==2&&loot.stream().allMatch(i->i.getCount()==1)
                &&loot.stream().anyMatch(i->i.is(BirdContent.BIRD_NEST.asItem()))
                &&loot.stream().anyMatch(i->i.is(WoodlandContent.TREE_HOLLOW.asItem())),"One shell and one lining");
        for(var held:List.of(Held.NEST,Held.CHIPS,Held.NUTS,Held.CACHE,Held.NEST_EGGS_1)) {
            var occupied=empty.setValue(TreeHollowBlock.HELD,held);
            level.setBlockAndUpdate(at,occupied);
            occupied.useItemOn(stack,level,player,MAIN,hit);
            h.assertTrue(level.getBlockState(at)==occupied&&stack.getCount()==1,"Protect "+held);
        }
        level.setBlockAndUpdate(at,empty);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("Keepsake"));
        empty.useItemOn(stack,level,player,MAIN,hit);
        h.assertTrue(level.getBlockState(at)==empty&&stack.getCount()==1,"Keep named cup intact");
        h.succeed();
    }

    @GameTest public void miningAnOccupiedHollowReturnsItsLiningOnce(GameTestHelper h) {
        var level=h.getLevel();
        var at=h.absolutePos(new BlockPos(3,3,3));
        var axe=new ItemStack(Items.IRON_AXE);
        // The loot conditions group the fresh and cracked states by their order in Held.
        for(var held:Held.values()) {
            if(!held.nest()) continue;
            var hollow=TreeHollowBlock.of(Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState(),Direction.SOUTH,held);
            var drops=Block.getDrops(hollow,level,at,null,null,axe);
            var bed=held.woven()?BirdContent.BIRD_NEST.asItem():WorldgenContent.WOOD_CHIPS.asItem();
            h.assertTrue(drops.size()==2&&drops.stream().allMatch(i->i.getCount()==1)
                    &&drops.stream().anyMatch(i->i.is(WoodlandContent.TREE_HOLLOW.asItem()))
                    &&drops.stream().anyMatch(i->ItemStack.matches(i,new ItemStack(bed))),
                    "Expected a shell and one plain lining for "+held);
        }
        h.succeed();
    }

    @GameTest public void chipsLineAnOpenUnclaimedHollowAndReturnAfterTheEgg(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        var at=h.absolutePos(new BlockPos(3,3,3));
        var empty=TreeHollowBlock.of(Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState(),Direction.SOUTH,Held.EMPTY);
        level.setBlockAndUpdate(at,empty);
        player.snapTo(Vec3.atBottomCenterOf(at.south(2).below()));
        player.setGameMode(GameType.SURVIVAL);
        player.setItemInHand(MAIN,ItemStack.EMPTY);
        var chips=new ItemStack(WorldgenContent.WOOD_CHIPS,2);
        player.setItemInHand(InteractionHand.OFF_HAND,chips);
        var hit=empty.getShape(level,at).clip(player.getEyePosition(),Vec3.atCenterOf(at.north()),at);
        h.assertTrue(hit!=null,"Sightline into cavity");
        var off=InteractionHand.OFF_HAND;
        level.setBlockAndUpdate(at.south(),Blocks.GLASS.defaultBlockState());
        h.assertTrue(empty.useItemOn(chips,level,player,off,hit)==InteractionResult.CONSUME,"Blocked mouth");
        level.setBlockAndUpdate(at.south(),Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(at.south().below(),Blocks.STONE.defaultBlockState());
        var id=player.getUUID();
        h.assertTrue(org.realisticworldgen.fabric.bird.NestClaims.claim(level,at,id,null),"Reserve hollow");
        try {
            h.assertTrue(empty.useItemOn(chips,level,player,off,hit)==InteractionResult.CONSUME,"Claimed");
        } finally {
            org.realisticworldgen.fabric.bird.NestClaims.release(level,at,id,null);
        }
        chips.set(DataComponents.CUSTOM_NAME,Component.literal("Keepsake"));
        h.assertTrue(empty.useItemOn(chips,level,player,off,hit)==InteractionResult.CONSUME,"Named chips");
        chips.remove(DataComponents.CUSTOM_NAME);
        h.assertTrue(empty.useItemOn(chips.copy(),level,player,off,hit)==InteractionResult.CONSUME,"Stale hand");
        h.assertTrue(chips.getCount()==2&&level.getBlockState(at)==empty,"Refusal has no cost");
        var lined=empty.setValue(TreeHollowBlock.HELD,Held.CHIPS);
        player.gameMode.useItemOn(player,level,chips,off,hit);
        h.assertTrue(level.getBlockState(at)==lined&&chips.getCount()==1,"One lining on stripped spruce");
        h.assertTrue(BirdHomes.available(lined,BirdEggs.Species.WOODPECKER)&&Nests.finished(lined),"Ready for birds");
        h.assertTrue(player.gameMode.useItemOn(player,level,player.getMainHandItem(),MAIN,hit)==InteractionResult.PASS,
                "Offhand offer must not withdraw the existing bed");
        player.gameMode.useItemOn(player,level,chips,off,hit);
        h.assertTrue(level.getBlockState(at)==lined&&chips.getCount()==1&&level.getBlockState(at.south()).isAir(),
                "No stacking or accidental placement on the ledge");
        player.setItemInHand(off,ItemStack.EMPTY);
        player.setItemInHand(MAIN,BirdEggs.egg(BirdEggs.Species.WOODPECKER));
        player.gameMode.useItemOn(player,level,player.getMainHandItem(),MAIN,hit);
        h.assertTrue(player.getMainHandItem().isEmpty()&&Nests.eggs(level.getBlockState(at))==1,"Egg accepted");
        player.gameMode.useItemOn(player,level,ItemStack.EMPTY,MAIN,hit);
        h.assertTrue(level.getBlockState(at)==lined,"First reach leaves chips");
        player.gameMode.useItemOn(player,level,ItemStack.EMPTY,MAIN,hit);
        h.assertTrue(level.getBlockState(at)==empty,"Second reach removes chips");
        var drops=level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(at).inflate(1));
        h.assertTrue(drops.size()==2&&drops.stream().allMatch(e->e.getItem().getCount()==1)
                &&drops.stream().anyMatch(e->e.getItem().is(WorldgenContent.WOOD_CHIPS.asItem()))
                &&drops.stream().anyMatch(e->e.getItem().is(BirdContent.BIRD_EGG)),"Exactly one egg and one lining");
        player.setGameMode(GameType.CREATIVE);
        player.setItemInHand(MAIN,chips);
        player.gameMode.useItemOn(player,level,chips,MAIN,hit);
        h.assertTrue(level.getBlockState(at)==lined&&chips.getCount()==1,"Creative keeps the chip");
        h.succeed();
    }
}
