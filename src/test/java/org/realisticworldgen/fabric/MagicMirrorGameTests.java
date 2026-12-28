package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

public final class MagicMirrorGameTests {
    private static ItemStack craft(ServerLevel level) {
        var silver = new ItemStack(NewOreItems.SILVER_INGOT);
        var empty = ItemStack.EMPTY;
        var grid = CraftingInput.of(3,3,List.of(empty,silver,empty,
                silver.copy(),new ItemStack(Items.GLASS_PANE),silver.copy(),
                empty,new ItemStack(Items.ENDER_PEARL),empty));
        return level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level)
                .orElseThrow().value().assemble(grid);
    }

    private static void personalSpawn(ServerPlayer player, ServerLevel level, BlockPos pos) {
        player.setRespawnPosition(new ServerPlayer.RespawnConfig(
                LevelData.RespawnData.of(level.dimension(),pos,0,0),false),false);
    }

    @GameTest public void mirrorReturnsToBedAndCanBeInterrupted(GameTestHelper h) {
        var level=h.getLevel();
        var head=h.absolutePos(new BlockPos(3,2,3));
        for (int x=-1;x<=1;x++) for (int z=-1;z<=2;z++)
            level.setBlockAndUpdate(head.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        var bed=Blocks.BED.red().defaultBlockState().setValue(AbstractBedBlock.FACING,Direction.NORTH);
        level.setBlock(head.south(),bed.setValue(AbstractBedBlock.PART,BedPart.FOOT),2);
        level.setBlock(head,bed.setValue(AbstractBedBlock.PART,BedPart.HEAD),2);
        var player=h.makeMockServerPlayerInLevel();
        personalSpawn(player,level,head);
        var expected=player.findRespawnPositionAndUseSpawnBlock(false,TeleportTransition.DO_NOTHING);
        h.assertTrue(!expected.missingRespawnBlock() && expected.position().closerThan(Vec3.atCenterOf(head),3),"valid bed");
        var origin=Vec3.atBottomCenterOf(head.east(3));
        player.snapTo(origin);
        var stack=craft(level);
        h.assertTrue(stack.getItem() instanceof MagicMirrorItem && stack.getMaxStackSize()==1,"craft one mirror");
        player.setItemInHand(InteractionHand.OFF_HAND,stack);
        stack.use(level,player,InteractionHand.OFF_HAND);
        h.assertTrue(player.isUsingItem() && player.getUseItemRemainingTicks()==20,"one second channel");
        player.releaseUsingItem();
        h.assertTrue(player.position().equals(origin) && !player.getCooldowns().isOnCooldown(stack),"release cancels");
        stack.use(level,player,InteractionHand.OFF_HAND);
        player.fallDistance=80;
        player.setDeltaMovement(0,-2,0);
        var result=stack.finishUsingItem(level,player);
        player.stopUsingItem();
        h.assertTrue(player.position().closerThan(expected.position(),.001),"bed exit");
        h.assertTrue(player.fallDistance==0 && player.getDeltaMovement().lengthSqr()<.001,"no falling damage");
        h.assertTrue(result==stack && stack.getCount()==1 && player.getCooldowns().isOnCooldown(stack.copy()),"reusable and cooled down");
        player.snapTo(origin);
        stack.use(level,player,InteractionHand.OFF_HAND);
        h.assertTrue(!player.isUsingItem() && player.position().equals(origin),"cannot use twice");
        h.succeed();
    }

    @GameTest public void mirrorFallsBackToWorldSpawn(GameTestHelper h) {
        var level=h.getLevel();
        for (boolean missing : List.of(false,true)) {
            var player=h.makeMockServerPlayerInLevel();
            var air=h.absolutePos(new BlockPos(2,3,2));
            player.snapTo(Vec3.atCenterOf(air));
            if (missing) personalSpawn(player,level,air);
            // Vanilla samples a new safe column on each call, even for the same player.
            var home=level.getServer().findRespawnDimension();
            var origin=home.getRespawnData().pos();
            var radius=home.getGameRules().get(GameRules.RESPAWN_RADIUS);
            var mirror=craft(level);
            mirror.finishUsingItem(level,player);
            var actual=player.blockPosition();
            h.assertTrue(player.level()==home && Math.abs(actual.getX()-origin.getX())<=radius
                    && Math.abs(actual.getZ()-origin.getZ())<=radius && !player.isInWall(),
                    "world spawn fallback, missing bed = "+missing+" origin "+origin+" landing "+actual);
        }
        h.succeed();
    }

    @GameTest public void mirrorAvoidsDangerousBedExitAtCompletion(GameTestHelper h) {
        var level=h.getLevel();
        var head=h.absolutePos(new BlockPos(3,2,3));
        var exit=head.east();
        for (var pos:BlockPos.betweenClosed(head.offset(-1,-1,-1),head.offset(1,2,2))) {
            level.setBlock(pos,Blocks.STONE.defaultBlockState(),2);
        }
        var bed=Blocks.BED.red().defaultBlockState().setValue(AbstractBedBlock.FACING,Direction.NORTH);
        level.setBlock(head.south(),bed.setValue(AbstractBedBlock.PART,BedPart.FOOT),2);
        level.setBlock(head,bed.setValue(AbstractBedBlock.PART,BedPart.HEAD),2);
        var player=h.makeMockServerPlayerInLevel();
        player.snapTo(Vec3.atBottomCenterOf(head.east(3)));
        personalSpawn(player,level,head);
        h.assertTrue(player.findRespawnPositionAndUseSpawnBlock(false,TeleportTransition.DO_NOTHING)
                .missingRespawnBlock(),"sealed bed has no exit");
        level.setBlockAndUpdate(exit,Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(exit.above(),Blocks.AIR.defaultBlockState());
        var mirror=craft(level);
        player.setItemInHand(InteractionHand.MAIN_HAND,mirror);
        mirror.use(level,player,InteractionHand.MAIN_HAND);
        level.setBlockAndUpdate(exit.below(),Blocks.MAGMA_BLOCK.defaultBlockState());
        var unsafe=player.findRespawnPositionAndUseSpawnBlock(false,TeleportTransition.DO_NOTHING);
        h.assertTrue(!unsafe.missingRespawnBlock() && unsafe.position().equals(Vec3.atBottomCenterOf(exit)),
                "vanilla accepts the sole exit over magma");
        mirror.finishUsingItem(level,player);
        player.stopUsingItem();
        var fallback=level.getServer().findRespawnDimension();
        var spawn=fallback.getRespawnData().pos();
        var radius=fallback.getGameRules().get(GameRules.RESPAWN_RADIUS);
        var actual=player.blockPosition();
        h.assertTrue(player.level()==fallback && !actual.equals(exit) && Math.abs(actual.getX()-spawn.getX())<=radius
                && Math.abs(actual.getZ()-spawn.getZ())<=radius && player.getCooldowns().isOnCooldown(mirror),
                "dangerous exit uses shared spawn and success cooldown");
        h.assertTrue(player.getRespawnConfig().respawnData().pos().equals(head),"keep personal spawn");
        h.succeed();
    }

    @GameTest public void mirrorPreservesAnchorCharge(GameTestHelper h) {
        var nether=h.getLevel().getServer().getLevel(Level.NETHER);
        var spot=new BlockPos(8,160,8);
        var floor=nether.getBlockState(spot.below());
        var old=nether.getBlockState(spot);
        var player=h.makeMockServerPlayerInLevel();
        try {
            nether.setBlockAndUpdate(spot.below(),Blocks.STONE.defaultBlockState());
            nether.setBlockAndUpdate(spot,Blocks.RESPAWN_ANCHOR.defaultBlockState());
            personalSpawn(player,nether,spot);
            h.assertTrue(player.findRespawnPositionAndUseSpawnBlock(false,TeleportTransition.DO_NOTHING)
                    .missingRespawnBlock(),"empty anchor cannot be used");
            nether.setBlockAndUpdate(spot,Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE,1));
            var mirror=craft(h.getLevel());
            player.setItemInHand(InteractionHand.MAIN_HAND,mirror);
            mirror.use(h.getLevel(),player,InteractionHand.MAIN_HAND);
            mirror.finishUsingItem(h.getLevel(),player);
            h.assertTrue(player.level()==nether && player.position().closerThan(Vec3.atCenterOf(spot),3),"Nether return");
            h.assertTrue(nether.getBlockState(spot).getValue(RespawnAnchorBlock.CHARGE)==1,"preserve charge");
            h.assertTrue(player.getMainHandItem().is(mirror.getItem()),"keep mirror between dimensions");
        } finally {
            if (player.level()==nether) player.discard();
            nether.setBlockAndUpdate(spot,old);
            nether.setBlockAndUpdate(spot.below(),floor);
        }
        h.succeed();
    }
}
