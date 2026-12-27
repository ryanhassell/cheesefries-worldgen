package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.realisticworldgen.fabric.SampleBatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the player taking slot 2 gets credit. The separate slag tray and XP ledger are not evidence. */
@Mixin(FurnaceResultSlot.class)
abstract class FurnaceSampleMixin {
    @Unique private ItemStack realisticWorldgen$origin;
    @Unique private ItemStack realisticWorldgen$delivery;
    @Unique private int realisticWorldgen$moved;

    // Slot.remove splits the stack in place, including the final unit. Slot.tryRemove
    // can then replace the empty shell with EMPTY before invoking onTake.
    @Inject(method = "remove(I)Lnet/minecraft/world/item/ItemStack;", at = @At("RETURN"), require = 1, allow = 1)
    private void realisticWorldgen$split(int count, CallbackInfoReturnable<ItemStack> result) {
        realisticWorldgen$origin = ((Slot)(Object)this).getItem();
        realisticWorldgen$delivery = result.getReturnValue();
        realisticWorldgen$moved = realisticWorldgen$delivery.getCount();
    }

    // A successful shift-click passes the original output (possibly at count zero)
    // to onTake. The positive transfer count is only available here.
    @Inject(method = "onQuickCraft(Lnet/minecraft/world/item/ItemStack;I)V", at = @At("RETURN"), require = 1, allow = 1)
    private void realisticWorldgen$quick(ItemStack before, int count, CallbackInfo ci) {
        realisticWorldgen$origin = realisticWorldgen$delivery = ((Slot)(Object)this).getItem();
        realisticWorldgen$moved = count;
    }

    @Inject(method = "onTake(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("RETURN"), require = 1, allow = 1)
    private void realisticWorldgen$collect(Player player, ItemStack taken, CallbackInfo ci) {
        ItemStack origin = realisticWorldgen$origin;
        int moved = taken == realisticWorldgen$delivery ? realisticWorldgen$moved : 0;
        realisticWorldgen$origin = realisticWorldgen$delivery = null;
        realisticWorldgen$moved = 0;
        Slot slot = (Slot)(Object)this;
        if (!(player instanceof ServerPlayer server) || slot.getContainerSlot() != 2
                || !(slot.container instanceof AbstractFurnaceBlockEntity furnace) || furnace.isRemoved()
                || !(furnace instanceof SampleBatch.Source source)) return;
        var batch = source.realisticWorldgen$batch();
        boolean emptied = slot.getItem().isEmpty();
        // A number-key swap moves the original object directly into an empty hotbar slot.
        if (emptied && !taken.isEmpty() && batch.owns(taken)) batch.collect(server, taken, taken.getCount(), true);
        else if (emptied || slot.getItem() == origin) batch.collect(server, origin, moved, emptied);
    }
}
