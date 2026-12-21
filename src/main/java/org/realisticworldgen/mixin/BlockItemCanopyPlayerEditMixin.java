package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.realisticworldgen.fabric.SeasonalCanopyProvenanceService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Successful placement relinquishes ownership even when it recreates the exact expected leaf state. */
@Mixin(BlockItem.class)
public abstract class BlockItemCanopyPlayerEditMixin {
    @Inject(method="place",at=@At("RETURN"))
    private void rwg$canopyPlayerPlacement(BlockPlaceContext context,CallbackInfoReturnable<InteractionResult> result) {
        if(result.getReturnValue().consumesAction()&&context.getLevel() instanceof ServerLevel level) {
            SeasonalCanopyProvenanceService.stagePlayerEdit(level,context.getClickedPos());
            org.realisticworldgen.fabric.MineralDiscoveries.placed(level,context.getClickedPos(),((BlockItem)(Object)this).getBlock());
        }
    }
}
