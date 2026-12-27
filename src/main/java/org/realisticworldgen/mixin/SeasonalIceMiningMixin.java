package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.SeasonalIceService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Mining bypasses BrittleIceBlock.melt. Keep ownership only for this particular break. */
@Mixin(ServerPlayerGameMode.class)
abstract class SeasonalIceMiningMixin {
    @Shadow protected ServerLevel level;

    // removeBlock retires the marker before the successful harvest callback.
    @ModifyExpressionValue(method="destroyBlock",require=1,allow=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/Block;playerWillDestroy(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState rwg$beforeRemoval(BlockState state,BlockPos pos,@Share("winterSource") LocalBooleanRef source) {
        source.set(state.is(Blocks.BRITTLE_ICE)&&SeasonalIceService.frozenSource(level,pos));
        return state;
    }

    @WrapOperation(method="destroyBlock",require=1,allow=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/Block;playerDestroy(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/item/ItemStack;)V"))
    private void rwg$mineThinIce(Block block,ServerLevel world,ServerPlayer player,BlockPos pos,BlockState state,
                                 BlockEntity entity,ItemStack tool,Operation<Void> original,
                                 @Share("winterSource") LocalBooleanRef source) {
        if(source.get()&&block==Blocks.BRITTLE_ICE&&state.is(Blocks.BRITTLE_ICE)) {
            new SeasonalIceService.Harvest(world,player,pos.immutable()).run(
                    ()->original.call(block,world,player,pos,state,entity,tool));
        } else original.call(block,world,player,pos,state,entity,tool);
    }
}
