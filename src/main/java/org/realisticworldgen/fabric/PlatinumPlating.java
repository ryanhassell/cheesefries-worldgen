package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/** MU-27. One ingot on one piece of gear. No repair, attribute or worn damage changes. */
public final class PlatinumPlating extends CustomRecipe {
    private static final PlatinumPlating INSTANCE = new PlatinumPlating();
    static final RecipeSerializer<PlatinumPlating> SERIALIZER = new RecipeSerializer<>(
            MapCodec.unit(INSTANCE), StreamCodec.unit(INSTANCE));

    private static final String KEY = "realistic_worldgen:platinum_plated";
    private static final CompoundTag MARK = new CompoundTag();
    static {
        MARK.putBoolean(KEY, true);
    }

    public static boolean plated(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && stack.isDamageableItem() && data.matchedBy(MARK);
    }

    private static ItemStack piece(CraftingInput input) {
        if (input.ingredientCount() != 2) return ItemStack.EMPTY;
        boolean ingot = false;
        ItemStack gear = ItemStack.EMPTY;
        for (var stack : input.items()) {
            if (stack.isEmpty()) continue;
            if (stack.is(NewOreItems.PLATINUM_INGOT)) {
                ingot = true;
                continue;
            }
            if (stack.getCount() != 1 || !stack.isDamageableItem() || !stack.is(ItemTags.DURABILITY_ENCHANTABLE)
                    || stack.has(DataComponents.DAMAGE_RESISTANT) || stack.getItem().getCraftingRemainder() != null)
                return ItemStack.EMPTY;
            var data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null && data.copyTag().contains(KEY)) return ItemStack.EMPTY;
            gear = stack;
        }
        return ingot ? gear : ItemStack.EMPTY;
    }

    @Override public boolean matches(CraftingInput input, Level level) {
        return !piece(input).isEmpty();
    }

    @Override public ItemStack assemble(CraftingInput input) {
        var gear = piece(input);
        if (gear.isEmpty()) return ItemStack.EMPTY;
        return platedCopy(gear);
    }

    static ItemStack platedCopy(ItemStack gear) {
        var result = gear.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, result, tag -> tag.putBoolean(KEY, true));
        return result;
    }

    @Override public RecipeSerializer<PlatinumPlating> getSerializer() {
        return SERIALIZER;
    }
}
