package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.AtlasProspects;
import org.realisticworldgen.fabric.FieldTransfers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Keep the original chart available for Check X. Vanilla still takes the blank or earlier Atlas. */
@Mixin(targets="net.minecraft.world.inventory.CartographyTableMenu$5")
abstract class AtlasChartReturnMixin implements FieldTransfers.SurveyChange {
    @Unique private ItemStack cheesefries$surveyChange;

    @Override public boolean cheesefries$hasSurveyChange(ItemStack stack) {
        return stack == cheesefries$surveyChange;
    }

    @WrapOperation(method="onTake",at=@At(value="INVOKE",ordinal=0,
            target="Lnet/minecraft/world/inventory/Slot;remove(I)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack cheesefries$keepChart(Slot map,int count,Operation<ItemStack> remove) {
        var payment = map.container.getItem(CartographyTableMenu.ADDITIONAL_SLOT);
        cheesefries$surveyChange = null;
        if (AtlasProspects.isAtlas(payment)) return ItemStack.EMPTY;
        var spent = remove.call(map, count);
        // Vanilla next splits the payment in place. Protect only that same remainder, never a replacement.
        if (FieldTransfers.SurveyChange.track(spent, payment)) cheesefries$surveyChange = payment;
        return spent;
    }
}
