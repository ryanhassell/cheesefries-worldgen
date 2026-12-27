package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.ItemDisplayWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.inventory.StonecutterScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientBundleTooltip;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.ItemFrameRenderer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TooltipDisplay;
import org.realisticworldgen.client.CraftingPreview;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Only wrap display reads. In particular leave Hud.tick's comparisons of the real old/new names intact. */
@Mixin(value = {Hud.class, ItemDisplayWidget.class, RecipeButton.class, ItemFrameRenderer.class, StonecutterScreen.class},
        targets = {"net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent$OverlayRecipeButton",
                   "net.minecraft.client.gui.screens.dialog.body.DialogBodyHandlers$ItemHandler"})
abstract class SampleNameMixin {
    @WrapOperation(method = {"extractSelectedItemName", "updateWidgetNarration", "createNarrationMessage",
            "getNameTag(Lnet/minecraft/world/entity/decoration/ItemFrame;)Lnet/minecraft/network/chat/Component;",
            "initButtons", "createControls"}, require = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getHoverName()Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$displaySample(ItemStack stack, Operation<Component> original) {
        return SampleDisplay.hidden(stack) ? SampleDisplay.label() : original.call(stack);
    }
}

@Mixin(SlotWidget.class)
abstract class SampleSlotMixin {
    @WrapOperation(method = {"updateTooltip", "updateTooltipNarration"}, require = 2, allow = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/inventory/SlotWidget$TooltipProvider;forSlot(Lnet/minecraft/world/inventory/Slot;)Lnet/minecraft/client/gui/components/Tooltip;"))
    private Tooltip realistic_worldgen$tableTooltip(SlotWidget.TooltipProvider provider, Slot slot, Operation<Tooltip> original) {
        if (slot instanceof ResultSlot result && CraftingPreview.hidden(result, slot.getItem())) {
            // A directly hidden output (gold flakes -> nugget) has its own two-line guidance.
            if (SampleDisplay.hidden(slot.getItem())) return original.call(provider, slot);
            if (slot.getItem().getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT).hideTooltip()) return null;
            return Tooltip.create(CraftingPreview.label());
        }
        return original.call(provider, slot);
    }

    // Includes the focused result and the separate prompt when holding a bundle.
    @WrapOperation(method = {"createNarrationContents", "createNarrationUsage"}, require = 2, allow = 2,
            at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/components/inventory/SlotWidget;getItemNarration(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$tableNarration(ItemStack stack, Operation<Component> original) {
        if (((SlotWidget)(Object)this).slot() instanceof ResultSlot result && CraftingPreview.hidden(result, stack))
            return stack.getCount() == 1 ? CraftingPreview.label()
                    : Component.translatable("narration.count_and_item", stack.getCount(), CraftingPreview.label());
        return original.call(stack);
    }

    @WrapOperation(method = "getItemNarration", require = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getHoverName()Lnet/minecraft/network/chat/Component;"))
    private static Component realistic_worldgen$slotSample(ItemStack stack, Operation<Component> original) {
        return SampleDisplay.hidden(stack) ? SampleDisplay.label() : original.call(stack);
    }

    @WrapOperation(method = "createNarrationUsage", require = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getHoverName()Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$carriedSample(ItemStack stack, Operation<Component> original) {
        return SampleDisplay.hidden(stack) ? SampleDisplay.label() : original.call(stack);
    }
}

@Mixin(ClientBundleTooltip.class)
abstract class SampleBundleMixin {
    @WrapOperation(method = "extractSelectedItemTooltip", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getStyledHoverName()Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$bundledSample(ItemStack stack, Operation<Component> original) {
        return SampleDisplay.hidden(stack) ? SampleDisplay.label() : original.call(stack);
    }
}

@Mixin(EntityRenderer.class)
abstract class SampleDropMixin {
    // ItemEntity.getName delegates to getItemName. Only intercept the rendered tag, never the entity's actual name.
    @WrapOperation(method = "getNameTag", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;getDisplayName()Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$droppedSample(Entity entity, Operation<Component> original) {
        return entity instanceof ItemEntity drop && SampleDisplay.hidden(drop.getItem())
                ? SampleDisplay.label() : original.call(entity);
    }
}
