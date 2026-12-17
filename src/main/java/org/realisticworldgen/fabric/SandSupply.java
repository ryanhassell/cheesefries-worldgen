package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Hyperarid;
import org.realisticworldgen.planet.PlanetModel;

/**
 * Where a sandstorm can find something to lift. The model's wind-blown sand field (R385) is zero over most real deserts,
 * whose surface is sand, desert pavement or terracotta laid by the surface pass from the biome and the hyperarid cover
 * rather than from that field; reading only the field refused a sandstorm at every desert. This also counts the actual
 * surface material (sand-family blocks, pavement, terracotta) and the desert biomes.
 */
public final class SandSupply {
    private SandSupply() {}

    /** Whether a biome id names ground whose surface is loose sand, pavement or terracotta. */
    public static boolean biomeSupplies(String biomeId) {
        if (biomeId == null) return false;
        String path = biomeId.substring(biomeId.indexOf(':') + 1);
        return path.contains("desert") || path.contains("dune") || path.contains("badlands") || path.contains("mesa")
                || path.contains("sand");
    }

    /** Whether a surface block is something wind can lift: any sand, a desert pavement, or terracotta. */
    public static boolean blockSupplies(BlockState state) {
        if (state.is(BlockTags.SAND) || state.is(BlockTags.TERRACOTTA)) return true;
        String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return path.contains("desert_pavement") || path.contains("sand") && !path.contains("stone") || path.contains("terracotta");
    }

    /** How freely a surface of this kind gives up its dust, 0 to 1: loose sand most, pavement and terracotta little. */
    public static double erodibility(boolean looseSand) {
        return looseSand ? 1.0 : 0.35;
    }

    /** Whether the planet model alone says a column is sand-surfaced: a wind-blown sand body, or the hyperarid desert's sand or pavement. */
    public static boolean modelSupplies(PlanetModel model, PlanetModel.Sample col, int bx, int bz) {
        if (col.height() < col.water()) return false;
        if (Surfaces.sandDepth(col) > 0 || Surfaces.classify(model, col, bx, bz, 0, 0, 0) == Surfaces.Kind.SAND) return true;
        try {
            var cover = model.hyperarid().cover(col, bx, bz);
            return model.hyperarid().desert(col, bx, bz) && (cover == Hyperarid.Cover.SAND || cover == Hyperarid.Cover.PAVEMENT);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Whether the sampled ground at a block supplies sand: the model, then the biome the level would give it (no chunk is loaded), then the loaded surface block. */
    public static boolean levelSupplies(ServerLevel level, PlanetModel model, int bx, int bz) {
        try {
            var col = model.column(bx, bz);
            if (col.height() < col.water()) return false;
            if (modelSupplies(model, col, bx, bz)) return true;
            int y = Math.max((int) col.height(), level.getMinY() + 1);
            var biome = level.getUncachedNoiseBiome(bx >> 2, y >> 2, bz >> 2);
            if (biome.unwrapKey().map(k -> biomeSupplies(k.identifier().toString())).orElse(false)) return true;
            if (level.hasChunkAt(new BlockPos(bx, y, bz))) {
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz) - 1;
                return blockSupplies(level.getBlockState(new BlockPos(bx, top, bz)));
            }
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
