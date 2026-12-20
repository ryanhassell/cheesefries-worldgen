package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.HypogeneCaves;

/** Block translation and post-feature repair for A10 hypogene caves. */
public final class HypogeneCaveBlocks {
    private HypogeneCaveBlocks() {}

    public interface Store {
        BlockState get(int x, int y, int z);
        void set(int x, int y, int z, BlockState state);
    }

    public interface Rock { BlockState at(int x, int y, int z); }
    public interface Skip { boolean at(int x, int y, int z); }

    public static long carve(HypogeneCaves caves, int minX, int minZ, int minY, int maxY,
                             Rock rock, Store store) {
        return lay(caves, minX, minZ, minY, maxY, rock, store,
                (x, y, z) -> false, false);
    }

    public static long settle(HypogeneCaves caves, int minX, int minZ, int minY, int maxY,
                              Rock rock, Store store, Skip skip) {
        return lay(caves, minX, minZ, minY, maxY, rock, store, skip, true);
    }

    private static long lay(HypogeneCaves caves, int minX, int minZ, int minY, int maxY,
                            Rock rock, Store store, Skip skip, boolean repair) {
        if (!caves.touches(minX, minZ)) return 0;
        long changed = 0;
        for (int z = minZ; z < minZ + 16; z++) {
            for (int x = minX; x < minX + 16; x++) {
                int[] bounds=caves.bounds(x,z);
                if(bounds.length==0) continue;
                for (int y = Math.max(minY,bounds[0]); y <= Math.min(maxY,bounds[1]); y++) {
                    HypogeneCaves.Code code = caves.code(x, y, z);
                    if (code == HypogeneCaves.Code.KEEP || skip.at(x, y, z)) continue;
                    BlockState old = store.get(x, y, z);
                    // WorldGenRegion can replace pending block entity data even on a waterlogging change.
                    if (SolverBlocks.protectedCell(old)) continue;
                    BlockState laid = state(code, old, x, y, z, rock, repair);
                    if (laid != null && !laid.equals(old)) {
                        store.set(x, y, z, laid);
                        changed++;
                    }
                    // Descend from a dry mineral ceiling. Check after the ceiling
                    // write, so repair can respect later cave owners and surviving rock.
                    if ((code == HypogeneCaves.Code.HOST || code == HypogeneCaves.Code.GYPSUM) && y >= minY + 4
                            && org.realisticworldgen.planet.Noise.unit(x * 0x9E3779B97F4A7C15L
                            ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L) < .035
                            && caves.code(x, y-1, z) == HypogeneCaves.Code.AIR
                            && !skip.at(x, y-1, z) && store.get(x, y, z).getFluidState().isEmpty()
                            && store.get(x, y, z).isFaceSturdy(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,
                                    net.minecraft.core.BlockPos.ZERO, net.minecraft.core.Direction.DOWN)
                            && store.get(x, y-1, z).isAir() && store.get(x, y-2, z).isAir()
                            && store.get(x, y-3, z).isAir() && store.get(x, y-4, z).isAir()) {
                        store.set(x, y-1, z, WorldgenContent.GYPSUM_FLOWER.defaultBlockState()
                                .setValue(GypsumFlowerBlock.FACING, net.minecraft.core.Direction.DOWN));
                        changed++;
                    }
                }
            }
        }
        return changed;
    }

    static BlockState state(HypogeneCaves.Code code, BlockState old,
                                    int x, int y, int z, Rock rock, boolean repair) {
        return switch (code) {
            case AIR -> clearAir(old, repair);
            case WATER -> !repair || old.isAir()
                    || old.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock
                    && !old.getFluidState().isSource() ? Blocks.WATER.defaultBlockState() : null;
            case HOST -> replaceShell(old, repair) ? rock.at(x, y, z) : null;
            case GYPSUM -> replaceShell(old, repair) ? WorldgenContent.GYPSUM.defaultBlockState() : null;
            case SULFUR -> replaceShell(old, repair) ? Blocks.SULFUR.defaultBlockState() : null;

            case CHANDELIER_BODY -> replaceShell(old, repair) ? WorldgenContent.GYPSUM.defaultBlockState() : null;
            case CHANDELIER_BLADE -> hung(old, repair, WorldgenContent.GYPSUM_BLADE.defaultBlockState());
            case HELICTITE -> hung(old, repair, WorldgenContent.HELICTITE.defaultBlockState());
            case CHANDELIER_TIP -> hung(old, repair, tip());
            case RIMSTONE -> replaceShell(old, repair) ? Blocks.CALCITE.defaultBlockState() : null; // a one-block calcite lip
            case PEARL -> !repair || old.isAir() ? pearls(x, y, z) : null;
            case KEEP -> null;
        };
    }

    /** The selenite tip of a chain: a cluster growing downwards (blockstate facing=down is the model turned x 180). */
    static BlockState tip() {
        return WorldgenContent.SELENITE_CLUSTER.defaultBlockState().setValue(SeleniteClusterBlock.FACING, net.minecraft.core.Direction.DOWN);
    }

    /** One to four cave pearls, waterlogged (they lie in the pool's shallows), the count by a hash of the cell. */
    static BlockState pearls(int x, int y, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        h ^= h >>> 29; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 32;
        double u = (h >>> 11) * 0x1.0p-53;
        int n = u < .15 ? 1 : u < .50 ? 2 : u < .85 ? 3 : 4;
        return DecoContent.Deco.CAVE_PEARLS.defaultBlockState().setValue(CavePearlsBlock.PEARLS, n)
                .setValue(CountedLitterBlock.WATERLOGGED, true);
    }

    /** A hanging sprite replaces air only (carve) or air and water (settle): it never overwrites a block another feature placed. */
    private static BlockState hung(BlockState old, boolean repair, BlockState sprite) {
        return !repair || old.isAir() || old.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock ? sprite : null;
    }

    private static boolean replaceShell(BlockState old, boolean repair) {
        return !repair || old.isAir() || !old.getFluidState().isEmpty();
    }

    private static BlockState clearAir(BlockState old, boolean repair) {
        if (!repair || old.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
            return Blocks.AIR.defaultBlockState();
        }
        var waterlogged = net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
        if (old.hasProperty(waterlogged) && old.getValue(waterlogged)) {
            return old.setValue(waterlogged, false);
        }
        return null;
    }
}
