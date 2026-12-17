package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.FireChargeItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.context.UseOnContext;
import org.realisticworldgen.fabric.GasSnuff;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** VO-8: in a volcanic CO2 pool the flint and steel and the fire charge cannot light a candle or campfire or set a fire
 *  ({@link GasSnuff}). The use is cancelled before it acts, so nothing is lit, nothing is placed and the item is not worn. */
@Mixin({FlintAndSteelItem.class,FireChargeItem.class})
public abstract class FireStarterGasSnuffMixin {
    @Inject(method="useOn",at=@At("HEAD"),cancellable=true)
    private void rwg$gasSnuffIgnition(UseOnContext context,CallbackInfoReturnable<InteractionResult> result) {
        if(context.getLevel() instanceof ServerLevel level
                &&GasSnuff.ignitionBlocked(level,context.getClickedPos(),context.getClickedPos().relative(context.getClickedFace())))
            result.setReturnValue(InteractionResult.CONSUME);
    }
}
