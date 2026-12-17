package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class LeadLinedChestBlockEntity extends RandomizableContainerBlockEntity {
    public static final int SIZE=27;
    private NonNullList<ItemStack> items=NonNullList.withSize(SIZE,ItemStack.EMPTY);

    public LeadLinedChestBlockEntity(BlockPos pos,BlockState state) {super(LeadContent.CHEST_ENTITY,pos,state);}

    @Override protected void saveAdditional(ValueOutput out) {
        super.saveAdditional(out);
        if(!trySaveLootTable(out)) ContainerHelper.saveAllItems(out,items);
    }
    @Override protected void loadAdditional(ValueInput in) {
        super.loadAdditional(in);
        items=NonNullList.withSize(getContainerSize(),ItemStack.EMPTY);
        if(!tryLoadLootTable(in)) ContainerHelper.loadAllItems(in,items);
    }
    /** Like the shulker box: the contents leave inside the dropped item (the loot table's copy of CONTAINER), so they are NOT also spilled
     *  on the ground when the block goes. Without this, a mined chest would drop its items twice. */
    @Override public void preRemoveSideEffects(BlockPos pos,BlockState state) {}

    /** The shulker box's rule: only what {@code canFitInsideContainerItems} lets into a container item may go inside. A filled lead-lined
     *  chest (its item says no) and a shulker box are refused, so chests cannot nest without limit. */
    public static boolean accepts(ItemStack stack) {return stack.getItem().canFitInsideContainerItems();}
    /** Hoppers and the menu's own check both ask this; {@code Container.canPlaceItem} is {@code true} by default. */
    @Override public boolean canPlaceItem(int slot,ItemStack stack) {return accepts(stack);}

    @Override public int getContainerSize() {return SIZE;}
    @Override protected NonNullList<ItemStack> getItems() {return items;}
    @Override protected void setItems(NonNullList<ItemStack> items) {this.items=items;}
    @Override protected Component getDefaultName() {return Component.translatable("container.realistic_worldgen.lead_lined_chest");}
    @Override protected AbstractContainerMenu createMenu(int id,Inventory inventory) {return new LeadLinedChestMenu(id,inventory,this);}
}
