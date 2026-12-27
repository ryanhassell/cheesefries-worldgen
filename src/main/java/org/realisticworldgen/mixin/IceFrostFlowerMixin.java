package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FrostFlowerBlock;
import org.realisticworldgen.fabric.SeasonalIceService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R482. Frost flowers start on fresh ice on a cold, clear night ({@link FrostFlowerBlock#tryForm}), from the random tick
 *  vanilla already gives ice to melt it by a lamp. The clock, the weather and one roll are asked before any block is read. */
@Mixin(IceBlock.class)
public abstract class IceFrostFlowerMixin {
    @Inject(method="randomTick",at=@At("HEAD"))
    private void realisticWorldgen$frostFlowers(BlockState state,ServerLevel level,BlockPos pos,RandomSource random,CallbackInfo info) {
        FrostFlowerBlock.tryForm(state,level,pos,random);
    }

    // Only vanilla decides whether a harvest may melt. Leave any intervening replacement in place.
    @ModifyExpressionValue(method="playerDestroy",require=1,allow=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/IceBlock;meltsInto()Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState rwg$weatherMelt(BlockState vanilla,@Local(argsOnly=true) ServerLevel level,
                                      @Local(argsOnly=true) ServerPlayer player,@Local(argsOnly=true) BlockPos pos,
                                      @Local(argsOnly=true) BlockState mined) {
        if(!vanilla.is(Blocks.AIR)||!mined.is(Blocks.BRITTLE_ICE)
                ||!SeasonalIceService.Harvest.active(level,player,pos))return vanilla;
        var now=level.getBlockState(pos);
        return now.is(Blocks.AIR)?Blocks.WATER.defaultBlockState():now;
    }
}
