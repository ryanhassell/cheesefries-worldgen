package org.realisticworldgen.mixin;

import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import org.realisticworldgen.fabric.SampleCatalog;
import org.realisticworldgen.fabric.SampleKnowledge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ExperimentCraftMixin {
    // Crafting and smithing pass the committed ingredients. Furnaces replay a
    // historical recipe list with *current* contents here, so reject all cooking.
    @Inject(method = "triggerRecipeCrafted(Lnet/minecraft/world/item/crafting/RecipeHolder;Ljava/util/List;)V",
            at = @At("RETURN"), require = 1, allow = 1)
    private void realisticWorldgen$crafted(RecipeHolder<?> recipe, List<ItemStack> ingredients, CallbackInfo ci) {
        var type = recipe.value().getType();
        if (type != RecipeType.CRAFTING && type != RecipeType.SMITHING) return;
        for (ItemStack ingredient : ingredients) {
            String key = SampleCatalog.key(ingredient);
            if (key != null) SampleKnowledge.learn((ServerPlayer)(Object)this, key);
        }
    }
}
