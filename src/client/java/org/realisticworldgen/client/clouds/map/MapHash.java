package org.realisticworldgen.client.clouds.map;

/**
 * Deterministic hashing for the cloud map (CLOUD-MAP.md 2.11). Every random choice of the map is a hash of
 * {@code (sourceId, group, level, canonical cell, purpose)}: no wall clock, no {@code Random}. Pure, no state.
 */
final class MapHash {
    private static final long GOLDEN = 0x9E3779B97F4A7C15L;
    private static final long MIX_B = 0x94D049BB133111EBL;

    static final int PURPOSE_PHASE = 1;
    static final int PURPOSE_DELAY = 2;
    static final int PURPOSE_JITTER = 3;
    static final int PURPOSE_TIE = 4;
    static final int PURPOSE_NOISE_COARSE = 5;
    static final int PURPOSE_NOISE_FINE = 6;
    static final int PURPOSE_SHEAR = 7;

    private MapHash() {}

    /** The SplitMix64 finaliser, a bijective mix of all 64 bits. */
    static long mix(long z) {
        long x = z;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * MIX_B;
        return x ^ (x >>> 31);
    }

    /** The hash of a source, a group, a level, a canonical cell and a purpose. */
    static long cell(long sourceId, int group, int level, int cx, int cz, int purpose) {
        long h = mix(sourceId + GOLDEN * (purpose + 1L));
        h = mix(h ^ (GOLDEN * (group * 4L + level + 1L)));
        h = mix(h ^ (MIX_B * cx));
        return mix(h + GOLDEN * cz);
    }

    /** A double in [0, 1) with 53 random bits. */
    static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }
}
