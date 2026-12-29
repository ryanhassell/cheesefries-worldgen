package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.searchtree.SearchTree;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import org.realisticworldgen.client.CraftingPreview;
import org.realisticworldgen.client.SampleDisplay;
import org.realisticworldgen.fabric.SampleKnowledge;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RecipeToast.class)
abstract class SampleRecipeToastMixin {
    // Vanilla resolves the workstation first, then the unlocked result. Keep the station and the unlock.
    @ModifyExpressionValue(method = "addOrUpdate", require = 1, allow = 1, at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/world/item/crafting/display/SlotDisplay;resolveForFirstStack(Lnet/minecraft/util/context/ContextMap;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack realistic_worldgen$unlockIcon(ItemStack result, ToastManager manager, RecipeDisplay display) {
        return CraftingPreview.unlockIcon(display, result, SampleDisplay::hidden);
    }
}

@Mixin(RecipeBookComponent.class)
abstract class SampleRecipeMixin {
    @Shadow private EditBox searchBox;
    @Shadow public abstract void recipesUpdated();
    @Unique private Set<String> realistic_worldgen$searched;

    // Taking a result onto the cursor can leave the inventory counter unchanged.
    // The attachment can arrive after the click rebuilt this page. Recheck once on a changed snapshot.
    @Inject(method = "tick", at = @At("TAIL"))
    private void realistic_worldgen$refreshSearch(CallbackInfo ci) {
        if (realistic_worldgen$searched != null && !searchBox.getValue().isEmpty()
                && !realistic_worldgen$searched.equals(SampleKnowledge.known(Minecraft.getInstance().player)))
            recipesUpdated();
    }

    // Vanilla indexes result IDs as well as text. Recheck only matching groups with a hidden result.
    @WrapOperation(method = "updateCollections", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/searchtree/SearchTree;search(Ljava/lang/String;)Ljava/util/List;"))
    private List<RecipeCollection> realistic_worldgen$recipeSearch(SearchTree<RecipeCollection> tree, String query,
                                                                  Operation<List<RecipeCollection>> original) {
        var found = original.call(tree, query);
        var client = Minecraft.getInstance();
        var level = client.level;
        realistic_worldgen$searched = level == null || found.isEmpty() ? null : SampleKnowledge.known(client.player);
        if (level == null || found.isEmpty()) return found;
        var shown = new ArrayList<RecipeCollection>(found.size());
        var slots = SlotDisplayContext.fromLevel(level);
        var context = Item.TooltipContext.of(level);
        for (var group : found)
            if (CraftingPreview.matches(group, query, slots, context, SampleDisplay::hidden)) shown.add(group);
        return shown;
    }

    @Unique private RecipeDisplay realistic_worldgen$ghost;

    @Inject(method = "fillGhostRecipe(Lnet/minecraft/world/item/crafting/display/RecipeDisplay;)V", at = @At("HEAD"))
    private void realistic_worldgen$rememberGhost(RecipeDisplay display, CallbackInfo ci) {
        realistic_worldgen$ghost = display;
    }

    // Cleared ghosts return null. Leave every ingredient's own sample tooltip intact.
    @Inject(method = "getGhostSlotTooltip", at = @At("RETURN"), cancellable = true)
    private void realistic_worldgen$ghostResult(Slot slot, CallbackInfoReturnable<Tooltip> cir) {
        if (cir.getReturnValue() != null && (slot instanceof ResultSlot || slot instanceof FurnaceResultSlot)
                && realistic_worldgen$ghost != null
                && CraftingPreview.reveals(realistic_worldgen$ghost, SampleDisplay::hidden))
            cir.setReturnValue(Tooltip.create(CraftingPreview.label()));
    }
}

@Mixin(RecipeButton.class)
abstract class SampleRecipeButtonMixin {
    @Shadow public abstract RecipeDisplayId getCurrentRecipe();
    @Shadow public abstract ItemStack getDisplayStack();

    @WrapOperation(method = "createTooltip", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;"))
    private List<Component> realistic_worldgen$recipeTooltip(Minecraft client, ItemStack stack,
                                                             Operation<List<Component>> original) {
        return CraftingPreview.reveals(getCurrentRecipe()) ? List.of(CraftingPreview.label()) : original.call(client, stack);
    }

    @Inject(method = "createNarrationMessage", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$recipeName(CallbackInfoReturnable<MutableComponent> cir) {
        if (!getDisplayStack().isEmpty() && CraftingPreview.reveals(getCurrentRecipe()))
            cir.setReturnValue(Component.translatable("narration.recipe", CraftingPreview.label()));
    }
}

@Mixin(targets = "net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent$OverlayRecipeButton")
abstract class SampleRecipeOverlayMixin {
    @Shadow @Final private RecipeDisplayId recipe;

    @Inject(method = "createNarrationMessage", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$overlayName(CallbackInfoReturnable<MutableComponent> cir) {
        if (CraftingPreview.reveals(recipe))
            cir.setReturnValue(Component.translatable("narration.recipe", CraftingPreview.label()));
    }
}
