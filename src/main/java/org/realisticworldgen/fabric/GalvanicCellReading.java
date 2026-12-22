package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.function.Function;
import java.util.function.Predicate;

/** Salt water also exposes a water fluid. Classify the block before checking its fluid. */
enum GalvanicCellReading {
    DRY, WATER, SALT;

    private static final Direction[] FACES = Direction.values();

    // A stored signal cannot distinguish a rain shower from fresh water contact.
    static String messageKey(int power) {
        return "block.realistic_worldgen.galvanic_cell." + switch (power) {
            case 0 -> "dry";
            case 7 -> "wet";
            case 15 -> "salt";
            default -> "signal";
        };
    }

    static int measure(BlockPos cell, Predicate<BlockPos> loaded, Function<BlockPos, GalvanicCellReading> contact,
                       Predicate<BlockPos> ocean, Predicate<BlockPos> rainingAt) {
        if (!loaded.test(cell)) return 0;
        boolean wet = false;
        for (Direction side : FACES) {
            BlockPos neighbor = cell.relative(side);
            if (!loaded.test(neighbor)) continue;
            GalvanicCellReading reading = contact.apply(neighbor);
            if (reading == SALT) return 15;
            if (reading == WATER) wet = true;
        }
        if (wet) return ocean.test(cell) ? 15 : 7;
        // The full cube itself blocks the sky. Query local rain on its exposed upper face.
        BlockPos top = cell.above();
        return loaded.test(top) && rainingAt.test(top) ? 7 : 0;
    }
}
