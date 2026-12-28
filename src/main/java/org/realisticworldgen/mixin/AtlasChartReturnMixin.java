package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.AtlasProspects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keep the original chart available for Check X. Vanilla still takes the blank or earlier Atlas. */
@Mixin(targets="net.minecraft.world.inventory.CartographyTableMenu$5")
abstract class AtlasChartReturnMixin {
    @WrapOperation(method="onTake",at=@At(value="INVOKE",ordinal=0,
            target="Lnet/minecraft/world/inventory/Slot;remove(I)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack cheesefries$keepChart(Slot map,int count,Operation<ItemStack> remove) {
        if(AtlasProspects.isAtlas(map.container.getItem(CartographyTableMenu.ADDITIONAL_SLOT)))return ItemStack.EMPTY;
        return remove.call(map,count);
    }
}
