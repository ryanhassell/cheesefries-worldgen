package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AnvilScreen.class)
abstract class SampleAnvilMixin {
    @Unique private boolean realistic_worldgen$fillingSample;
    @Shadow private void onNameChanged(String value) { throw new AssertionError(); }

    // A new input must still reset the menu's previous rename. Let vanilla process the real
    // value, but never put that name in the editable field or submit the display-only blank.
    @WrapOperation(method = "slotChanged", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/EditBox;setValue(Ljava/lang/String;)V"))
    private void realistic_worldgen$prefill(EditBox field, String value, Operation<Void> original,
                                             AbstractContainerMenu menu, int index, ItemStack stack) {
        if (!SampleDisplay.hidden(stack)) {
            original.call(field, value);
            return;
        }
        realistic_worldgen$displayOnly(field, "", original);
        onNameChanged(value);
    }

    // The responder is installed before the initial empty value, and resize copies the field again.
    @WrapOperation(method = {"subInit", "resize"}, require = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/EditBox;setValue(Ljava/lang/String;)V"))
    private void realistic_worldgen$restore(EditBox field, String value, Operation<Void> original) {
        var input = ((AnvilScreen)(Object)this).getMenu().getSlot(0).getItem();
        if (SampleDisplay.hidden(input)) realistic_worldgen$displayOnly(field, value, original);
        else original.call(field, value);
    }

    @Unique private void realistic_worldgen$displayOnly(EditBox field, String text, Operation<Void> original) {
        realistic_worldgen$fillingSample = true;
        try {
            original.call(field, text);
        } finally {
            realistic_worldgen$fillingSample = false;
        }
    }

    @Inject(method = "onNameChanged", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$skipAutomaticRename(String value, CallbackInfo ci) {
        if (realistic_worldgen$fillingSample) ci.cancel();
    }
}
