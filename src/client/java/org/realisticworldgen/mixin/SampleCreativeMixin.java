package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.List;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(CreativeModeInventoryScreen.class)
abstract class SampleCreativeMixin {
    @Shadow private EditBox searchBox;
    @Shadow private static CreativeModeTab selectedTab;

    // Creative search adds matching raw tag IDs and tab names AFTER getTooltipLines.
    @ModifyArg(method = "lambda$new$4", index = 0, require = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/Tooltip;createForItem(Ljava/util/List;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/client/gui/components/Tooltip;"))
    private List<Component> realistic_worldgen$noSampleTags(List<Component> rows, ItemStack stack) {
        return !rows.isEmpty() && SampleDisplay.hidden(stack) ? SampleDisplay.unidentifiedLines() : rows;
    }

    @ModifyExpressionValue(method = "refreshSearchResults", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/searchtree/SearchTree;search(Ljava/lang/String;)Ljava/util/List;"))
    private List<ItemStack> realistic_worldgen$sampleSearch(List<ItemStack> found) {
        return SampleDisplay.search(found, selectedTab.getDisplayItems(), searchBox.getValue(), SampleDisplay::hidden);
    }
}
