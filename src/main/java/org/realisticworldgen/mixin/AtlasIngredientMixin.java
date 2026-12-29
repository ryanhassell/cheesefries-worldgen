package org.realisticworldgen.mixin;

import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.AtlasProspects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Additional ingredient slot in the vanilla cartography table. */
@Mixin(targets="net.minecraft.world.inventory.CartographyTableMenu$4")
abstract class AtlasIngredientMixin {
    @Inject(method="mayPlace",at=@At("HEAD"),cancellable=true)
    private void cheesefries$acceptAtlas(ItemStack stack,CallbackInfoReturnable<Boolean> result) {
        if(AtlasProspects.isAtlas(stack))result.setReturnValue(true);
    }
}
