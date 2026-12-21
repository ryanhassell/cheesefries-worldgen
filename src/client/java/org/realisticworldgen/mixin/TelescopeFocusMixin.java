package org.realisticworldgen.mixin;

import net.minecraft.client.player.AbstractClientPlayer;
import org.realisticworldgen.fabric.CartographyContent;
import org.realisticworldgen.fabric.CartographyContent.TelescopeItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractClientPlayer.class)
abstract class TelescopeFocusMixin {
    @Inject(method="getFieldOfViewModifier",at=@At("RETURN"),cancellable=true)
    private void telescopeFocus(boolean firstPerson,float effectScale,CallbackInfoReturnable<Float> ci) {
        var player=(AbstractClientPlayer)(Object)this;
        if(firstPerson&&(CartographyContent.onStand.test(player)
                || player.isUsingItem() && player.getUseItem().getItem() instanceof TelescopeItem))
            ci.setReturnValue(player.isShiftKeyDown()?.05f:.125f);
    }
}
