package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/** CP-4. Keep the iron item and its components. Vanilla grid repair can strip lore, so
 * the durability component itself gates both the upgrade and the grey tooltip. */
final class StainlessRecipe extends CustomRecipe {
    private static final StainlessRecipe INSTANCE=new StainlessRecipe();
    static final RecipeSerializer<StainlessRecipe> SERIALIZER=new RecipeSerializer<>(
            MapCodec.unit(INSTANCE),StreamCodec.unit(INSTANCE));

    private static final Set<Item> TOOLS=Set.of(Items.IRON_SWORD,Items.IRON_PICKAXE,Items.IRON_AXE,
            Items.IRON_SHOVEL,Items.IRON_HOE,Items.IRON_SPEAR);
    private static final Set<Item> ARMOUR=Set.of(Items.IRON_HELMET,Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_BOOTS);

    static int durability(Item item,int base) {
        if(TOOLS.contains(item)) return base*2;
        if(ARMOUR.contains(item)) return (base*8+2)/5;
        return 0;
    }

    private static int base(Item item) {
        return item.components().getOrDefault(DataComponents.MAX_DAMAGE,0);
    }

    static boolean stainless(ItemStack stack) {
        return stack.isDamageableItem()&&stack.getMaxDamage()==durability(stack.getItem(),base(stack.getItem()));
    }

    private static ItemStack piece(CraftingInput input) {
        if(input.ingredientCount()!=2) return ItemStack.EMPTY;
        ItemStack gear=ItemStack.EMPTY;
        boolean chromium=false;
        for(var stack:input.items()) {
            if(stack.isEmpty()) continue;
            if(stack.is(NewOreItems.CHROMIUM_INGOT)) chromium=true;
            else {
                var item=stack.getItem();
                if(stack.getCount()!=1||durability(item,base(item))==0||!stack.isDamageableItem()
                        ||stack.getMaxDamage()!=base(item)) return ItemStack.EMPTY;
                gear=stack;
            }
        }
        return chromium?gear:ItemStack.EMPTY;
    }

    @Override public boolean matches(CraftingInput input,Level level) {return !piece(input).isEmpty();}

    @Override public ItemStack assemble(CraftingInput input) {
        var gear=piece(input);
        if(gear.isEmpty()) return ItemStack.EMPTY;
        var out=gear.copy();
        out.set(DataComponents.MAX_DAMAGE,durability(gear.getItem(),gear.getMaxDamage()));
        return out;
    }

    @Override public RecipeSerializer<StainlessRecipe> getSerializer() {return SERIALIZER;}
}
