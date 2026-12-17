package org.realisticworldgen.client.clouds;

/**
 * Deterministic 64-bit hashing for the cloud scene (CLOUD-RENDERER.md 1.3). Every random choice of a storm or a deck is a
 * hash of its own identity and a salt, never of a random generator or of its position, so a cell that drifts keeps its
 * lean, its turrets and its lumps, and two runs or two players draw the same shape.
 *
 * <p>Pure: no Minecraft types and no state.
 */
final class CloudHash {
    private static final long GOLDEN = 0x9E3779B97F4A7C15L;
    private static final long MIX_B = 0x94D049BB133111EBL;

    private CloudHash() {}

    /** The SplitMix64 finaliser: a bijective mix of all 64 bits. */
    static long mix(long z) {
        long x = z;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * MIX_B;
        return x ^ (x >>> 31);
    }

    /** The hash of a seed and two integer keys. Equal inputs always give equal outputs. */
    static long hash(long seed, long a, long b) {
        return mix(mix(seed + GOLDEN * a) ^ (b * MIX_B));
    }

    /** Maps a hash to a double in [0, 1) with 53 random bits. */
    static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }
}
