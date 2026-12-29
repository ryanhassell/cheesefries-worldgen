package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

public final class SilverMarkGameTests {
    // Isolate accepted damage from the ordinary ten-tick cooldown between fixture hits.
    private static float hit(GameTestHelper test, LivingEntity target, DamageSource source) {
        target.damageCooldownTime = 0;
        float before = target.getHealth();
        target.hurtServer(test.getLevel(), source, 2F);
        return before - target.getHealth();
    }

    private static ItemStack craft(GameTestHelper test, String name, ItemStack... items) {
        var key = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, name));
        var recipe = (CraftingRecipe) test.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow().value();
        var grid = CraftingInput.of(1, 3, List.of(items));
        test.assertTrue(recipe.matches(grid, test.getLevel()), "Weapon recipe " + name);
        return recipe.assemble(grid);
    }

    @GameTest public void onlyTheFinishedWeaponsExplainTheOpening(GameTestHelper test) {
        var sword = craft(test, "silver_sword", new ItemStack(NewOreItems.SILVER_INGOT),
                new ItemStack(NewOreItems.SILVER_INGOT), new ItemStack(Items.STICK));
        var arrows = craft(test, "silver_arrow", new ItemStack(NewOreItems.SILVER_NUGGET),
                new ItemStack(Items.STICK), new ItemStack(Items.FEATHER));
        test.assertTrue(sword.is(SilverContent.SWORD) && sword.getCount() == 1, "Sword yield");
        test.assertTrue(arrows.is(SilverContent.ARROW) && arrows.getCount() == 4, "Arrow yield");
        for (var stack : List.of(sword, arrows, new ItemStack(NewOreItems.RAW_SILVER),
                new ItemStack(NewOreItems.SILVER_NUGGET), new ItemStack(Items.ARROW))) {
            var lines = new ArrayList<Component>();
            lines.add(Component.empty());
            OreTooltips.insert(stack, lines);
            var keys = lines.stream().filter(c -> c.getContents() instanceof TranslatableContents)
                    .map(c -> ((TranslatableContents)c.getContents()).getKey())
                    .filter(k -> k.equals("tooltip.realistic_worldgen.silver_mark")
                            || k.equals("tooltip.realistic_worldgen.silver_followup")).toList();
            if (stack == sword || stack == arrows) {
                test.assertTrue(keys.size() == 2 && SampleCatalog.key(stack) == null, "Finished weapon cues");
            } else {
                test.assertTrue(keys.isEmpty(), "Weapon hint leaked onto a different item");
            }
        }
        test.succeed();
    }

    @GameTest public void silverSwordOpensOnlyUndeadAndOnlyOnce(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(SilverContent.SWORD));
        var undead = test.spawnWithNoFreeWill(EntityTypes.HUSK, 2, 2, 2);
        var cow = test.spawnWithNoFreeWill(EntityTypes.COW, 5, 2, 2);
        var sources = test.getLevel().damageSources();
        test.assertTrue(hit(test, undead, sources.playerAttack(player)) > 0, "Sword missed");
        test.assertTrue(hit(test, cow, sources.playerAttack(player)) > 0, "Control missed");
        test.assertTrue(!undead.hurtServer(test.getLevel(), sources.playerAttack(player), 2F),
                "Immediate duplicate damage was accepted");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        test.assertTrue(hit(test, cow, sources.magic()) == 2F, "Ordinary animal was marked");
        test.assertTrue(hit(test, undead, sources.magic()) == 3F, "Other damage did not spend silver");
        test.assertTrue(hit(test, undead, sources.magic()) == 2F, "Silver spent twice");
        test.succeed();
    }

    @GameTest public void arrowWorksWithoutSwordAndAbsorptionDoesNotSpend(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var target = test.spawnWithNoFreeWill(EntityTypes.HUSK, 2, 2, 2);
        var arrow = new SilverContent.SilverArrow(level, player, new ItemStack(SilverContent.ARROW), new ItemStack(Items.BOW));
        test.assertTrue(hit(test, target, level.damageSources().arrow(arrow, player)) > 0, "Arrow missed");
        target.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 100));
        var magic = level.damageSources().magic();
        test.assertTrue(hit(test, target, magic) == 0F, "Expected full absorption");
        target.removeEffect(MobEffects.ABSORPTION);
        test.assertTrue(hit(test, target, magic) == 3F, "Absorption consumed the opening");
        test.succeed();
    }

    @GameTest public void reflectedDamageAndRejectedSwordCannotMark(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(SilverContent.SWORD));
        var target = test.spawnWithNoFreeWill(EntityTypes.HUSK, 2, 2, 2);
        var sources = test.getLevel().damageSources();
        test.assertTrue(hit(test, target, sources.thorns(player)) > 0, "Thorns control missed");
        target.setPermanentlyInvulnerable(true);
        test.assertTrue(hit(test, target, sources.playerAttack(player)) == 0F, "Sword was accepted");
        target.setPermanentlyInvulnerable(false);
        test.assertTrue(hit(test, target, sources.magic()) == 2F, "Holding silver is not a silver hit");
        test.succeed();
    }
}
