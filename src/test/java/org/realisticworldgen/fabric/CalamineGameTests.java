package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class CalamineGameTests {
    private static ServerPlayer player(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.getInventory().clearContent();
        test.assertTrue(!player.hasInfiniteMaterials() && SampleKnowledge.known(player).isEmpty(), "Fresh Survival player");
        return player;
    }

    @GameTest public void onlyTheCrafterLearnsOnTakingTheSalve(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        level.setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
        var crafter = player(test);
        var other = player(test);
        crafter.snapTo(Vec3.atBottomCenterOf(pos.west()));
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(-.5, 0, 0), Direction.WEST, pos, false);
        crafter.gameMode.useItemOn(crafter, level, crafter.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var menu = (CraftingMenu) crafter.containerMenu;
        menu.setCarried(new ItemStack(Items.HONEY_BOTTLE));
        menu.clicked(1, 0, ContainerInput.PICKUP, crafter);
        menu.setCarried(new ItemStack(NewOreItems.ZINC_NUGGET, 2));
        menu.clicked(9, 0, ContainerInput.PICKUP, crafter);
        var item = BuiltInRegistries.ITEM.getOptional(Calamine.ID).orElseThrow();
        Calamine.unlock(crafter);
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), new ItemStack(item))
                && !crafter.getRecipeBook().contains(Calamine.RECIPE)
                && SampleKnowledge.unknown(crafter, menu.getSlot(9).getItem()), "Preview cannot identify zinc");
        for (int i = 0; i < 36; i++) crafter.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, crafter);
        test.assertTrue(SampleKnowledge.known(crafter).isEmpty() && menu.getSlot(9).getItem().getCount() == 2
                && menu.getSlot(1).getItem().is(Items.HONEY_BOTTLE), "Blocked shift-click spent or taught");
        crafter.getInventory().clearContent();
        menu.clicked(0, 0, ContainerInput.PICKUP, crafter);
        test.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(item)) && !menu.getSlot(0).hasItem()
                && ItemStack.matches(menu.getSlot(9).getItem(), new ItemStack(NewOreItems.ZINC_NUGGET))
                && ItemStack.matches(menu.getSlot(1).getItem(), new ItemStack(Items.GLASS_BOTTLE)),
                "Expected one salve, one leftover nugget and exactly one bottle");
        test.assertTrue(SampleKnowledge.known(crafter).equals(Set.of("zinc"))
                && SampleKnowledge.unknown(other, menu.getSlot(9).getItem()), "Personal discovery only");
        crafter.closeContainer();
        test.assertTrue(crafter.getRecipeBook().contains(Calamine.RECIPE), "Successful use unlocks the recipe");
        var recipe = level.getServer().getRecipeManager().byKey(Calamine.RECIPE).orElseThrow();
        crafter.resetRecipes(List.of(recipe));
        test.assertTrue(!crafter.getRecipeBook().contains(Calamine.RECIPE), "Existing zinc record without this recipe");
        Calamine.unlock(crafter);
        Calamine.unlock(crafter);
        Calamine.unlock(other);
        test.assertTrue(crafter.getRecipeBook().contains(Calamine.RECIPE)
                && !other.getRecipeBook().contains(Calamine.RECIPE), "Join catch-up stays private");
        test.succeed();
    }

    @GameTest public void salveCuresOnceAndShortensNewIgnitions(GameTestHelper test) {
        var level = test.getLevel();
        var user = player(test);
        var coat = BuiltInRegistries.MOB_EFFECT.getOrThrow(ResourceKey.create(Registries.MOB_EFFECT, Calamine.ID));
        var stack = new ItemStack(BuiltInRegistries.ITEM.getOptional(Calamine.ID).orElseThrow(), 2);
        var hand = InteractionHand.OFF_HAND;
        user.setItemInHand(hand, stack);
        user.getFoodData().setFoodLevel(20);
        user.addEffect(new MobEffectInstance(MobEffects.POISON, 500, 1));
        user.addEffect(new MobEffectInstance(MobEffects.HUNGER, 500));
        user.igniteForTicks(100);
        test.assertTrue(user.getRemainingFireTicks() == 100 && stack.getMaxStackSize() == 16, "Control duration or stack");
        user.clearFire();
        stack.getItem().use(level, user, hand);
        test.assertTrue(user.isUsingItem(), "Must be usable at full hunger");
        user.stopUsingItem();
        test.assertTrue(stack.getCount() == 2 && user.hasEffect(MobEffects.POISON) && !user.hasEffect(coat),
                "Interrupted use must do nothing");
        var remaining = stack.finishUsingItem(level, user);
        user.setItemInHand(hand, remaining);
        test.assertTrue(remaining.getCount() == 1 && !user.hasEffect(MobEffects.POISON)
                && user.hasEffect(MobEffects.HUNGER) && user.hasEffect(coat) && user.getEffect(coat).getDuration() == 2400,
                "One completed application clears only poison and gives two minutes");
        test.assertTrue(user.addEffect(new MobEffectInstance(MobEffects.POISON, 200)), "Must not grant immunity");
        test.assertTrue(remaining.finishUsingItem(level, user).isEmpty(), "Consume final dose");
        user.igniteForTicks(101);
        test.assertTrue(user.getRemainingFireTicks() == 51 && !user.hasEffect(MobEffects.FIRE_RESISTANCE),
                "Second dose must not compound, and vanilla rounds up");
        user.clearFire();
        user.removeEffect(coat);
        user.igniteForTicks(101);
        test.assertTrue(user.getRemainingFireTicks() == 101 && SampleKnowledge.known(user).isEmpty(),
                "Removal restores normal duration and using a finished salve teaches nothing");
        user.clearFire();
        test.succeed();
    }
}
