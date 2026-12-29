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
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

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
    // Each pair of 67-tick carpets buys 67 kiln ticks. Rounding both up
    // would give 50 carpets enough heat to fire a seventeenth item.
    private static final String HALF_TICK="realistic_worldgen:kiln_half_tick";
    private boolean halfTick;

    @Override protected int getBurnDuration(ServerLevel level,ItemStack fuel) {
        int ticks=super.getBurnDuration(level,fuel);
        // serverTick calls this once on ignition. Zero would stall a one-tick custom fuel.
        if(ticks<=1)return ticks;
        if((ticks&1)==0)return ticks/2;
        halfTick=!halfTick;
        return ticks/2+(halfTick?0:1);
    }
    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if(halfTick)output.putBoolean(HALF_TICK,true);
    }
    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        halfTick=input.getBooleanOr(HALF_TICK,false);
    }
    @Override protected Component getDefaultName() {return Workshop.KILN.getName();}
    @Override protected AbstractContainerMenu createMenu(int id,Inventory inventory) {
        return new KilnMenu(id,inventory,this,dataAccess);
    }
}
