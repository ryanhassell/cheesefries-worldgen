package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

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

    @GameTest public void seasonalBreakthroughSignalsOnceAfterRestoringWater(GameTestHelper test) {
        var level=test.getLevel();
        var center=new BlockPos(3,2,3);
        var natural=test.absolutePos(center);
        var placed=test.absolutePos(center.east(2));
        var partial=test.absolutePos(center.west(2));
        // Three isolated pools so neither propagated cracking nor the 24-tick cooldown links cases.
        for(var pos:List.of(natural,placed,partial)) {
            for(var side:Direction.values())if(side!=Direction.UP)
                level.setBlockAndUpdate(pos.relative(side),Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos,Blocks.WATER.defaultBlockState());
            test.assertTrue(SeasonalIceService.freeze(level,pos,0),"Expected a frozen source");
        }
        var missing=natural.offset(262144,0,0);
        var chunks=level.getChunkSource();
        int cx=missing.getX()>>4,cz=missing.getZ()>>4;
        test.assertTrue(chunks.getChunkNow(cx,cz)==null&&!SeasonalIceService.frozenSource(level,missing)
                &&!SeasonalIceService.freeze(level,missing,0)&&chunks.getChunkNow(cx,cz)==null,
                "Unloaded column acquired ownership or loaded a chunk");

        record Break(Vec3 origin,GameEvent.Context context,BlockState after) {}
        var breaks=new ArrayList<Break>();
        var listener=new GameEventListener() {
            @Override public PositionSource getListenerSource() {return new BlockPositionSource(natural);}
            @Override public int getListenerRadius() {return 3;}
            @Override public boolean handleGameEvent(ServerLevel world,Holder<GameEvent> event,
                                                       GameEvent.Context context,Vec3 origin) {
                if(event!=GameEvent.BLOCK_DESTROY)return false;
                breaks.add(new Break(origin,context,world.getBlockState(BlockPos.containing(origin))));
                return true;
            }
        };
        var registry=level.getChunkAt(natural).getListenerRegistry(SectionPos.blockToSectionCoord(natural.getY()));
        var player=test.makeMockPlayer(GameType.SURVIVAL);
        var cracked=Blocks.BRITTLE_ICE.defaultBlockState().setValue(CrackingIceBlock.AGE,3);
        registry.register(listener);
        try {
            level.setBlockAndUpdate(partial,cracked.setValue(CrackingIceBlock.AGE,2));
            Blocks.BRITTLE_ICE.stepOn(level,partial,level.getBlockState(partial),player);
            Blocks.BRITTLE_ICE.stepOn(level,partial,level.getBlockState(partial),player);
            test.assertTrue(level.getBlockState(partial)==cracked&&SeasonalIceService.frozenSource(level,partial)
                    &&breaks.isEmpty(),"Partial crack or immediate repeat counted as a break");

            // Positive listener control. A replacement made with the real block item must shatter to air.
            level.setBlockAndUpdate(placed,Blocks.AIR.defaultBlockState());
            var stack=new ItemStack(Items.BRITTLE_ICE);
            player.setItemInHand(InteractionHand.MAIN_HAND,stack);
            test.placeAt(player,stack,center.east(2).below(),Direction.UP);
            test.assertTrue(level.getBlockState(placed).is(Blocks.BRITTLE_ICE)
                    &&!SeasonalIceService.frozenSource(level,placed)&&breaks.isEmpty(),"Placement inherited the source");
            level.setBlockAndUpdate(placed,cracked);
            Blocks.BRITTLE_ICE.stepOn(level,placed,level.getBlockState(placed),player);
            test.assertTrue(level.getBlockState(placed).isAir()&&breaks.equals(List.of(
                    new Break(Vec3.atCenterOf(placed),GameEvent.Context.of(cracked),Blocks.AIR.defaultBlockState()))),
                    "Expected one vanilla break to air, got "+breaks);
            breaks.clear();

            level.setBlockAndUpdate(natural,cracked);
            test.assertTrue(SeasonalIceService.frozenSource(level,natural)&&breaks.isEmpty(),"Lost source before step");
            Blocks.BRITTLE_ICE.stepOn(level,natural,level.getBlockState(natural),player);
            test.assertTrue(level.getBlockState(natural).is(Blocks.WATER)&&level.getFluidState(natural).isSource()
                    &&!SeasonalIceService.frozenSource(level,natural),"Break did not retire and restore the source");
            test.assertTrue(breaks.equals(List.of(
                    new Break(Vec3.atCenterOf(natural),GameEvent.Context.of(cracked),Blocks.WATER.defaultBlockState()))),
                    "Expected one seasonal BLOCK_DESTROY after water restoration, got "+breaks);
        } finally {
            registry.unregister(listener);
        }
        test.succeed();
    }
}
