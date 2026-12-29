package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.planet.Radiation;

/** MU-49. Only the dose check traces a segment. No chunk tickets or persistent state. */
final class RadiationShield {
    private RadiationShield() {}

    private static final TagKey<Block> FULL = tag("radiation_shield");
    private static final TagKey<Block> PARTIAL = tag("radiation_shield_partial");
    private static final int MAX_CELLS = 24;

    private static TagKey<Block> tag(String path) {
        return TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path));
    }

    static double field(ServerLevel level, Radiation radiation, Vec3 from) {
        return radiation.shieldedFieldAt(from.x, from.y, from.z, (x, y, z) -> {
            // A player standing on a whole floor is on the grid. Keep parallel segments just
            // inside their own voxel row without moving the point used for dose.
            Vec3 feet = new Vec3(inside(from.x, x), inside(from.y, y), inside(from.z, z));
            return transmission(feet, new Vec3(x, y, z), level.getChunkSource()::getChunkNow);
        });
    }

    private static double inside(double start, double end) {
        return start == end && start == Math.floor(start) ? Math.nextUp(start) : start;
    }

    @FunctionalInterface interface Loaded {
        BlockGetter chunk(int x, int z);
    }

    // On a face count the voxel we enter, even when heading toward negative coordinates.
    private static int first(double start, double delta) {
        int cell = (int)Math.floor(start);
        return delta < 0 && cell == start ? cell - 1 : cell;
    }

    // Distance in segment fractions to the next voxel boundary.
    private static double boundary(double start, int cell, double delta) {
        if (delta == 0) return Double.POSITIVE_INFINITY;
        return ((delta > 0 ? cell + 1 : cell) - start) / delta;
    }

    static double transmission(Vec3 from, Vec3 to, Loaded loaded) {
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        if (dx == 0 && dy == 0 && dz == 0) return 1;
        int x = first(from.x, dx), y = first(from.y, dy), z = first(from.z, dz);
        var pos = new BlockPos.MutableBlockPos();
        BlockGetter chunk = null;
        int cx = Integer.MIN_VALUE, cz = Integer.MIN_VALUE;
        double entry = 0, fraction = 1;
        for (int steps = 0; steps < MAX_CELLS; steps++) {
            double tx = boundary(from.x, x, dx), ty = boundary(from.y, y, dy), tz = boundary(from.z, z, dz);
            double exit = Math.min(tx, Math.min(ty, tz));
            if (exit > entry) {
                if (cx != (x >> 4) || cz != (z >> 4)) {
                    cx = x >> 4;
                    cz = z >> 4;
                    chunk = loaded.chunk(cx, cz);
                }
                if (chunk == null) break;
                pos.set(x, y, z);
                var state = chunk.getBlockState(pos);
                double weight = state.is(FULL) ? .5 : state.is(PARTIAL) ? .75 : 1;
                if (weight < 1 && crosses(state, state.getCollisionShape(chunk, pos), from, to, pos))
                    fraction *= weight;
            }
            if (exit >= 1) break;
            // At edges and corners move on every tied axis. A grazing touch is not another layer.
            if (tx == exit) x += dx > 0 ? 1 : -1;
            if (ty == exit) y += dy > 0 ? 1 : -1;
            if (tz == exit) z += dz > 0 ? 1 : -1;
            entry = exit;
        }
        return fraction;
    }

    // Picking accepts a ray sliding along a face. A shield must have thickness across it.
    private static boolean crosses(BlockState state, VoxelShape shape, Vec3 from, Vec3 to, BlockPos pos) {
        if (shape.isEmpty()) return false;
        var box = shape.bounds();
        if (from.x == to.x && (from.x <= pos.getX() + box.minX || from.x >= pos.getX() + box.maxX)) return false;
        if (from.y == to.y && (from.y <= pos.getY() + box.minY || from.y >= pos.getY() + box.maxY)) return false;
        if (from.z == to.z && (from.z <= pos.getZ() + box.minZ || from.z >= pos.getZ() + box.maxZ)) return false;
        // At tread height only the riser has material on both sides. Sample its half
        // of this same collision shape, including inside and outside corners.
        if (state.getBlock() instanceof StairBlock && from.y == to.y && from.y == pos.getY() + .5) {
            double dy = state.getValue(StairBlock.HALF) == Half.BOTTOM ? .25 : -.25;
            return shape.clip(from.add(0, dy, 0), to.add(0, dy, 0), pos) != null;
        }
        return shape.clip(from, to, pos) != null;
    }
}
