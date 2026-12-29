package org.realisticworldgen.mixin;

import net.minecraft.world.Container;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.fabric.AtlasProspects;
import org.realisticworldgen.fabric.FieldTransfers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Additional ingredient slot in the vanilla cartography table. */
@Mixin(targets="net.minecraft.world.inventory.CartographyTableMenu$4")
abstract class AtlasIngredientMixin extends Slot implements FieldTransfers.SurveyPickup {
    @Unique private ItemStack cheesefries$source;
    @Unique private ItemStack cheesefries$pickup;

    private AtlasIngredientMixin(Container container, int slot, int x, int y, Slot.Section section) {
        super(container, slot, x, y, section);
    }

    // Even taking the entire remainder splits off a new stack. Keep both identities
    // local to this slot so a different stack of identical supplies cannot qualify.
    @Override public ItemStack remove(int count) {
        var source = getItem();
        var taken = super.remove(count);
        boolean emptied = source.isEmpty() && (taken.is(Items.MAP) || taken.is(Items.GLASS_PANE));
        cheesefries$source = emptied ? source : null;
        cheesefries$pickup = emptied ? taken : null;
        return taken;
    }

    @Override public boolean cheesefries$carryingChange(FieldTransfers.SurveyChange sale, ItemStack cursor) {
        return cursor == cheesefries$pickup && sale.cheesefries$hasSurveyChange(cheesefries$source);
    }

    @Inject(method="mayPlace",at=@At("HEAD"),cancellable=true)
    private void cheesefries$acceptAtlas(ItemStack stack,CallbackInfoReturnable<Boolean> result) {
        if(AtlasProspects.isAtlas(stack))result.setReturnValue(true);
    }
}
