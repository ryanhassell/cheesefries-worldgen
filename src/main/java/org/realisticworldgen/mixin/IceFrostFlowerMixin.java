package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FrostFlowerBlock;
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
}
