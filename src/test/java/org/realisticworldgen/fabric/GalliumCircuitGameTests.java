package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.SavedTick;

import java.util.List;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

/** NO-25. Use saved readings for deterministic inputs without forcing global weather or time. */
public final class GalliumCircuitGameTests {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static BlockState restored(BlockState state) {
        var tag = BlockState.CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
        var result = BlockState.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        check(result == state, "Changed state after loading " + tag);
        return result;
    }

    private static void checkPending(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        check(chunk != null, "Missing fixture chunk");
        var block = level.getBlockState(pos).getBlock();
        var saved = chunk.getTicksForSerialization(level.getGameTime()).blocks().stream()
                .filter(t -> t.pos().equals(pos) && t.type() == block).toList();
        check(saved.size() == 1, "Expected one pending reading at " + pos + ", got " + saved);
        var codec = SavedTick.codec(BuiltInRegistries.BLOCK.byNameCodec()).listOf();
        var tag = codec.encodeStart(NbtOps.INSTANCE, saved).getOrThrow();
        var copy = new LevelChunkTicks<>(codec.parse(NbtOps.INSTANCE, tag).getOrThrow());
        copy.unpack(12000);
        var next = copy.poll();
        check(next != null && next.type() == block && next.pos().equals(pos) && copy.poll() == null
                && next.triggerTick() == 12000 + saved.getFirst().delay()
                && next.triggerTick() >= 12000 && next.triggerTick() <= 12040, "Bad restored tick " + tag);
    }

    private static void output(ServerLevel level, BlockPos pos, int power) {
        for (var side : Direction.values())
            check(level.getSignal(pos, side) == power && level.getDirectSignal(pos, side) == 0,
                    "Expected weak " + power + " at " + pos + " toward " + side);
    }

    private static void wire(ServerLevel level, BlockPos center, int north, int middle, int south) {
        for (int i = -1; i <= 1; i++) {
            var dust = level.getBlockState(center.offset(0, 0, i));
            int expected = i < 0 ? north : i > 0 ? south : middle;
            check(dust.is(Blocks.REDSTONE_WIRE) && dust.getValue(POWER) == expected,
                    "Wire " + i + " expected " + expected + ", got " + dust);
        }
    }

    private static void place(ServerPlayer player, ServerLevel level, BlockPos pos, Block device) {
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(device));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        check(player.getMainHandItem().isEmpty() && level.getBlockState(pos).is(device), "Placement " + pos);
        checkPending(level, pos);
    }

    @GameTest(maxTicks = 70)
    public void sharedDustFallsBackToTheRemainingSource(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(3, 2, 3));
        var heat = center.north(2);
        var sun = center.south(2);
        var lamp = center.below();
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        for (int i = -2; i <= 2; i++)
            level.setBlockAndUpdate(center.offset(0, -1, i), Blocks.STONE.defaultBlockState());
        for (var pos : List.of(heat, sun))
            level.setBlockAndUpdate(pos.west(2).below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
        for (int i = -1; i <= 1; i++)
            level.setBlockAndUpdate(center.offset(0, 0, i), Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(heat.east(), Blocks.MAGMA_BLOCK.defaultBlockState());
        place(player, level, heat, WorldgenContent.GALLIUM_SWITCH);
        output(level, heat, 0);
        place(player, level, sun, WorldgenContent.GALLIUM_SOLAR_CELL);

        // Exercise the actual dust graph before the first environmental poll.
        level.setBlockAndUpdate(sun, restored(level.getBlockState(sun).setValue(POWER, 7)));
        wire(level, center, 5, 6, 7);
        level.setBlockAndUpdate(heat, restored(level.getBlockState(heat).setValue(GalliumSwitchBlock.MELTED, false)));
        output(level, heat, 15);
        output(level, sun, 7);
        wire(level, center, 15, 14, 13);
        check(level.getBlockState(lamp).getValue(LIT), "Middle lamp dark");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        player.snapTo(Vec3.atBottomCenterOf(heat.west(2)));
        check(player.gameMode.destroyBlock(heat) && level.getBlockState(heat).isAir(), "Break powered switch");
        wire(level, center, 5, 6, 7);
        player.snapTo(Vec3.atBottomCenterOf(sun.west(2)));
        check(player.gameMode.destroyBlock(sun) && level.getBlockState(sun).isAir(), "Break powered panel");
        wire(level, center, 0, 0, 0);
        test.runAfterDelay(6, () -> check(!level.getBlockState(lamp).getValue(LIT), "Lamp latched"));
        test.runAfterDelay(48, () -> {
            check(level.getBlockState(heat).isAir() && level.getBlockState(sun).isAir(), "Ghost device");
            wire(level, center, 0, 0, 0);
            check(!level.getBlockState(lamp).getValue(LIT), "Old tick relit lamp");
            test.succeed();
        });
    }

    // Pick a height with time for both pistons and the four-tick lamp delay before the first poll.
    private static BlockPos lanes(BlockPos center) {
        for (int i = 0; i < 4; i++) {
            var p = center.above(i);
            if (List.of(p.north(), p.south(), p.north().west(), p.south().west()).stream()
                    .allMatch(q -> 1 + Math.floorMod(q.hashCode(), 40) > 12)) return p;
        }
        throw new AssertionError("No clear piston window");
    }

    @GameTest(maxTicks = 115)
    public void pistonsMovePowerAndRearmBothSensors(GameTestHelper test) {
        var level = test.getLevel();
        var center = lanes(test.absolutePos(new BlockPos(3, 1, 3)));
        var heat = center.north();
        var sun = center.south();
        var targets = List.of(heat, sun);
        level.setBlockAndUpdate(heat.east(), Blocks.MAGMA_BLOCK.defaultBlockState());
        for (var target : targets) {
            var from = target.west();
            var side = target.equals(heat) ? Direction.NORTH : Direction.SOUTH;
            var state = target.equals(heat) ? WorldgenContent.GALLIUM_SWITCH.defaultBlockState()
                    : WorldgenContent.GALLIUM_SOLAR_CELL.defaultBlockState().setValue(POWER, 9);
            check(state.getPistonPushReaction() == PushReaction.PUSH_PULL, "Immovable device");
            level.setBlockAndUpdate(from.relative(side), Blocks.REDSTONE_LAMP.defaultBlockState());
            level.setBlockAndUpdate(target.relative(side), Blocks.REDSTONE_LAMP.defaultBlockState());
            level.setBlockAndUpdate(from, restored(state));
            var piston = from.west();
            level.setBlockAndUpdate(piston, Blocks.PISTON.defaultBlockState().setValue(FACING, Direction.EAST));
            check(level.getBlockState(from.relative(side)).getValue(LIT)
                    && !level.getBlockState(target.relative(side)).getValue(LIT), "Bad origin lamp control");
            level.setBlockAndUpdate(piston.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        }
        test.runAfterDelay(10, () -> {
            for (var target : targets) {
                boolean first = target.equals(heat);
                var side = first ? Direction.NORTH : Direction.SOUTH;
                check(level.getBlockState(target).is(first ? WorldgenContent.GALLIUM_SWITCH
                        : WorldgenContent.GALLIUM_SOLAR_CELL), "Missing landing " + target);
                check(level.getBlockState(target.west()).is(Blocks.PISTON_HEAD), "Piston did not extend");
                output(level, target, first ? 15 : 9);
                check(!level.getBlockState(target.west().relative(side)).getValue(LIT)
                        && level.getBlockState(target.relative(side)).getValue(LIT), "Power did not move");
                checkPending(level, target);
            }
            for (var target : targets)
                level.setBlockAndUpdate(target.west(2).below(), Blocks.AIR.defaultBlockState());
        });
        test.runAfterDelay(18, () -> {
            check(level.getBlockState(sun.west()).isAir(), "Piston did not retract");
            // Keep the south lamp as the last wall. No time or weather overrides.
            for (var side : Direction.values())
                if (side != Direction.SOUTH) level.setBlockAndUpdate(sun.relative(side), Blocks.STONE.defaultBlockState());
        });
        test.runAfterDelay(96, () -> {
            check(level.getBrightness(LightLayer.SKY, sun) == 0, "Leaking test chamber");
            check(level.getBlockState(heat).getValue(GalliumSwitchBlock.MELTED)
                    && level.getBlockState(sun).getValue(POWER) == 0, "Landing not resampled");
            output(level, heat, 0);
            output(level, sun, 0);
            check(!level.getBlockState(heat.north()).getValue(LIT)
                    && !level.getBlockState(sun.south()).getValue(LIT), "Destination still powered");
            test.succeed();
        });
    }

    @GameTest
    public void strongRearInputCannotFeedThroughEitherDevice(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(3, 2, 3));
        var devices = List.of(center.north(), center.south());
        for (var pos : devices) {
            level.setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos.east().below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos.east(), Blocks.REDSTONE_WIRE.defaultBlockState());
            level.setBlockAndUpdate(pos.west(), Blocks.REPEATER.defaultBlockState().setValue(HORIZONTAL_FACING, Direction.WEST));
            level.setBlockAndUpdate(pos.west(2), Blocks.REDSTONE_BLOCK.defaultBlockState());
        }
        test.runAfterDelay(6, () -> {
            for (var pos : devices) {
                boolean heat = pos.equals(center.north());
                var off = heat ? WorldgenContent.GALLIUM_SWITCH.defaultBlockState().setValue(GalliumSwitchBlock.MELTED, true)
                        : WorldgenContent.GALLIUM_SOLAR_CELL.defaultBlockState();
                level.setBlockAndUpdate(pos, restored(off));
                check(level.getDirectSignalTo(pos) == 15, "Missing rear power");
                output(level, pos, 0);
                check(level.getBlockState(pos.east()).getValue(POWER) == 0, "Leaking rear input");
                level.setBlockAndUpdate(pos, heat ? off.setValue(GalliumSwitchBlock.MELTED, false) : off.setValue(POWER, 4));
                output(level, pos, heat ? 15 : 4);
                check(level.getBlockState(pos.east()).getValue(POWER) == (heat ? 15 : 4), "Rear input amplified output");
            }
            test.succeed();
        });
    }

    @GameTest
    public void delayedReadCannotLoadMissingChunkOrOverwriteReplacement(GameTestHelper test) {
        var level = test.getLevel();
        var here = test.absolutePos(new BlockPos(3, 2, 3));
        var missing = here.offset(262144, 0, 0);
        var chunks = level.getChunkSource();
        int x = missing.getX() >> 4, z = missing.getZ() >> 4;
        level.setBlockAndUpdate(here, Blocks.STONE.defaultBlockState());
        for (var device : List.<Block>of(WorldgenContent.GALLIUM_SWITCH, WorldgenContent.GALLIUM_SOLAR_CELL)) {
            for (var state : device.getStateDefinition().getPossibleStates()) restored(state);
            check(chunks.getChunkNow(x, z) == null, "Expected unloaded control");
            var old = device.defaultBlockState();
            old.tick(level, missing, level.getRandom());
            check(chunks.getChunkNow(x, z) == null, "Stale tick loaded a chunk");
            old.tick(level, here, level.getRandom());
            check(level.getBlockState(here).is(Blocks.STONE)
                    && !level.getBlockTicks().hasScheduledTick(here, device), "Resurrected or rearmed a stale device");
        }
        test.succeed();
    }
}
