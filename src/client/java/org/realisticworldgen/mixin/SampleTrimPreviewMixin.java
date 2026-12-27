package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Only the material line in the local smithing result. Keep the pattern and all other armor details. */
@Mixin(ArmorTrim.class)
abstract class SampleTrimPreviewMixin {
    @ModifyExpressionValue(method = "addToTooltip", require = 1, allow = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/equipment/trim/TrimMaterial;description()Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$trimPreview(Component description, Item.TooltipContext context,
                                                       Consumer<Component> lines, TooltipFlag flag,
                                                       DataComponentGetter source) {
        var client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.player == null
                || !(client.gui.screen() instanceof SmithingScreen screen)
                || client.player.containerMenu != screen.getMenu()) return description;
        var menu = screen.getMenu();
        return SampleDisplay.hiddenTrimPreview((ArmorTrim)(Object)this, source,
                menu.getSlot(SmithingMenu.RESULT_SLOT).getItem(), menu.getSlot(SmithingMenu.BASE_SLOT).getItem(),
                menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).getItem(), SampleDisplay::hidden)
                ? SampleDisplay.label() : description;
    }
}
