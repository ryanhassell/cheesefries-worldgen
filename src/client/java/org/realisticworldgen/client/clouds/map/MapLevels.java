package org.realisticworldgen.client.clouds.map;

/**
 * The cell word and the level arithmetic of the cloud map (CLOUD-MAP.md 2.1 and 2.4). One cell is one {@code int}:
 * {@code on} (bit 0), {@code scud} (bit 1), {@code base} (bits 2 to 9) and {@code top} (bits 10 to 17) in 4-block units
 * above {@link CloudMap#Y0}, and {@code stamp} (bits 18 to 31): the weather second of the last on or scud change, mod
 * 16,384. Expired stamps may be rebased during long sessions, keeping them older than the cooldown. An off cell is exactly its stamp: scud, base and top are 0.
 *
 * <p>Pure: no Minecraft types, no state.
 */
public final class MapLevels {
    public static final int ON = 1;
    public static final int SCUD = 2;
    private static final int BASE_SHIFT = 2;
    private static final int TOP_SHIFT = 10;
    private static final int STAMP_SHIFT = 18;
    public static final int STAMP_MASK = 0x3FFF;
    public static final int MAX_UNITS = 255;

    private MapLevels() {}

    public static boolean isOn(int w) { return (w & ON) != 0; }

    public static boolean isScud(int w) { return (w & SCUD) != 0; }

    public static int base(int w) { return (w >>> BASE_SHIFT) & 0xFF; }

    public static int top(int w) { return (w >>> TOP_SHIFT) & 0xFF; }

    public static int stamp(int w) { return (w >>> STAMP_SHIFT) & STAMP_MASK; }

    /** Seconds since the stamp, modulo 16,384. */
    public static int stampAge(int w, int sec) { return (sec - stamp(w)) & STAMP_MASK; }

    public static int word(boolean on, boolean scud, int base, int top, int stamp) {
        int s = (stamp & STAMP_MASK) << STAMP_SHIFT;
        if (!on) {
            return s;
        }
        return s | ON | (scud ? SCUD : 0) | ((base & 0xFF) << BASE_SHIFT) | ((top & 0xFF) << TOP_SHIFT);
    }

    public static int withStamp(int w, int stamp) {
        return (w & ~(STAMP_MASK << STAMP_SHIFT)) | ((stamp & STAMP_MASK) << STAMP_SHIFT);
    }

    public static int withHeights(int w, int base, int top) {
        return (w & ~((0xFF << BASE_SHIFT) | (0xFF << TOP_SHIFT))) | ((base & 0xFF) << BASE_SHIFT) | ((top & 0xFF) << TOP_SHIFT);
    }

    public static int withScud(int w, boolean scud) { return scud ? (w | SCUD) : (w & ~SCUD); }

    /** Layer height of a level in 4-block units: 1, 2, 4, 8 (style A's {@code layerSize / 4}). */
    public static int layerUnits(int level) {
        return Math.min(8, 1 << Math.max(0, Math.min(3, level)));
    }

    /** Rounds a height in 4-block units to the layer of a level, within 0 to 255. */
    public static int quantise(double units, int level) {
        int ls = layerUnits(level);
        int max = (MAX_UNITS / ls) * ls;
        long q = Math.round(units / ls) * ls;
        return (int) Math.max(0, Math.min(max, q));
    }

    /**
     * The derived word of a parent (2.4) from its present children: {@code on} when more than half of them are on, a tie
     * broken by one hash bit of the parent cell (fixed, so it never flickers, and independent of the children's order);
     * base = lowest child base among the on children (rounded down to the parent's layer), top = highest child top
     * (rounded up), scud when at least half of the on children have it, stamp = the latest child stamp.
     *
     * @param children the four child words in any order (only those whose bit is set in {@code present} count)
     * @param present  bit i set when {@code children[i]} exists
     * @param parentLevel the parent's level (for its layer)
     * @param tieHash the parent's tie hash
     */
    public static int derive(int[] children, int present, int parentLevel, long tieHash) {
        int n = 0, on = 0, scud = 0, base = MAX_UNITS, top = 0, first = -1;
        for (int i = 0; i < 4; i++) {
            if ((present & (1 << i)) == 0) {
                continue;
            }
            n++;
            if (first < 0) {
                first = i;
            }
            int w = children[i];
            if (isOn(w)) {
                on++;
                if (isScud(w)) {
                    scud++;
                }
                base = Math.min(base, base(w));
                top = Math.max(top, top(w));
            }
        }
        if (n == 0) {
            return 0;
        }
        int ref = stamp(children[first]);
        int latest = ref;
        int bestDelta = 0;
        for (int i = 0; i < 4; i++) {
            if ((present & (1 << i)) == 0) {
                continue;
            }
            int delta = ((stamp(children[i]) - ref + 8192) & STAMP_MASK) - 8192;
            if (delta > bestDelta) {
                bestDelta = delta;
                latest = stamp(children[i]);
            }
        }
        boolean parentOn = 2 * on > n || (2 * on == n && (tieHash & 1L) != 0);
        if (!parentOn) {
            return word(false, false, 0, 0, latest);
        }
        if (on == 0) {
            // A tie won by the hash with no on child cannot happen (2 * 0 == n needs n == 0); kept total for safety.
            return word(false, false, 0, 0, latest);
        }
        int ls = layerUnits(parentLevel);
        int pb = (base / ls) * ls;
        int pt = Math.min((MAX_UNITS / ls) * ls, ((top + ls - 1) / ls) * ls);
        if (pt < pb + ls) {
            pt = Math.min((MAX_UNITS / ls) * ls, pb + ls);
        }
        return word(true, 2 * scud >= on, pb, pt, latest);
    }

    /** A child entering a finer window takes its parent's word exactly (2.1). */
    public static int upsample(int parentWord) {
        return parentWord;
    }
}
