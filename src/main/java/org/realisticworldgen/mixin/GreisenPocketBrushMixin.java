package org.realisticworldgen.mixin;

import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import org.realisticworldgen.fabric.GreisenPocketBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BrushableBlockEntity.class)
abstract class GreisenPocketBrushMixin {
    @Shadow private Direction hitDirection;

    // Vanilla ejects through the first stroke's face, even after another player takes over.
    @Inject(method="brush",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/entity/BrushableBlockEntity;brushingCompleted(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;)V"),require=1,allow=1)
    private void realisticWorldgen$avoidLava(long time,ServerLevel level,LivingEntity player,Direction face,
            ItemStack brush,CallbackInfoReturnable<Boolean> result) {
        if(hitDirection==null||face==null||hitDirection==face) return;
        var pocket=(BrushableBlockEntity)(Object)this;
        if(!(pocket.getBlockState().getBlock() instanceof GreisenPocketBlock)) return;
        var first=pocket.getBlockPos().relative(hitDirection);
        var last=pocket.getBlockPos().relative(face);
        if(level.isLoaded(first)&&level.isLoaded(last)
                &&level.getBlockState(first).is(Blocks.LAVA)&&level.getBlockState(last).isAir()) {
            hitDirection=face;
        }
    }
}
