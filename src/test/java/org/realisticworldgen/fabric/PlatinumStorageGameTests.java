package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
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
