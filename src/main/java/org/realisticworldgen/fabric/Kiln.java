package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Keep furnace recipes, XP, buckets, sided automation and saved progress in vanilla's tick path. */
public final class Kiln extends AbstractFurnaceBlockEntity {
    private static final TagKey<Item> INPUTS=TagKey.create(Registries.ITEM,Workshop.id("kiln_inputs"));

    Kiln(BlockPos pos,BlockState state) {super(Workshop.KILN_TYPE,pos,state,RecipeType.SMELTING);}

    static boolean accepts(ItemStack stack) {return stack.is(INPUTS);}

    @Override public boolean canPlaceItem(int slot,ItemStack stack) {
        return slot==0?accepts(stack):super.canPlaceItem(slot,stack);
    }
    @Override protected float getSpeedMultiplier(ServerLevel level,ItemStack fuel) {
        return 2*super.getSpeedMultiplier(level,fuel);
    }
    @Override protected int getBurnDuration(ServerLevel level,ItemStack fuel) {
        return (super.getBurnDuration(level,fuel)+1)/2;
    }
    @Override protected Component getDefaultName() {return Workshop.KILN.getName();}
    @Override protected AbstractContainerMenu createMenu(int id,Inventory inventory) {
        return new KilnMenu(id,inventory,this,dataAccess);
    }
}
