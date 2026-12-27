package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class RockCrystalGameTests {
    @GameTest public void quartzPebbleWashUsesExistingMaterials(GameTestHelper test) {
        var bed = WorldgenContent.QUARTZ_PEBBLE_SAND.defaultBlockState();
        test.assertTrue(bed.is(GoldPanContent.PANNABLE) && bed.is(GoldPanning.SANDS), "sand and pan tags");
        var stock = new GoldPanSavedData();
        var shard = BeachGarnet.claim(stock, 847, 50514, true).find();
        var agate = BeachGarnet.claim(stock, 847, 50513, true).find();
        test.assertTrue(shard.is(CavePurposeContent.ROCK_CRYSTAL_SHARD) && shard.getCount() == 1, "one shard");
        test.assertTrue(agate.is(CavePurposeContent.BANDED_AGATE.asItem()) && agate.getCount() == 1, "one full block");
        test.assertTrue(SampleCatalog.key(shard) == null && SampleCatalog.key(agate) == null, "no assay proof");
        test.assertTrue(BeachGarnet.claim(stock, 847, 50513, true).find().isEmpty(), "no repeat agate");
        test.assertTrue(BeachGarnet.claim(stock, 847, 50514, true).find().isEmpty(), "no repeat shard");
        test.succeed();
    }

    @GameTest public void crystalOnEachFace(GameTestHelper test) {
        var level = test.getLevel();
        var at = test.absolutePos(new BlockPos(3, 3, 3));
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(at.south(2)));
        var cluster = CavePurposeContent.ROCK_CRYSTAL_CLUSTER;
        var pick = new ItemStack(Items.IRON_PICKAXE);
        var silk = pick.copy();
        silk.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        for (var face : Direction.values()) for (boolean wet : new boolean[]{false, true}) {
            var support = at.relative(face.getOpposite());
            level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(at, (wet ? Blocks.WATER : Blocks.AIR).defaultBlockState());
            var stack = new ItemStack(cluster);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var hit = new BlockHitResult(Vec3.atCenterOf(support).relative(face, .5), face, support, false);
            stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            var state = level.getBlockState(at);
            test.assertTrue(stack.isEmpty() && state.is(cluster) && state.getValue(MineralClusterBlock.FACING) == face,
                    "Place on " + face + " wet=" + wet);
            test.assertTrue(state.getFluidState().isSourceOfType(Fluids.WATER) == wet, "Water at " + face);
            test.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE) && state.is(BlockTags.BLOCKS_MOTION_NO_LEAVES),
                    "Crystal tags missing");
            var drops = Block.getDrops(state, level, at, null, null, pick);
            test.assertTrue(drops.size() == 1 && drops.getFirst().is(CavePurposeContent.ROCK_CRYSTAL_SHARD)
                    && drops.getFirst().getCount() >= 1 && drops.getFirst().getCount() <= 3, "Shard harvest " + face);
            var intact = Block.getDrops(state, level, at, null, null, silk);
            test.assertTrue(intact.size() == 1 && intact.getFirst().is(cluster.asItem())
                    && intact.getFirst().getCount() == 1, "Silk Touch " + face);
            level.setBlockAndUpdate(support, Blocks.AIR.defaultBlockState());
            test.assertTrue(!level.getBlockState(at).is(cluster), "Detached crystal " + face);
        }
        test.succeed();
    }

    @GameTest public void breakTheFaceThenHarvestTheCluster(GameTestHelper test) {
        var level = test.getLevel();
        var wall = test.absolutePos(new BlockPos(3, 3, 3));
        var site = new MicroGeodeBlocks.Site(wall, Direction.WEST, 25);
        var cells = new MicroGeodeBlocks.Store() {
            public BlockState get(BlockPos pos) { return level.getBlockState(pos); }
            public void set(BlockPos pos, BlockState s) { level.setBlockAndUpdate(pos, s); }
            public int top(int x, int z) { return wall.getY() + 8; }
        };
        var feet = wall.west().below();
        cells.set(feet.below(), Blocks.CALCITE.defaultBlockState());
        site.place(cells);
        var miner = test.makeMockServerPlayerInLevel();
        miner.setGameMode(GameType.SURVIVAL);
        miner.snapTo(Vec3.atBottomCenterOf(feet));
        miner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        test.assertTrue(!miner.hasInfiniteMaterials() && cells.get(wall).isSolidRender(), "Expected sealed wall");
        test.assertTrue(miner.gameMode.destroyBlock(wall), "Cannot open geode");
        var center = site.center();
        test.assertTrue(cells.get(center).is(CavePurposeContent.ROCK_CRYSTAL_CLUSTER)
                && cells.get(center).canSurvive(level, center), "Opening the face destroyed the crystal");
        test.assertTrue(miner.gameMode.destroyBlock(center), "Cannot mine crystal");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(1.5));
        int shards = drops.stream().map(ItemEntity::getItem).filter(s -> s.is(CavePurposeContent.ROCK_CRYSTAL_SHARD))
                .mapToInt(ItemStack::getCount).sum();
        test.assertTrue(shards >= 1 && shards <= 3, "Wrong shard count " + shards);
        test.succeed();
    }
}
