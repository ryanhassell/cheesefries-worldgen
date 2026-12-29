package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Objects;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.fabric.AtlasProspects;
import org.realisticworldgen.fabric.FieldTransfers;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CartographyTableMenu.class)
abstract class AtlasCartographyMixin extends AbstractContainerMenu implements FieldTransfers.SurveyPickup {
    @Shadow @Final private ContainerLevelAccess access;
    @Shadow @Final private ResultContainer resultContainer;

    @Unique private ItemStack cheesefries$payment;
    @Unique private ItemStack cheesefries$pickup;
    @Unique private ItemStack cheesefries$returned;

    protected AtlasCartographyMixin(MenuType<?> type, int id) { super(type, id); }

    // Vanilla splits on pickup and return. Completing a drag also copies the
    // cursor remainder, even when all destinations are in the player's bag.
    @Override public void clicked(int index, int button, ContainerInput action, Player player) {
        boolean spread = action == ContainerInput.QUICK_CRAFT && getQuickcraftHeader(button) == 2
                && getQuickcraftType(button) < 2;
        if ((spread || action == ContainerInput.PICKUP && index == CartographyTableMenu.ADDITIONAL_SLOT)
                && getSlot(CartographyTableMenu.RESULT_SLOT) instanceof FieldTransfers.SurveyChange sale) {
            var slot = getSlot(CartographyTableMenu.ADDITIONAL_SLOT);
            var tray = slot.getItem();
            if (!tray.isEmpty() && tray != cheesefries$payment && sale.cheesefries$hasSurveyChange(tray)) {
                cheesefries$payment = tray;
                cheesefries$pickup = null;
                cheesefries$returned = null;
            }
            if (cheesefries$payment != null && sale.cheesefries$hasSurveyChange(cheesefries$payment)) {
                var cursor = getCarried();
                boolean paidTray = !tray.isEmpty() && (tray == cheesefries$payment || tray == cheesefries$returned);
                boolean paidCursor = !cursor.isEmpty() && cursor == cheesefries$pickup;
                boolean taking = paidTray && cursor.isEmpty();
                int before = tray.getCount();
                super.clicked(index, button, action, player);
                if (taking || spread && paidCursor) cheesefries$pickup = getCarried();
                if ((paidCursor || spread && paidTray) && slot.getItem() != tray && slot.getItem().getCount() > before)
                    cheesefries$returned = slot.getItem();
                return;
            }
        }
        super.clicked(index, button, action, player);
    }

    @Override public boolean cheesefries$carryingChange(FieldTransfers.SurveyChange sale, ItemStack cursor) {
        var tray = getSlot(CartographyTableMenu.ADDITIONAL_SLOT).getItem();
        return cheesefries$payment != null && sale.cheesefries$hasSurveyChange(cheesefries$payment)
                && ((!cursor.isEmpty() && cursor == cheesefries$pickup)
                    || (!tray.isEmpty() && tray == cheesefries$returned));
    }

    // A partial merge still calls onTake and spends both maps. Check each pair
    // before vanilla moves anything, including repeated batches in one shift-click.
    @Inject(method="quickMoveStack",at=@At("HEAD"),cancellable=true)
    private void cheesefries$fitMapResult(Player player,int index,CallbackInfoReturnable<ItemStack> result) {
        if(index!=CartographyTableMenu.RESULT_SLOT)return;
        var table=(CartographyTableMenu)(Object)this;
        var pair=resultContainer.getItem(index);
        // Vanilla locks the preview before attempting the move. The new ID cannot
        // stack with any existing map, even another copy of this survey.
        if(pair.getCount()==1&&table.getSlot(CartographyTableMenu.ADDITIONAL_SLOT).getItem().is(Items.GLASS_PANE)
                &&AtlasProspects.pendingSurveyLock(pair)&&player.getInventory().getFreeSlot()<0) {
            result.setReturnValue(ItemStack.EMPTY);
            return;
        }
        if(pair.getCount()!=2||!pair.is(Items.FILLED_MAP)
                ||!table.getSlot(CartographyTableMenu.ADDITIONAL_SLOT).getItem().is(Items.MAP))return;

        int left=pair.getCount();
        int start=CartographyTableMenu.RESULT_SLOT+1;
        for(int i=start;i<start+Inventory.INVENTORY_SIZE;i++) {
            var slot=table.getSlot(i);
            var existing=slot.getItem();
            if(existing.isEmpty()) {
                if(slot.mayPlace(pair)&&slot.getMaxStackSize(pair)>=left)return;
            } else if(pair.isStackable()&&ItemStack.isSameItemSameComponents(pair,existing)) {
                left-=Math.max(0,slot.getMaxStackSize(pair)-existing.getCount());
                if(left<=0)return;
            }
        }
        result.setReturnValue(ItemStack.EMPTY);
    }

    // The first ingredient test routes paper to slot 1. Use the same shift-click route for an Atlas.
    @WrapOperation(method="quickMoveStack",at=@At(value="INVOKE",ordinal=0,
            target="Lnet/minecraft/world/item/ItemStack;is(Ljava/lang/Object;)Z"))
    private boolean cheesefries$routeAtlas(ItemStack stack,Object item,Operation<Boolean> test) {
        return test.call(stack,item)||AtlasProspects.isAtlas(stack);
    }

    // A direct swap can replace the chart without emptying either slot. If the
    // incoming map has no saved page, vanilla returns without clearing the old
    // result. Taking it would spend the new input on copies of the old chart.
    @Inject(method="setupResultSlot",at=@At("RETURN"))
    private void cheesefries$discardStaleMap(ItemStack map,ItemStack extra,ItemStack previous,CallbackInfo ci) {
        if(!previous.is(Items.FILLED_MAP)||resultContainer.getItem(CartographyTableMenu.RESULT_SLOT)!=previous
                ||Objects.equals(previous.get(DataComponents.MAP_ID),map.get(DataComponents.MAP_ID)))return;
        access.execute((level,pos)->{
            resultContainer.removeItemNoUpdate(CartographyTableMenu.RESULT_SLOT);
            ((CartographyTableMenu)(Object)this).broadcastChanges();
        });
    }

    @Inject(method="setupResultSlot",at=@At("HEAD"),cancellable=true)
    private void cheesefries$copyProspect(ItemStack map,ItemStack extra,ItemStack previous,CallbackInfo ci) {
        boolean book=AtlasProspects.isAtlas(extra);
        // Also clear an existing copy preview when a blank map is swapped directly for paper.
        if(!book&&(!extra.is(Items.PAPER)
                ||!access.evaluate((level,pos)->AtlasProspects.isSurveyChart(map,level),false)))return;
        ci.cancel();
        // The client has NULL access. Let the server supply the result just as for a normal map.
        access.execute((level,pos)->{
            var result=book?AtlasProspects.transcribe(map,extra,level):ItemStack.EMPTY;
            if(!ItemStack.matches(previous,result)) {
                resultContainer.setItem(CartographyTableMenu.RESULT_SLOT,result);
                ((CartographyTableMenu)(Object)this).broadcastChanges();
            }
        });
    }
}
