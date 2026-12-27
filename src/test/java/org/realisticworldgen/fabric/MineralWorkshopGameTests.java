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

    private static final String CRYSTAL = "realistic_worldgen:rock_crystal/";

    @GameTest public void crystalBeforeQuartzUnlocksAllAlternatives(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        var alternatives = List.of("observer", "local_observer", "comparator", "local_comparator",
                "daylight_detector", "daylight_detector_edge", "spyglass");
        for (String path : alternatives) {
            test.assertFalse(player.getRecipeBook().contains(ResourceKey.create(Registries.RECIPE,
                    Identifier.parse(CRYSTAL + path))), "Already learned " + path);
        }
        player.getInventory().setItem(0, new ItemStack(CavePurposeContent.ROCK_CRYSTAL_SHARD));
        player.inventoryMenu.broadcastChanges();
        for (String path : alternatives) {
            test.assertTrue(player.getRecipeBook().contains(ResourceKey.create(Registries.RECIPE,
                    Identifier.parse(CRYSTAL + path))), "Missing after first shard " + path);
        }
        var originals = List.of("minecraft:observer", "minecraft:comparator", "minecraft:daylight_detector",
                "minecraft:spyglass", "realistic_worldgen:observer_from_local_stone", "realistic_worldgen:comparator_from_local_stone");
        for (String old : originals) {
            test.assertFalse(player.getRecipeBook().contains(ResourceKey.create(Registries.RECIPE,
                    Identifier.parse(old))), "Shard unlocked unrelated recipe " + old);
        }
        player.getInventory().setItem(1, new ItemStack(QUARTZ));
        player.getInventory().setItem(2, new ItemStack(AMETHYST_SHARD));
        player.getInventory().setItem(3, new ItemStack(TepuiContent.QUARTZITE));
        player.inventoryMenu.broadcastChanges();
        for (String old : originals) {
            test.assertTrue(player.getRecipeBook().contains(ResourceKey.create(Registries.RECIPE,
                    Identifier.parse(old))), "Original unlock missing " + old);
        }
        verifyCrystalGrids(level.getServer().getRecipeManager(), level);
        test.succeed();
    }

    static void verifyCrystalGrids(RecipeManager recipes, Level level) {
        var shard = CavePurposeContent.ROCK_CRYSTAL_SHARD;
        var rock = TepuiContent.QUARTZITE.asItem();
        for (var crystal : List.of(QUARTZ, shard)) {
            var vanilla = crystal == QUARTZ;
            for (boolean local : new boolean[]{false, true}) {
                Item cobble = local ? rock : COBBLESTONE, stone = local ? rock : STONE;
                String prefix = vanilla ? (local ? "realistic_worldgen:" : "minecraft:") : CRYSTAL + (local ? "local_" : "");
                String suffix = vanilla && local ? "_from_local_stone" : "";
                crystalGrid(recipes, level, prefix + "observer" + suffix, OBSERVER,
                        cobble,cobble,cobble, REDSTONE,REDSTONE,crystal, cobble,cobble,cobble);
                crystalGrid(recipes, level, prefix + "comparator" + suffix, COMPARATOR,
                        AIR,REDSTONE_TORCH,AIR, REDSTONE_TORCH,crystal,REDSTONE_TORCH, stone,stone,stone);
            }
        }
        // Center shard, or quartz center with a required edge shard (also mirrored).
        for (int mask = 0; mask < 8; mask++) {
            String id = mask == 0 ? "minecraft:daylight_detector"
                    : CRYSTAL + ((mask & 2) != 0 ? "daylight_detector" : "daylight_detector_edge");
            crystalGrid(recipes, level, id, DAYLIGHT_DETECTOR, GLASS,GLASS,GLASS,
                    (mask & 1) != 0 ? shard : QUARTZ, (mask & 2) != 0 ? shard : QUARTZ,
                    (mask & 4) != 0 ? shard : QUARTZ, OAK_SLAB,SPRUCE_SLAB,BIRCH_SLAB);
        }
        crystalGrid(recipes, level, "minecraft:spyglass", SPYGLASS, AMETHYST_SHARD,COPPER_INGOT,COPPER_INGOT);
        crystalGrid(recipes, level, CRYSTAL + "spyglass", SPYGLASS, shard,COPPER_INGOT,COPPER_INGOT);
        crystalGrid(recipes, level, null, AIR, QUARTZ,COPPER_INGOT,COPPER_INGOT);
        crystalGrid(recipes, level, null, AIR, GLASS,GLASS,GLASS, shard,AMETHYST_SHARD,QUARTZ, OAK_SLAB,OAK_SLAB,OAK_SLAB);
    }

    private static void crystalGrid(RecipeManager recipes, Level level, String id, Item product, Item... cells) {
        var input = CraftingInput.of(cells.length / 3, 3, Arrays.stream(cells)
                .map(i -> i == AIR ? ItemStack.EMPTY : new ItemStack(i)).toList());
        // A first-match lookup alone can conceal an overlapping vanilla or mirrored pattern.
        var hits = recipes.getRecipes().stream()
                .filter(r -> r.value() instanceof net.minecraft.world.item.crafting.ShapedRecipe shape && shape.matches(input, level))
                .map(r -> r.id().identifier().toString()).toList();
        if (!hits.equals(id == null ? List.of() : List.of(id))) throw new AssertionError("Expected " + id + ", saw " + hits);
        var match = recipes.getRecipeFor(RecipeType.CRAFTING, input, level);
        if (id == null) {
            if (match.isPresent()) throw new AssertionError("Unexpected recipe " + match.get().id());
        } else if (match.isEmpty() || !match.get().id().identifier().equals(Identifier.parse(id))
                || !ItemStack.matches(new ItemStack(product), match.get().value().assemble(input))) {
            throw new AssertionError("Expected one " + id);
        }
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
