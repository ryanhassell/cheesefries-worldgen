package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.realisticworldgen.fabric.GasSnuff;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** VO-8: a flame placed in a volcanic CO2 pool goes out ({@link GasSnuff}). After a successful placement the block at the
 *  placement position is looked at; the tag test comes first, so every other block costs one set lookup. */
@Mixin(BlockItem.class)
public abstract class BlockItemGasSnuffMixin {
    @Inject(method="place",at=@At("RETURN"))
    private void rwg$gasSnuffPlacement(BlockPlaceContext context,CallbackInfoReturnable<InteractionResult> result) {
        if(result.getReturnValue().consumesAction()&&context.getLevel() instanceof ServerLevel level)
            GasSnuff.placed(level,context.getClickedPos(),context.getPlayer());
    }
}
