package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.CaveEnvironment;
import org.realisticworldgen.planet.CaveRegistry;
import org.realisticworldgen.planet.HallOfGiants;
import org.realisticworldgen.planet.LavaTubes;
import org.realisticworldgen.planet.LostWorlds;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SolverCarve;

/** CP-A3. A closed pocket one block behind an accessible, dry cave wall. Never fill passage air. */
final class MicroGeodeBlocks {
    private MicroGeodeBlocks() {}
    private static final ResourceKey<Block> LIMESTONE = rock("limestone"), KARST = rock("karst");
    private static ResourceKey<Block> rock(String name) {
        return ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, name));
    }

    interface Store {
        BlockState get(BlockPos p);
        void set(BlockPos p, BlockState state);
        int top(int x, int z);
    }

    // CP-A3's original mix, chunk lottery and one-to-three find size. Reject before requesting any cave volume.
    private static long hash(long seed, int x, int y, int z, int a, int b) {
        return Noise.mix(seed ^ 0x3C9A71E5B2D4F806L ^ x * 0x9E3779B97F4A7C15L ^ y * 0x632BE59BD9B4E019L
                ^ z * 0x85157AF5D66D8415L ^ (a * 31L + b) * 0xD6E8FEB86659FD93L) >>> 1;
    }
    private static double unit(long h) { return (h & 0xffffffffffffL) * 0x1.0p-48; }
    static boolean selected(long seed, int x, int z) { return unit(hash(seed, x, 0, z, 9, 9)) < .06; }

    static void place(ChunkAccess chunk, PlanetModel model, boolean tubes) {
        int x = chunk.getPos().getMinBlockX(), z = chunk.getPos().getMinBlockZ();
        if (!selected(model.seed, x, z) || !chunk.getAllReferences().isEmpty() || !chunk.getAllStarts().isEmpty()) return;
        var store = new Store() {
            public BlockState get(BlockPos p) { return chunk.getBlockState(p); }
            public void set(BlockPos p, BlockState state) { chunk.setBlockState(p, state); }
            public int top(int a, int b) { return Heights.top(chunk, Heightmap.Types.WORLD_SURFACE_WG, a, b); }
        };
        for (var site : sites(model, tubes, x, z, chunk.getMinY() + 6, chunk.getMaxY(), store)) site.place(store);
    }

    static List<Site> sites(PlanetModel model, boolean tubes, int x, int z, int lo, int hi, Store store) {
        var solver = SolverCarve.of(model);
        var v = solver.touches(x, z) ? solver.volume(x, z) : null;
        var tube = tubes ? model.lavaTubes().codes(x, z) : null;
        boolean volcanic = tube != null && !tube.empty();
        // Require exactly one source passage. Defer expensive chamber guards until a site fits.
        if (volcanic ? v != null : v == null || v.air == 0) return List.of();
        var env = volcanic ? null : CaveEnvironment.of(model);
        var ctx = volcanic ? null : env.context(x, z);
        int bottom = Math.max(lo + 2, volcanic ? tube.minY : v.yLo);
        int top = Math.min(hi - 2, volcanic ? tube.maxY : v.yHi);
        Predicate<BlockPos> allowed = p -> {
            if (volcanic) return switch (tube.at(p.getX(), p.getY(), p.getZ())) {
                case KEEP, LINING, SHELL -> true;
                default -> false;
            };
            byte code = v.code(p.getX(), p.getY(), p.getZ());
            return code == SolverCarve.KEEP || code == SolverCarve.ROCK;
        };
        var options = new ArrayList<Site>();
        for (int a = x + 1; a < x + 15; a++) for (int b = z + 1; b < z + 15; b++) {
            for (int y = bottom; y <= top; y++) {
                if (volcanic) {
                    if (tube.at(a, y, b) != LavaTubes.Block.AIR || tube.at(a, y - 1, b) != LavaTubes.Block.AIR) continue;
                } else {
                    if (v.code(a, y, b) != SolverCarve.AIR || v.code(a, y - 1, b) != SolverCarve.AIR) continue;
                }
                var head = new BlockPos(a, y, b);
                if (!store.get(head).isAir() || !store.get(head.below()).isAir() || !store.get(head.below(2)).isSolidRender()) continue;
                if (!volcanic) {
                    int owner = ctx.owner(a, y, b);
                    if (owner < 0 || env.seg(owner).carbonate() < .5) continue;
                }
                for (var out : Direction.Plane.HORIZONTAL) {
                    var wall = head.relative(out.getOpposite());
                    if (volcanic && tube.at(wall.getX(), y, wall.getZ()) != LavaTubes.Block.LINING) continue;
                    var site = new Site(wall, out, hash(model.seed, wall.getX(), y, wall.getZ(), -out.getStepX(), -out.getStepZ()));
                    if (!site.fits(x, z, store, volcanic, allowed)) continue;
                    if (!volcanic) {
                        // Calcite alone could be a decoration. Require the carbonate bed as well.
                        var bed = model.lithology.profile(wall.getX(), wall.getZ()).at(y);
                        switch (bed) {
                            case LIMESTONE, DOLOMITE, KARST -> { }
                            default -> { continue; }
                        }
                    }
                    options.add(site);
                }
            }
        }
        if (options.isEmpty()) return List.of();
        if (!HallOfGiants.of(model).nearChunk(x, z).isEmpty() || !LostWorlds.of(model).nearChunk(x, z).isEmpty()) return List.of();
        for (var s : CaveRegistry.of(model).systems()) {
            if (!s.measurable() || s.type() == CaveRegistry.Type.SOLVER || s.type() == CaveRegistry.Type.LAVA_TUBE) continue;
            if (s.touches(x, z)) return List.of();
        }
        return choose(options, model.seed, x, z);
    }

    static List<Site> choose(List<Site> options, long seed, int x, int z) {
        int want = 1 + (int)(unit(hash(seed, x, 1, z, 9, 9)) * 3);
        options.sort(Comparator.comparingLong(Site::rank));
        var chosen = new ArrayList<Site>(want);
        for (var site : options) {
            if (chosen.stream().anyMatch(other -> other.center().distChessboard(site.center()) < 5)) continue;
            chosen.add(site);
            if (chosen.size() == want) break;
        }
        return chosen;
    }

    record Site(BlockPos wall, Direction out, long rank) {
        BlockPos center() { return wall.relative(out.getOpposite()); }

        // Six neighbours enclose the one hollow. Small lobes stay embedded in the wall.
        List<BlockPos> shell() {
            var cells = new ArrayList<BlockPos>(10);
            var h = center();
            for (var d : Direction.values()) cells.add(h.relative(d));
            int mask = (int) Noise.mix(rank);
            if ((mask & 1) != 0) cells.add(wall.above());
            if ((mask & 2) != 0) cells.add(wall.below());
            if ((mask & 4) != 0) cells.add(wall.relative(out.getClockWise()));
            if ((mask & 8) != 0) cells.add(wall.relative(out.getCounterClockWise()));
            return cells;
        }

        boolean fits(int x, int z, Store store, boolean volcanic, Predicate<BlockPos> allowed) {
            var h = center();
            // Leave a complete one-cell halo inside this chunk for the fluid check.
            if (h.getX() < x + 3 || h.getX() > x + 12 || h.getZ() < z + 3 || h.getZ() > z + 12) return false;
            var cells = shell();
            cells.add(h);
            for (var p : cells) {
                if (!allowed.test(p) || store.top(p.getX(), p.getZ()) - p.getY() < 4) return false;
                var s = store.get(p);
                boolean host = volcanic ? s.is(Blocks.BASALT) || s.is(Blocks.BLACKSTONE)
                        : s.is(Blocks.CALCITE) || s.is(LIMESTONE) || s.is(KARST);
                if (!host || SolverBlocks.protectedCell(s) || !s.getFluidState().isEmpty()) return false;
                for (var d : Direction.values()) if (!store.get(p.relative(d)).getFluidState().isEmpty()) return false;
            }
            return true;
        }

        void place(Store store) {
            var cells = shell();
            int a = (int)(rank % 6), b = (rank & 8) == 0 ? -1 : (a + 1 + (int)((rank >>> 5) % 5)) % 6;
            for (int i = 0; i < cells.size(); i++) {
                var block = i == a || i == b ? CavePurposeContent.BANDED_AGATE : CavePurposeContent.GEODE_RIND;
                store.set(cells.get(i), block.defaultBlockState());
            }
            store.set(center(), CavePurposeContent.ROCK_CRYSTAL_CLUSTER.defaultBlockState().setValue(MineralClusterBlock.FACING, out));
        }
    }
}
