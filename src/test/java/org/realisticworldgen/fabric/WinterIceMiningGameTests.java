package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.phys.Vec3;

public final class WinterIceMiningGameTests {
    @GameTest public void onlyWeatherIceReturnsWaterOnOrdinaryHarvest(GameTestHelper test) {
        var level=test.getLevel();
        var pos=test.absolutePos(new BlockPos(3,2,3));
        for(var side:Direction.values())if(side!=Direction.UP)
            level.setBlockAndUpdate(pos.relative(side),Blocks.STONE.defaultBlockState());
        var player=test.makeMockServerPlayerInLevel();
        try {
            player.setGameMode(GameType.SURVIVAL);
            test.assertTrue(!player.preventsBlockDrops(),"Expected a survival harvest");
            player.snapTo(Vec3.atBottomCenterOf(pos.east().above()));
            player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            level.setBlockAndUpdate(pos,Blocks.WATER.defaultBlockState());
            test.assertTrue(SeasonalIceService.freeze(level,pos,0),"Could not freeze the isolated source");
            level.setBlockAndUpdate(pos,level.getBlockState(pos).setValue(CrackingIceBlock.AGE,2));
            test.assertTrue(SeasonalIceService.frozenSource(level,pos),"Cracking retired ownership");
            test.assertTrue(player.gameMode.destroyBlock(pos),"Survival mining rejected");
            test.assertTrue(level.getBlockState(pos).is(Blocks.WATER)&&level.getFluidState(pos).isSource()
                    &&!SeasonalIceService.frozenSource(level,pos),"Mining drained the pool or kept its marker");

            test.assertTrue(SeasonalIceService.freeze(level,pos,1),"Could not refreeze");
            level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos,Blocks.BRITTLE_ICE.defaultBlockState());
            test.assertTrue(player.gameMode.destroyBlock(pos)&&level.getBlockState(pos).isAir(),
                    "Placed brittle ice must not create water");

            level.setBlockAndUpdate(pos,Blocks.WATER.defaultBlockState());
            test.assertTrue(SeasonalIceService.freeze(level,pos,2),"Could not freeze for Silk Touch");
            var pick=new ItemStack(Items.IRON_PICKAXE);
            pick.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH),1);
            player.setItemInHand(InteractionHand.MAIN_HAND,pick);
            test.assertTrue(player.gameMode.destroyBlock(pos)&&level.getBlockState(pos).isAir()
                    &&!SeasonalIceService.frozenSource(level,pos),"Silk Touch left a second source");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }
}
