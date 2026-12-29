package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

public final class GreisenPocketGameTests {
    @GameTest public void brushOnceWithoutIdentifyingTheSample(GameTestHelper test) {
        var level=test.getLevel();
        var pos=test.absolutePos(new BlockPos(3,3,3));
        var player=test.makeMockPlayer(GameType.SURVIVAL);
        var before=SampleKnowledge.known(player);
        var state=GreisenContent.POCKET.defaultBlockState();
        level.setBlockAndUpdate(pos.below(),Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos,state);
        Brushables.seed(level.getChunkAt(pos),pos,GreisenPocket.TABLE,847L);
        GreisenContent.POCKET.tick(state,level,pos,level.getRandom());
        test.assertTrue(level.getBlockState(pos).is(GreisenContent.POCKET),"Intact in the roof");
        var entity=(BrushableBlockEntity)level.getBlockEntity(pos);
        var tag=entity.getUpdateTag(level.registryAccess());
        test.assertTrue(entity.getItem().isEmpty()&&!tag.contains("item")&&!tag.contains("LootTable"),"No preview of a sealed pocket");
        var pick=new ItemStack(Items.DIAMOND_PICKAXE);
        pick.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH),1);
        test.assertTrue(Block.getDrops(state,level,pos,entity,player,pick).isEmpty(),"No portable or duplicate loot");
        var brush=new ItemStack(Items.BRUSH);
        long now=level.getGameTime();
        test.assertTrue(!entity.brush(now,level,player,Direction.NORTH,brush),"First stroke");
        var one=entity.getItem().copy();
        test.assertTrue(one.getCount()==1,"One find");
        var saved=entity.saveWithFullMetadata(level.registryAccess());
        var copy=(BrushableBlockEntity)BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
        test.assertTrue(!saved.contains("LootTable")&&copy!=null&&ItemStack.matches(one,copy.getItem()),"Reload keeps the roll");
        int stages=1;
        for(int i=1;i<10;i++) {
            stages|=1<<level.getBlockState(pos).getValue(BlockStateProperties.DUSTED);
            test.assertTrue(!entity.brush(now+i*10L-1,level,player,Direction.NORTH,brush),"Early stroke ignored");
            test.assertTrue(entity.brush(now+i*10L,level,player,Direction.NORTH,brush)==(i==9),"Ten spaced strokes");
        }
        test.assertTrue(stages==15&&level.getBlockState(pos).is(GreisenContent.GREISEN)
                &&level.getBlockEntity(pos)==null,"Four stages then spent rock");
        var finds=level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(1.5));
        test.assertTrue(finds.size()==1&&ItemStack.matches(one,finds.getFirst().getItem()),"One matching item");
        test.assertTrue(SampleKnowledge.known(player).equals(before)
                &&SampleKnowledge.unknown(player,new ItemStack(NewOreItems.FLUORITE)),"Brushing never identifies a specimen");
        test.succeed();
    }

    @GameTest public void anotherBrusherFinishesOppositeLava(GameTestHelper test) {
        var level=test.getLevel();
        var pos=test.absolutePos(new BlockPos(3,3,3));
        var starter=test.makeMockPlayer(GameType.SURVIVAL);
        var finisher=test.makeMockPlayer(GameType.SURVIVAL);
        var first=new ItemStack(Items.BRUSH);
        var last=new ItemStack(Items.BRUSH);
        level.setBlockAndUpdate(pos,GreisenContent.POCKET.defaultBlockState());
        level.setBlockAndUpdate(pos.south().below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.south(),Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos.north(),Blocks.AIR.defaultBlockState());
        Brushables.seed(level.getChunkAt(pos),pos,GreisenPocket.TABLE,847L);
        var pocket=(BrushableBlockEntity)level.getBlockEntity(pos);
        long now=level.getGameTime();
        test.assertTrue(!pocket.brush(now,level,starter,Direction.NORTH,first),"Started on the north side");
        var find=pocket.getItem().copy();
        test.assertTrue(!pocket.brush(now,level,finisher,Direction.SOUTH,last),"Shared cooldown");
        level.setBlockAndUpdate(pos.north(),Blocks.LAVA.defaultBlockState());
        for(int i=1;i<=9;i++) {
            test.assertTrue(pocket.brush(now+i*10L,level,finisher,Direction.SOUTH,last)==(i==9),"Only the tenth stroke finishes");
        }
        var drops=level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(1.5));
        test.assertTrue(drops.size()==1&&ItemStack.matches(find,drops.getFirst().getItem())
                &&drops.getFirst().blockPosition().equals(pos.south()),"One original find on the open side");
        test.assertTrue(level.getBlockEntity(pos)==null&&level.getBlockState(pos).is(GreisenContent.GREISEN),"Spent once");
        test.succeed();
    }
}
