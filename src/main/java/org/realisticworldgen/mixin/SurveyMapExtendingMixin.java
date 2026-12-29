package org.realisticworldgen.mixin;

import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.MapExtendingRecipe;
import net.minecraft.world.level.Level;
import org.realisticworldgen.fabric.AtlasProspects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The eight-paper crafting recipe must protect the same surveys as the cartography table. */
@Mixin(MapExtendingRecipe.class)
abstract class SurveyMapExtendingMixin {
    @Inject(method="matches(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/world/level/Level;)Z",
            at=@At("HEAD"),cancellable=true)
    private void cheesefries$keepSurveyScale(CraftingInput input,Level level,CallbackInfoReturnable<Boolean> result) {
        if(input.width()==3&&input.height()==3&&AtlasProspects.isSurveyChart(input.getItem(4),level))
            result.setReturnValue(false);
    }
}
