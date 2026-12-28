package org.realisticworldgen.fabric;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Single log in, one selected cut out. The only client request is a bounded shape index. */
public final class WoodcutterMenu extends AbstractContainerMenu {
    private final ContainerLevelAccess access;
    private final DataSlot choice=DataSlot.standalone();
    private final ResultContainer result=new ResultContainer();
    private final SimpleContainer input=new SimpleContainer(1) {
        @Override public void setChanged() {
            super.setChanged();
            WoodcutterMenu.this.slotsChanged(this);
        }
    };
    private Item material;
    private long lastSound=-1;

    public WoodcutterMenu(int id,Inventory inventory) {this(id,inventory,ContainerLevelAccess.NULL);}
    WoodcutterMenu(int id,Inventory inventory,ContainerLevelAccess access) {
        super(Workshop.CUTTING,id);
        this.access=access;
        choice.set(-1);
        addDataSlot(choice);
        addSlot(new Slot(input,0,20,33,Slot.Section.INPUT) {
            @Override public boolean mayPlace(ItemStack stack) {return !Workshop.cuts(stack).isEmpty();}
        });
        addSlot(new Slot(result,0,143,33,Slot.Section.RESULT) {
            @Override public boolean mayPlace(ItemStack stack) {return false;}
            @Override public boolean mayPickup(Player player) {
                return stillValid(player)&&!getItem().isEmpty()&&ItemStack.matches(getItem(),preview(selected()));
            }
            @Override public void onTake(Player player,ItemStack stack) {
                input.removeItem(0,1);
                access.execute((level,pos)->{
                    if(lastSound!=level.getGameTime()) {
                        level.playSound(null,pos,SoundEvents.UI_STONECUTTER_TAKE_RESULT,SoundSource.BLOCKS,1,1);
                        lastSound=level.getGameTime();
                    }
                });
                super.onTake(player,stack);
            }
        });
        addStandardInventorySlots(inventory,8,84);
    }

    public int selected() {return choice.get();}
    public ItemStack preview(int shape) {
        var cuts=Workshop.cuts(input.getItem(0));
        return shape<0||shape>=cuts.size()?ItemStack.EMPTY:cuts.get(shape).stack();
    }

    @Override public boolean stillValid(Player player) {return stillValid(access,player,Workshop.CUTTER);}
    @Override public boolean clickMenuButton(Player player,int shape) {
        if(!stillValid(player)||preview(shape).isEmpty())return false;
        choice.set(shape);
        slotsChanged(input);
        return true;
    }
    @Override public void slotsChanged(Container container) {
        var item=input.getItem(0).getItem();
        if(material!=item) {
            material=item;
            choice.set(-1);
        }
        result.setItem(0,preview(selected()));
        broadcastChanges();
    }

    @Override public boolean canTakeItemForPickAll(ItemStack stack,Slot slot) {return slot.container!=result;}
    @Override public void removed(Player player) {
        super.removed(player);
        result.clearContent();
        access.execute((level,pos)->clearContainer(player,input));
    }

    // A partially transferred output would spend an entire log and lose the remainder.
    private boolean fits(ItemStack stack) {
        int left=stack.getCount();
        for(int i=2;i<slots.size();i++) {
            Slot slot=getSlot(i);
            if(!slot.hasItem()||ItemStack.isSameItemSameComponents(stack,slot.getItem()))
                left-=slot.getMaxStackSize(stack)-slot.getItem().getCount();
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
        if(index<2) {
            if(index==1&&!fits(stack))return ItemStack.EMPTY;
            if(!moveItemStackTo(stack,2,38,true))return ItemStack.EMPTY;
        } else if(getSlot(0).mayPlace(stack)) {
            if(!moveItemStackTo(stack,0,1,false))return ItemStack.EMPTY;
        } else if(!moveItemStackTo(stack,index<29?29:2,index<29?38:29,false))return ItemStack.EMPTY;
        if(stack.isEmpty())slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player,stack);
        return before;
    }
}
