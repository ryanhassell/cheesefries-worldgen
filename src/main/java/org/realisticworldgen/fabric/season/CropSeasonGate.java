package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.SnowLayerBlock;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.planet.season.CropSeason;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongToDoubleFunction;

/**
 * The server half of SN-17 (SEASONS.md 4.9 E12): decides, at the head of a crop or stem random tick, whether this growth
 * tick is skipped ({@link CropSeason}). It answers "keep growing" (vanilla behaviour) unless the game rule
 * {@code rwg_seasonal_crops} and the season rule are on, the level is a planet level and the season service runs.
 * The air temperature ({@link SurfaceAir}) is read once per chunk section per {@link CropSeason#CACHE_TICKS} game ticks.
 */
public final class CropSeasonGate {
    /** Cached section reads kept per level before the cache is dropped and refilled. */
    static final int MAX_ENTRIES = 512;

    private CropSeasonGate() {}

    /** True when this random tick must not grow the plant. Server thread. */
    public static boolean blocksGrowth(ServerLevel level, BlockPos pos, RandomSource random) {
        var server = level.getServer();
        if (!SeasonRules.cropsEnabled(server) || !SeasonRules.effectsEnabled(server) || !Seasons.serviceEnabled()
                || !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return false;
        if (level.getBlockState(pos.above()).getBlock() instanceof SnowLayerBlock) return true;
        double air = cache(level).at(SectionPos.asLong(pos), level.getGameTime(), key -> SurfaceAir.celsius(level, pos));
        return CropSeason.skipsGrowth(air, level.getBrightness(LightLayer.SKY, pos), level.getBrightness(LightLayer.BLOCK, pos),
                false, random::nextDouble);
    }

    private static Cache cache(ServerLevel level) {
        return CACHES.computeIfAbsent(level, l -> new Cache());
    }

    /** Temperature per chunk section for {@link CropSeason#CACHE_TICKS} game ticks, bounded. Package-private for tests. */
    static final class Cache {
        private final Map<Long, double[]> entries = new HashMap<>();

        synchronized double at(long key, long gameTime, LongToDoubleFunction compute) {
            double[] hit = entries.get(key);
            if (hit != null && gameTime >= (long) hit[1] && gameTime - (long) hit[1] < CropSeason.CACHE_TICKS) return hit[0];
            if (entries.size() >= MAX_ENTRIES) entries.clear();
            double value = compute.applyAsDouble(key);
            entries.put(key, new double[] {value, gameTime});
            return value;
        }

        synchronized int size() { return entries.size(); }
    }

    private static final Map<ServerLevel, Cache> CACHES = Collections.synchronizedMap(new WeakHashMap<>());
}
