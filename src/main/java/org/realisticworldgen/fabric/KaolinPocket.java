package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

/** NO-7c. Weathered granite after the ore passes. No Ore, fossil, marker or change to a saved rock palette. */
final class KaolinPocket {
    private KaolinPocket() {}

    // One possible owner chunk per 256-block square with a 1/4 gate, before any terrain queries.
    // Canonical chunk coordinates also work for wrapped widths that are not multiples of 256.
    static long key(long seed, int minX, int minZ, int wrap) {
        int x = wrap == 0 ? minX : Math.floorMod(minX, wrap);
        int z = wrap == 0 ? minZ : Math.floorMod(minZ, wrap);
        long key = Noise.mix(seed ^ 0x4b414f4c494eL ^ (x >> 8) * 0x9E3779B97F4A7C15L ^ (z >> 8) * 0x85157AF5D66D8415L);
        return (key & 1023) == ((x >> 4 & 15) | (z & 240)) ? key : 0;
    }

    static boolean suitable(Geology.Province rock, double temperature, double moisture, double water) {
        return rock == Geology.Province.CRATON && temperature > .28 && moisture > .60
                && water == Double.NEGATIVE_INFINITY;
    }

    static boolean inside(long key, int x, int y, int z) {
        int u = (key & 1L << 18) == 0 ? x : z;
        int v = (key & 1L << 18) == 0 ? z : x;
        double w = y + u * ((key & 1L << 19) == 0 ? .14 : -.14);
        double radius = u*u/23.0 + v*v/11.0 + w*w/3.2;
        return radius <= 1 + .26 * Noise.value(key, x/3.0, y/2.0, z/3.0);
    }

    static void lay(PlanetModel model, int minX, int minZ, int floor, DepositBlocks.Top top, DepositBlocks.Store store) {
        int wrap = model.config.topology() == PlanetConfig.Topology.WRAPPED ? model.config.side() : 0;
        long key = key(model.seed, minX, minZ, wrap);
        if (key == 0) return;
        int x = minX + 6 + (int)(key >>> 10 & 3), z = minZ + 6 + (int)(key >>> 12 & 3);
        int roof = top.at(x,z), y = roof - 6 - (int)(key >>> 14 & 3);
        if (y - 2 <= Math.max(floor, model.config.seaLevel()) || !store.openForRib(x,roof,z)
                || !store.get(x,y,z).is(Blocks.GRANITE)) return;

        // Flood only connected granite from the centre. Stay one block inside the chunk even at full width.
        // Each queued index packs the local x,z and one of five vertical slices.
        var seen = new java.util.BitSet(5 * 256);
        var queue = new int[5 * 256];
        var clay = new int[5 * 256];
        var columns = new Lithology.Profile[256];
        int count = 0, tail = 1;
        queue[0] = 512 + (z-minZ)*16 + x-minX;
        seen.set(queue[0]);
        for (int head = 0; head < tail; head++) {
            int p = queue[head], i = p & 255;
            int a = minX + (i & 15), b = minZ + (i >> 4), h = y + (p >> 8) - 2;
            if (!inside(key,a-x,h-y,b-z) || h > top.at(a,b)-2 || !store.get(a,h,b).is(Blocks.GRANITE)) continue;
            if (columns[i] == null) {
                int cell = model.grid.cellAt(a+.5,b+.5);
                if (!suitable(model.geology.at(a+.5,b+.5),model.temperature(cell),model.moisture(cell),
                        model.column(a,b).water())) continue;
                columns[i] = model.lithology.profile(a,b);
            }
            if (columns[i].at(h) != Lithology.Unit.GRANITE) continue;
            clay[count++] = p;
            for (int step : STEPS) {
                int n = p + step;
                if (n >= 0 && n < queue.length && !seen.get(n)) {
                    seen.set(n);
                    queue[tail++] = n;
                }
            }
        }
        if (count < 8) return;
        for (int j = 0; j < count; j++) {
            int p = clay[j];
            store.set(minX+(p & 15), y+(p >> 8)-2, minZ+(p >> 4 & 15), KaolinContent.KAOLIN.defaultBlockState());
        }
    }

    private static final int[] STEPS = {1,-1,16,-16,256,-256};
}
