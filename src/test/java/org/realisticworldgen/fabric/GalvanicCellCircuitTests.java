package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

/** A chest behind an inland cell must never supply the comparator in front of it. */
public final class GalvanicCellCircuitTests {
    private static final int[] POWER_LEVELS = {0, 7, 15};
    public static final int END = 360;

    @GameTest(maxTicks = END + 20)
    public void cellIsolatesRearInput(GameTestHelper test) {
        var center = test.absolutePos(new BlockPos(3, 3, 3));
        for (int i = 0; i < END; i++) {
            int tick = i;
            test.runAfterDelay(tick + 1, () -> step(test.getLevel(), center, tick));
        }
        test.runAfterDelay(END + 1, test::succeed);
    }

    /** Also driven by the disposable client fixture after its wet placement and removal checks. */
    public static void step(ServerLevel level, BlockPos at, int tick) {
        var rear = at.east();
        int power = POWER_LEVELS[tick / 120];
        if (tick == 0) {
            check(!level.getBiome(at).is(BiomeTags.IS_OCEAN), "Need inland test site");
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                level.setBlockAndUpdate(at.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(at.below(2), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(at.above(2), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(at.north(), Blocks.REDSTONE_WIRE.defaultBlockState());
            level.setBlockAndUpdate(at.south(), Blocks.REDSTONE_LAMP.defaultBlockState());
            level.setBlockAndUpdate(at.west(), Blocks.COMPARATOR.defaultBlockState()
                    .setValue(HORIZONTAL_FACING, Direction.EAST));
            level.setBlockAndUpdate(at, WorldgenContent.GALVANIC_CELL.defaultBlockState());
        }
        switch (tick % 120) {
            case 0 -> {
                level.setBlockAndUpdate(at.east(2), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(rear, Blocks.CHEST.defaultBlockState());
                var contact = power == 0 ? Blocks.STONE : power == 7 ? Blocks.WATER : AnchialineContent.SALT_WATER;
                level.setBlockAndUpdate(at.below(), contact.defaultBlockState());
            }
            case 106 -> {
                verify(level, at, power, 0);
                var chest = (ChestBlockEntity)level.getBlockEntity(rear);
                for (int slot = 0; slot < chest.getContainerSize(); slot++)
                    chest.setItem(slot, new ItemStack(Items.STONE, 64));
                chest.setChanged();
            }
            case 111 -> {
                verify(level, at, power, 15);
                ((ChestBlockEntity)level.getBlockEntity(rear)).clearContent();
                level.setBlockAndUpdate(rear, Blocks.REPEATER.defaultBlockState()
                        .setValue(HORIZONTAL_FACING, Direction.EAST));
                level.setBlockAndUpdate(at.east(2), Blocks.REDSTONE_BLOCK.defaultBlockState());
            }
            case 118 -> verify(level, at, power, -1);
        }
    }

    private static void verify(ServerLevel level, BlockPos at, int power, int inventory) {
        var status = "power=" + power + " chest=" + inventory;
        var rear = at.east();
        if (inventory >= 0) {
            var chest = level.getBlockState(rear);
            check(chest.is(Blocks.CHEST) && chest.getAnalogOutputSignal(level, rear, Direction.EAST) == inventory,
                    status + " invalid chest control");
        } else {
            check(level.getDirectSignalTo(at) == 15, status + " repeater did not strongly power the cell");
        }
        var cell = level.getBlockState(at);
        check(cell.is(WorldgenContent.GALVANIC_CELL) && cell.getValue(POWER) == power, status + " wrong measurement");
        var reader = at.west();
        check(level.getBlockEntity(reader) instanceof ComparatorBlockEntity comparator
                && comparator.getOutputSignal() == power && level.getSignal(reader, Direction.EAST) == power,
                status + " comparator override");
        for (var side : Direction.values()) {
            check(level.getSignal(at, side) == power && level.getDirectSignal(at, side) == 0,
                    status + " directional leak " + side);
        }
        var wire = level.getBlockState(at.north());
        var lamp = level.getBlockState(at.south());
        check(wire.is(Blocks.REDSTONE_WIRE) && wire.getValue(POWER) == power, status + " dust mismatch");
        check(level.getBestNeighborSignal(at.south()) == power && level.hasNeighborSignal(at.south()) == (power > 0)
                && lamp.is(Blocks.REDSTONE_LAMP) && lamp.getValue(LIT) == (power > 0), status + " lamp mismatch");
        System.out.println("CELL_ISOLATION " + status);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
