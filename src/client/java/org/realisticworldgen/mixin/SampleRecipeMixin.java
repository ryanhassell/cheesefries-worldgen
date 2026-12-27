package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.searchtree.SearchTree;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RecipeBookComponent.class)
abstract class SampleRecipeMixin {
    // Vanilla indexes result IDs as well as text. Recheck only matching groups with a hidden result.
    @WrapOperation(method = "updateCollections", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/searchtree/SearchTree;search(Ljava/lang/String;)Ljava/util/List;"))
    private List<RecipeCollection> realistic_worldgen$recipeSearch(SearchTree<RecipeCollection> tree, String query,
                                                                  Operation<List<RecipeCollection>> original) {
        var found = original.call(tree, query);
        var level = Minecraft.getInstance().level;
        if (level == null || found.isEmpty()) return found;
        var shown = new ArrayList<RecipeCollection>(found.size());
        for (var group : found) {
            boolean matches = true;
            for (var entry : group.getRecipes()) {
                var result = entry.display().result();
                if (result instanceof SlotDisplay.ItemStackSlotDisplay item
                        && item.stack().item().unwrapKey().map(k -> k.identifier().getNamespace().equals("realistic_worldgen")).orElse(false)
                        && SampleDisplay.hidden(item.stack().create())) {
                    var context = SlotDisplayContext.fromLevel(level);
                    var stacks = group.getRecipes().stream().flatMap(e -> e.resultItems(context).stream()).toList();
                    matches = SampleDisplay.matches(stacks, query, Item.TooltipContext.of(level),
                            SampleDisplay::hidden);
                    break;
                }
            }
            if (matches) shown.add(group);
        }
        return shown;
    }
}
