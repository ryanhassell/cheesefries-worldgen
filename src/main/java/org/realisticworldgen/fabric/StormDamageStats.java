package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;

/**
 * The read interface of the storm-damage count (SEVERE-VORTICES 5.1 and 2.3, task SV-12): how many blocks the storms of a
 * level have changed and how many entities they have lifted, both capped counters of the level's damage record. There is
 * no undo for storm damage, so {@code /weather query} reports the numbers.
 *
 * <p>SV-7 ({@code StormBlockDamageService}) owns the counters and installs its {@link Source} with {@link #install}; until
 * then every count is 0. The interface is deliberately two plain getters so SV-7 can back it with a saved-data field.
 */
public final class StormDamageStats {
    private StormDamageStats() {}

    /** The counters of a level; each is the capped running total (never negative). */
    public interface Source {
        long blocksChanged(ServerLevel level);

        long entitiesLifted(ServerLevel level);

        /** {@code {scoured grass, tufts removed, blocks broken}}; the stub answers zeros. */
        default long[] detail(ServerLevel level) {
            return new long[3];
        }
    }

    /** The stub used until SV-7: nothing has been damaged. */
    public static final Source ZERO = new Source() {
        @Override
        public long blocksChanged(ServerLevel level) {
            return 0L;
        }

        @Override
        public long entitiesLifted(ServerLevel level) {
            return 0L;
        }
    };

    private static volatile Source source = ZERO;

    /** Installs the counters (SV-7); null restores the zero stub. */
    public static void install(Source s) {
        source = s == null ? ZERO : s;
    }

    /** The installed source (never null). */
    public static Source source() {
        return source;
    }

    /** {@code {scoured, tufts, broken}} of the level from the installed source; never negative, always length 3. */
    public static long[] detail(ServerLevel level) {
        long[] d = source.detail(level);
        long[] out = new long[3];
        if (d != null) for (int i = 0; i < 3 && i < d.length; i++) out[i] = Math.max(0L, d[i]);
        return out;
    }

    /** {@code {blocksChanged, entitiesLifted}} of the level from the installed source; never negative. */
    public static long[] counts(ServerLevel level) {
        Source s = source;
        return new long[] {Math.max(0L, s.blocksChanged(level)), Math.max(0L, s.entitiesLifted(level))};
    }
}
