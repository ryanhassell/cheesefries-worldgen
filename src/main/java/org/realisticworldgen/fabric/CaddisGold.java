package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.state.BlockState;

/** Preserve markings already present on player items without generating new flecks. */
final class CaddisGold {
    private CaddisGold() {}
    private static final String FLAG="realistic_worldgen:gold_flecks";
    private static final String NAME="item.realistic_worldgen.caddis_case.gold";

    static boolean marked(ItemStack stack) {
        var tag=stack.get(DataComponents.CUSTOM_DATA);
        return tag!=null&&tag.copyTag().getBooleanOr(FLAG,false);
    }

    private static ItemStack mark(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,t->t.putBoolean(FLAG,true));
        stack.set(DataComponents.ITEM_NAME,Component.translatable(NAME).withStyle(ChatFormatting.GOLD));
        var lore=stack.getOrDefault(DataComponents.LORE,ItemLore.EMPTY);
        stack.set(DataComponents.LORE,lore.withLineAdded(Component.translatable(NAME+".hint")));
        return stack;
    }

    static List<ItemStack> drops(BlockState state,Supplier<List<ItemStack>> loot) {
        if(!state.getValue(CaddisBlock.PLACED)) return List.of();
        var rolled=loot.get();
        int stored=Math.min(state.getValue(CaddisBlock.TUBES),state.getValue(CaddisBlock.STORED_FLECKS));
        return stored==0?rolled:split(state.getBlock().asItem(),rolled,stored);
    }

    static List<ItemStack> split(Item item,List<ItemStack> rolled,int left) {
        var out=new ArrayList<ItemStack>(rolled.size()+1);
        for(var stack:rolled) {
            if(left==0||!stack.is(item)) {out.add(stack);continue;}
            int n=Math.min(left,stack.getCount());
            out.add(mark(stack.copyWithCount(n)));
            if(n<stack.getCount()) out.add(stack.copyWithCount(stack.getCount()-n));
            left-=n;
        }
        return out;
    }
}
