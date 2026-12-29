package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class PlatinumStorageGameTests {
    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path);
    }

    private static CraftingRecipe recipe(GameTestHelper test, String path) {
        var recipes = test.getLevel().getServer().getRecipeManager();
        return (CraftingRecipe) recipes.byKey(ResourceKey.create(Registries.RECIPE, id(path))).orElseThrow().value();
    }

    @GameTest public void nineIngotsRoundTrip(GameTestHelper test) {
        var item = BuiltInRegistries.ITEM.getOptional(id("platinum_block")).orElseThrow();
        var ingot = NewOreItems.PLATINUM_INGOT;
        var pack = recipe(test, "platinum_block");
        var grid = CraftingInput.of(3, 3, Collections.nCopies(9, new ItemStack(ingot)));
        test.assertTrue(pack.matches(grid, test.getLevel()), "Nine platinum ingots");
        test.assertTrue(!pack.matches(CraftingInput.of(3, 3, Collections.nCopies(9,
                new ItemStack(NewOreItems.PLATINUM_NUGGET))), test.getLevel()), "Nuggets skip the ingot");
        var packed = pack.assemble(grid);
        test.assertTrue(ItemStack.matches(packed, new ItemStack(item)), "Expected a single platinum block");
        var unpack = recipe(test, "platinum_ingot_from_platinum_block");
        var one = CraftingInput.of(1, 1, List.of(packed));
        test.assertTrue(unpack.matches(one, test.getLevel()) &&
                ItemStack.matches(unpack.assemble(one), new ItemStack(ingot, 9)), "Return nine ingots");
        test.succeed();
    }

    @GameTest public void survivalPlacementPickAndBreak(GameTestHelper test) {
        var level = test.getLevel();
        var block = BuiltInRegistries.BLOCK.getOptional(id("platinum_block")).orElseThrow();
        var item = BuiltInRegistries.ITEM.getOptional(id("platinum_block")).orElseThrow();
        test.assertTrue(item instanceof BlockItem bi && bi.getBlock() == block && block.asItem() == item,
                "Registry pairing");
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west(2).below(), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var state = level.getBlockState(pos);
        test.assertTrue(state.is(block) && player.getMainHandItem().isEmpty(), "Place exactly one block");
        test.assertTrue(state.isSolidRender() && !state.isRandomlyTicking() && SaltItem.result(state) == null
                && state.is(BlockTags.BEACON_BASE_BLOCKS), "Inert full beacon block");
        test.assertTrue(ItemStack.matches(state.getCloneItemStack(level, pos, false), new ItemStack(item)), "Pick block");
        var pick = new ItemStack(Items.IRON_PICKAXE);
        test.assertTrue(state.requiresCorrectToolForDrops() && state.is(BlockTags.BLOCKS_MOTION_NO_LEAVES)
                && pick.isCorrectToolForDrops(state) && !new ItemStack(Items.STONE_PICKAXE).isCorrectToolForDrops(state),
                "Iron pickaxe threshold");
        player.setItemInHand(InteractionHand.MAIN_HAND, pick);
        test.assertTrue(player.gameMode.destroyBlock(pos) && level.getBlockState(pos).isAir(), "Mining failed");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), new ItemStack(item)),
                "Mining must return exactly one storage block");
        test.succeed();
    }

    @GameTest
    public void platinumUsesFinishedEquipmentAndRefinedMetal(GameTestHelper test) {
        var level = test.getLevel();
        var plating = recipe(test, "platinum_plating");
        var metal = new ItemStack(NewOreItems.PLATINUM_INGOT);
        for (var item : List.of(BronzeContent.PICKAXE, LeadContent.BOOTS, SilverContent.SWORD)) {
            var gear = new ItemStack(item);
            var input = CraftingInput.of(2, 1, List.of(gear, metal));
            test.assertTrue(plating.matches(input, level) && PlatinumPlating.plated(plating.assemble(input))
                    && !PlatinumPlating.plated(gear), "Expected a separate plated copy of " + item);
        }
        var pick = new ItemStack(Items.IRON_PICKAXE);
        for (var pair : List.of(List.of(new ItemStack(Items.NETHERITE_PICKAXE), metal),
                List.of(new ItemStack(Items.STICK), metal), List.of(pick, new ItemStack(NewOreItems.PLATINUM_NUGGET)),
                List.of(pick, new ItemStack(NewOreItems.RAW_PLATINUM)), List.of(pick, new ItemStack(NewOreItems.SILVER_INGOT)))) {
            var input = CraftingInput.of(2, 1, pair);
            test.assertTrue(!plating.matches(input, level) && plating.assemble(input).isEmpty(), "Unsafe input " + pair);
        }
        test.succeed();
    }

    @GameTest
    public void platingSpendsOneIngotOnlyOnTakingTheIntactTool(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.above()));
        player.getInventory().clearContent();
        test.assertTrue(player.openMenu(level.getBlockState(pos).getMenuProvider(level, pos)).isPresent(), "Crafting table");
        var menu = player.containerMenu;
        var pick = new ItemStack(Items.IRON_PICKAXE);
        pick.setDamageValue(49);
        pick.set(DataComponents.CUSTOM_NAME, Component.literal("Old pick"));
        pick.set(DataComponents.REPAIR_COST, 7);
        pick.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING), 2);
        CustomData.update(DataComponents.CUSTOM_DATA, pick, tag -> tag.putInt("other", 42));
        var expected = pick.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, expected, tag -> tag.putBoolean("realistic_worldgen:platinum_plated", true));
        var before = SampleKnowledge.known(player);
        menu.setCarried(pick.copy());
        menu.clicked(1, 0, ContainerInput.PICKUP, player);
        menu.setCarried(new ItemStack(NewOreItems.PLATINUM_INGOT, 2));
        menu.clicked(9, 0, ContainerInput.PICKUP, player);
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), expected)
                && ItemStack.matches(menu.getSlot(1).getItem(), pick) && menu.getSlot(9).getItem().getCount() == 2,
                "Preview must preserve everything without spending materials");
        menu.clicked(0, 0, ContainerInput.PICKUP, player);
        test.assertTrue(ItemStack.matches(menu.getCarried(), expected) && !menu.getSlot(1).hasItem()
                && ItemStack.matches(menu.getSlot(9).getItem(), new ItemStack(NewOreItems.PLATINUM_INGOT)), "Wrong cost");
        menu.clicked(1, 0, ContainerInput.PICKUP, player);
        test.assertTrue(!menu.getSlot(0).hasItem() && SampleKnowledge.known(player).equals(before), "Repeat or discovery");
        player.closeContainer();
        test.succeed();
    }

    @GameTest(maxTicks = 80)
    public void onlyThePlatedDropSurvivesLava(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        for (var side : Direction.values()) if (side != Direction.UP)
            level.setBlockAndUpdate(pos.relative(side), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.LAVA.defaultBlockState());
        var armor = new ItemStack(Items.DIAMOND_CHESTPLATE);
        var plating = recipe(test, "platinum_plating");
        var grid = CraftingInput.of(2, 1, List.of(new ItemStack(NewOreItems.PLATINUM_INGOT), armor));
        test.assertTrue(plating.matches(grid, level), "Armor recipe");
        var coated = plating.assemble(grid);
        test.assertTrue(PlatinumPlating.plated(coated) && coated.canBeHurtBy(level.damageSources().lava()),
                "Equipped armor must keep vanilla damage rules");
        var p = Vec3.atCenterOf(pos);
        var control = new ItemEntity(level, p.x, p.y, p.z, armor.copy(), 0, 0, 0);
        var saved = new ItemEntity(level, p.x, p.y, p.z, coated.copy(), 0, 0, 0);
        for (var entity : List.of(control, saved)) {
            entity.setNeverPickUp();
            test.assertTrue(level.addFreshEntity(entity), "Drop rejected");
        }
        test.runAfterDelay(40, () -> {
            test.assertTrue(control.isRemoved() && saved.isAlive() && !saved.isOnFire()
                    && ItemStack.matches(saved.getItem(), coated), "Only the plated drop should survive intact");
            test.assertTrue(!saved.fireImmune(), "No general fire immunity");
            test.succeed();
        });
    }

    @GameTest(skyAccess = true, maxTicks = 180)
    public void platinumSupportsOneBeaconLevel(GameTestHelper test) {
        var level = test.getLevel();
        var block = BuiltInRegistries.BLOCK.getOptional(id("platinum_block")).orElseThrow();
        var pos = test.absolutePos(new BlockPos(3, 3, 3));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            level.setBlockAndUpdate(pos.offset(x, -1, z), block.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.BEACON.defaultBlockState());
        var beacon = (BeaconBlockEntity) level.getBlockEntity(pos);
        var player = test.makeMockServerPlayerInLevel();
        var menu = (BeaconMenu) beacon.createMenu(1, player.getInventory(), player);
        var payment = menu.getSlot(0);
        test.assertTrue(payment.mayPlace(new ItemStack(NewOreItems.PLATINUM_INGOT))
                && !payment.mayPlace(new ItemStack(NewOreItems.PLATINUM_NUGGET))
                && !payment.mayPlace(new ItemStack(block)), "Only the ingot pays for an effect");
        // Vanilla checks the pyramid every 80 ticks once it has a clear beam.
        test.succeedWhen(() -> test.assertTrue(menu.getLevels() == 1, "Expected a level-one platinum base"));
    }
}
