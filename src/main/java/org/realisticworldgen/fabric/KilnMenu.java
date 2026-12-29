package org.realisticworldgen.fabric;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Separate input and fuel filters on both sides. The ordinary recipe book also offers meals and ores. */
public final class KilnMenu extends AbstractContainerMenu {
    private final Container kiln;
    private final ContainerData progress;

    public KilnMenu(int id,Inventory inventory) {
        this(id,inventory,new SimpleContainer(3),new SimpleContainerData(4));
    }

    KilnMenu(int id,Inventory inventory,Container kiln,ContainerData progress) {
        super(Workshop.FIRING,id);
        this.kiln=kiln;
        this.progress=progress;
        addSlot(new Slot(kiln,0,56,17,Slot.Section.INPUT) {
            @Override public boolean mayPlace(ItemStack stack) {return Kiln.accepts(stack);}
        });
        addSlot(new Slot(kiln,1,56,53,Slot.Section.FUEL) {
            @Override public boolean mayPlace(ItemStack stack) {
                return stack.has(DataComponents.COOKING_FUEL)||stack.is(Items.BUCKET);
            }
            @Override public int getMaxStackSize(ItemStack stack) {return stack.is(Items.BUCKET)?1:super.getMaxStackSize(stack);}
        });
        addSlot(new FurnaceResultSlot(inventory.player,kiln,2,116,35));
        addStandardInventorySlots(inventory,8,84);
        addDataSlots(progress);
    }

    public int pixels(int meter,int width) {
        int total=progress.get(meter+1);
        return total<=0?0:Math.clamp((int)Math.ceil((double)progress.get(meter)*width/total),0,width);
    }

    @Override public boolean stillValid(Player player) {return kiln.stillValid(player);}

    @Override public void clicked(int index,int button,ContainerInput action,Player player) {
        if(index==1&&action==ContainerInput.SWAP&&player.hasInfiniteMaterials()
                &&(Inventory.isHotbarSlot(button)||button==Inventory.SLOT_OFFHAND)) {
            var bag=player.getInventory();
            var held=bag.getItem(button);
            // A stacked bucket swap leaves the hand occupied. Inventory.add silently
            // discards any remaining fuel for Creative players, even in a shared kiln.
            if(held.is(Items.BUCKET)&&held.getCount()>1&&!canReturnFuel(bag,button,kiln.getItem(1)))return;
        }
        super.clicked(index,button,action,player);
    }

    private static boolean canReturnFuel(Inventory bag,int source,ItemStack fuel) {
        if(fuel.isEmpty()||bag.getFreeSlot()>=0)return true;
        if(!fuel.isStackable())return false;
        int left=fuel.getCount();
        // Inventory.add merges into the main inventory and a matching offhand stack.
        for(int i=0;i<=Inventory.INVENTORY_SIZE;i++) {
            int slot=i==Inventory.INVENTORY_SIZE?Inventory.SLOT_OFFHAND:i;
            var stack=bag.getItem(slot);
            if(!ItemStack.isSameItemSameComponents(stack,fuel))continue;
            int count=stack.getCount()-(slot==source?1:0);
            left-=Math.max(0,bag.getMaxStackSize(stack)-count);
            if(left<=0)return true;
        }
        return false;
    }

    @Override public ItemStack quickMoveStack(Player player,int index) {
        if(index<0||index>=slots.size()||!stillValid(player))return ItemStack.EMPTY;
        Slot slot=getSlot(index);
        if(!slot.hasItem()||!slot.mayPickup(player))return ItemStack.EMPTY;
        var stack=slot.getItem();
        var before=stack.copy();
        if(index<3) {
            if(!moveItemStackTo(stack,3,39,true))return ItemStack.EMPTY;
            if(index==2)slot.onQuickCraft(stack,before);
        } else if(Kiln.accepts(stack)) {
            if(!moveItemStackTo(stack,0,1,false))return ItemStack.EMPTY;
        } else if(getSlot(1).mayPlace(stack)) {
            if(!moveItemStackTo(stack,1,2,false))return ItemStack.EMPTY;
        } else if(!moveItemStackTo(stack,index<30?30:3,index<30?39:30,false))return ItemStack.EMPTY;
        if(stack.isEmpty())slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player,stack);
        return before;
    }
}
