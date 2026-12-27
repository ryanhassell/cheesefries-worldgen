package org.realisticworldgen.fabric;

import java.util.Arrays;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;

import static net.minecraft.world.item.Items.*;

/** Match the loaded recipes, including their vanilla component outputs. Never give a player an item. */
public final class MineralWorkshopGameTests {
    @GameTest public void workshopOutputs(GameTestHelper test) {
        var level = test.getLevel();
        verify(level.getServer().getRecipeManager(), level);
        test.succeed();
    }

    static void verify(RecipeManager recipes, Level level) {
        var ore = new SingleRecipeInput(new ItemStack(AdditionalMinerals.sample("cobaltite")));
        var firing = recipes.getRecipeFor(RecipeType.SMELTING, ore, level).orElseThrow().value();
        if (!ItemStack.matches(firing.assemble(ore), new ItemStack(DYE.blue())) || firing.showNotification()
                || firing.cookingTime() != 200 || firing.matches(new SingleRecipeInput(new ItemStack(COBBLESTONE)), level))
            throw new AssertionError("Fired pigment");

        var i = IRON_INGOT;
        var x = AdditionalMinerals.sample("graphite");
        craft(recipes, level, "drawing_black", DYE.black(), 1, x);
        craft(recipes, level, "sketch_map", MAP, 1, PAPER,x,PAPER, AIR,COMPASS,AIR, PAPER,AIR,PAPER);
        craft(recipes, level, "white_pigment", DYE.white(), 2, AdditionalMinerals.sample("barite"));
        craft(recipes, level, "dark_clay", DYED_TERRACOTTA.black(), 8, TERRACOTTA,TERRACOTTA,TERRACOTTA,
                TERRACOTTA,AdditionalMinerals.sample("pyrolusite"),TERRACOTTA, TERRACOTTA,TERRACOTTA,TERRACOTTA);
        craft(recipes, level, "lined_furnace", BLAST_FURNACE, 1, i,i,i, i,FURNACE,i,
                COBBLESTONE,AdditionalMinerals.sample("magnesite"),COBBLESTONE);
        craft(recipes, level, "smoked_glass", TINTED_GLASS, 2, AIR,AdditionalMinerals.sample("zircon"),AIR,
                AMETHYST_SHARD,GLASS,AMETHYST_SHARD, AIR,AMETHYST_SHARD,AIR);
        craft(recipes, level, "golden_glass", STAINED_GLASS.yellow(), 8, GLASS,GLASS,GLASS,
                GLASS,AdditionalMinerals.sample("monazite"),GLASS, GLASS,GLASS,GLASS);
        craft(recipes, level, "alloy_pick", IRON_PICKAXE, 1, i,AdditionalMinerals.sample("molybdenite"),i,
                AIR,STICK,AIR, AIR,STICK,AIR);
        craft(recipes, level, "seamed_cauldron", CAULDRON, 1, i,AIR,i, i,AIR,i,
                i,AdditionalMinerals.sample("bismuthinite"),i);
        craft(recipes, level, "soft_glaze", GLAZED_TERRACOTTA.pink(), 4, AIR,DYED_TERRACOTTA.pink(),AIR,
                DYED_TERRACOTTA.pink(),AdditionalMinerals.sample("spodumene"),DYED_TERRACOTTA.pink(), AIR,DYED_TERRACOTTA.pink(),AIR);
        craft(recipes, level, "reinforced_table", SMITHING_TABLE, 1,
                i,AdditionalMinerals.sample("columbite"), OAK_PLANKS,BIRCH_PLANKS, OAK_PLANKS,OAK_PLANKS);

        var star = craft(recipes, level, "red_star", FIREWORK_STAR, 1,
                GUNPOWDER,AdditionalMinerals.sample("celestine"));
        var burst = star.get(DataComponents.FIREWORK_EXPLOSION);
        if (burst == null || burst.shape() != FireworkExplosion.Shape.SMALL_BALL
                || !burst.colors().equals(List.of(FireworkExplosion.defaultFireworkTint(DyeColor.RED)))
                || !burst.fadeColors().isEmpty() || burst.hasTwinkle() || burst.hasTrail())
            throw new AssertionError("Expected one ordinary red burst");
        var grid = CraftingInput.of(3, 1, List.of(new ItemStack(PAPER), new ItemStack(GUNPOWDER), star));
        var rockets = recipes.getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow().value().assemble(grid);
        var flight = rockets.get(DataComponents.FIREWORKS);
        if (!rockets.is(FIREWORK_ROCKET) || flight == null || !flight.explosions().equals(List.of(burst)))
            throw new AssertionError("Red burst missing from rocket");
    }

    private static ItemStack craft(RecipeManager recipes, Level level, String path, Item result, int count, Item... cells) {
        int width = cells.length == 6 ? 2 : Math.min(3, cells.length);
        var grid = CraftingInput.of(width, cells.length / width, Arrays.stream(cells)
                .map(item -> item == AIR ? ItemStack.EMPTY : new ItemStack(item)).toList());
        var match = recipes.getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow(() -> new AssertionError(path));
        var stack = match.value().assemble(grid);
        var id = Identifier.fromNamespaceAndPath("realistic_worldgen", "workshop/" + path);
        if (!match.id().equals(ResourceKey.create(Registries.RECIPE, id)) || match.value().showNotification()
                || !stack.is(result) || stack.getCount() != count) throw new AssertionError(path);
        for (int index = 0; index < cells.length; index++) {
            if (cells[index] == AIR) continue;
            var missing = new java.util.ArrayList<>(grid.items());
            missing.set(index, ItemStack.EMPTY);
            if (match.value().matches(CraftingInput.of(width, cells.length / width, missing), level))
                throw new AssertionError(path + " missing ingredient " + index);
        }
        return stack;
    }
}
