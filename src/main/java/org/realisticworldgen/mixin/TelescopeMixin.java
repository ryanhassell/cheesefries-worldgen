package org.realisticworldgen.mixin;

import net.minecraft.world.entity.player.Player;
import org.realisticworldgen.fabric.CartographyContent;
import org.realisticworldgen.fabric.CartographyContent.TelescopeItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
abstract class TelescopeMixin {
    // Vanilla checks identity with Items.SPYGLASS, even for a SpyglassItem subclass.
    @Inject(method="isScoping",at=@At("RETURN"),cancellable=true)
    private void telescopeScope(CallbackInfoReturnable<Boolean> ci) {
        Player player=(Player)(Object)this;
        if(!ci.getReturnValueZ()&&(CartographyContent.onStand.test(player)
                || player.isUsingItem() && player.getUseItem().getItem() instanceof TelescopeItem))
            ci.setReturnValue(true);
    }
}
