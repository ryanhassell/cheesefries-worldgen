package org.realisticworldgen.client.clouds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Sky tiles in cloud space (CLOUD-RENDERER.md 1.4): square tiles of {@link #TILE} = 768 blocks keyed by
 * {@code (layer group, tx, tz)}, the coverage of the fair field, the closed decks and the 26 km storm ring, and the
 * streaming state that decides which tile to build next.
 *
 * <ul>
 *   <li><b>Ranges.</b> The fair field reaches {@code R_field = 64 · cloudRange} blocks ({@link #fieldRange}: vanilla's
 *       Cloud Distance in chunks times 64). Closed decks reach {@code min(2 R_field, 16 km)} ({@link #deckRange}). Storms
 *       reach {@link #STORM_RANGE}, 26 km.</li>
 *   <li><b>Coverage.</b> {@link #coverage} lists every tile whose nearest point lies within the outer range, exactly once,
 *       nearest first. Each tile carries the ring it falls in: {@link Ring#FIELD} inside the field range,
 *       {@link Ring#DECK} inside the deck range, and {@link Ring#STORM} out to the storm range.</li>
 *   <li><b>Streaming.</b> One instance per layer group. {@link #due} says when the visible set must be recomputed (the
 *       camera moved 96 blocks, or 20 ticks passed). {@link #refresh} queues the tiles not yet handed to a builder, in a
 *       {@link BuildQueue} bounded at {@link #QUEUE_CAPACITY} = 64 and ordered nearest first. {@link #expire} returns the
 *       tiles unseen for {@link #UNSEEN_TICKS} = 200 ticks, whose buffers can be freed.</li>
 * </ul>
 *
 * <p>Pure: no Minecraft types. Coordinates are cloud-space blocks (world minus the group's drift). Out-of-range
 * values are clamped and counted (see {@link #clampedInputs()}); nothing here throws on a numeric range.
 */
public final class SkyTileGrid {
    /** Tile edge in blocks: 12·64, divisible by every style's cell size (see {@link StyleLodTable}). */
    public static final int TILE = 768;
    /** Blocks of field range per chunk of Cloud Distance. */
    public static final double BLOCKS_PER_CLOUD_CHUNK = 64.0;
    /** Largest Cloud Distance accepted, in chunks (32 km of field range). Larger values are clamped and counted. */
    public static final int MAX_CLOUD_RANGE_CHUNKS = 512;
    /** Closed decks reach at most this many blocks. */
    public static final double DECK_RANGE_CAP = 16_000.0;
    /** Storms (and the storm ring of tiles) reach this many blocks. */
    public static final double STORM_RANGE = 26_000.0;
    /** Largest range accepted for any ring, in blocks. Larger values are clamped and counted. */
    public static final double MAX_RANGE = 40_000.0;
    /** Pending builds kept at most. */
    public static final int QUEUE_CAPACITY = 64;
    /** The visible set is recomputed after the camera moves this far in cloud space. */
    public static final double RECOMPUTE_BLOCKS = 96.0;
    /** The visible set is recomputed at least this often, in ticks. */
    public static final long RECOMPUTE_TICKS = 20;
    /** A tile unseen for this many ticks is expired, and its buffers may be freed. */
    public static final long UNSEEN_TICKS = 200;
    /** The layer groups: low, mid and high. */
    public static final int GROUPS = 3;

    /** Tile indices are kept within a 31-bit signed range, so {@link #id} is unique. */
    private static final int MAX_INDEX = 1 << 30;

    private static final AtomicLong CLAMPED = new AtomicLong();

    /** The ring a tile falls in, from its nearest distance. */
    public enum Ring {FIELD, DECK, STORM}

    /** A tile: its layer group (0 low, 1 mid, 2 high) and its tile indices in cloud space. */
    public record TileKey(int group, int tx, int tz) {}

    /** A covered tile: its key, its nearest horizontal distance from the camera in blocks, and its ring. */
    public record Entry(TileKey key, double distance, Ring ring) {}

    /** Nearest first; ties by group, then tx, then tz. */
    static final Comparator<Entry> ORDER = Comparator
            .comparingDouble(Entry::distance)
            .thenComparingInt(e -> e.key().group())
            .thenComparingInt(e -> e.key().tx())
            .thenComparingInt(e -> e.key().tz());

    /** Tile order by group, then tx, then tz: the order {@link #expire} reports freed tiles in. */
    static final Comparator<TileKey> KEY_ORDER = Comparator
            .comparingInt(TileKey::group)
            .thenComparingInt(TileKey::tx)
            .thenComparingInt(TileKey::tz);

    private final int group;
    private final Map<TileKey, Long> seen = new HashMap<>();
    private final Set<TileKey> handedOff = new HashSet<>();
    private final BuildQueue queue = new BuildQueue(QUEUE_CAPACITY);
    private boolean anchored;
    private double anchorX;
    private double anchorZ;
    private long anchorTick;

    /** The streaming state of one layer group (0 low, 1 mid, 2 high). */
    public SkyTileGrid(int group) {
        this.group = clampGroup(group);
    }

    /** The layer group of this grid. */
    public int group() {
        return group;
    }

    /** The field range in blocks for a Cloud Distance in chunks: {@code 64 · cloudRange}. The default 128 gives 8,192. */
    public static double fieldRange(int cloudRangeChunks) {
        int c = cloudRangeChunks;
        if (c < 0 || c > MAX_CLOUD_RANGE_CHUNKS) {
            CLAMPED.incrementAndGet();
            c = Math.max(0, Math.min(MAX_CLOUD_RANGE_CHUNKS, c));
        }
        return c * BLOCKS_PER_CLOUD_CHUNK;
    }

    /** The closed-deck range for a field range: {@code min(2 · R_field, 16 km)}. */
    public static double deckRange(double fieldRange) {
        return Math.min(2.0 * sanitizeRange(fieldRange), DECK_RANGE_CAP);
    }

    /** The tile index holding a cloud-space coordinate: {@code floor(c / 768)}, kept within the 31-bit range. */
    public static int tileIndex(double coordinate) {
        if (Double.isNaN(coordinate)) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        double index = Math.floor(coordinate / TILE);
        if (index < -MAX_INDEX) {
            CLAMPED.incrementAndGet();
            return -MAX_INDEX;
        }
        if (index > MAX_INDEX - 1) {
            CLAMPED.incrementAndGet();
            return MAX_INDEX - 1;
        }
        return (int) index;
    }

    /** The tile holding a cloud-space point in a group. */
    public static TileKey tileOf(int group, double x, double z) {
        return new TileKey(clampGroup(group), tileIndex(x), tileIndex(z));
    }

    /** The horizontal distance in blocks from {@code (x, z)} to the tile's footprint (zero inside it). */
    public static double horizontalDistance(TileKey key, double x, double z) {
        double minX = key.tx() * (double) TILE;
        double minZ = key.tz() * (double) TILE;
        double dx = gap(x, minX, minX + TILE);
        double dz = gap(z, minZ, minZ + TILE);
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * The 3D distance in blocks from the camera {@code (x, y, z)} to the tile's box: its footprint and the vertical band
     * {@code [minY, maxY]} the caller gives for the tile's content (zero inside the box).
     */
    public static double distance3(TileKey key, double x, double y, double z, double minY, double maxY) {
        double minX = key.tx() * (double) TILE;
        double minZ = key.tz() * (double) TILE;
        double dx = gap(x, minX, minX + TILE);
        double dz = gap(z, minZ, minZ + TILE);
        double dy = gap(y, Math.min(minY, maxY), Math.max(minY, maxY));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * A stable 64-bit id of a tile: group in bits 62 and 63, {@code tx} in bits 31 to 61 and {@code tz} in bits 0 to 30.
     * Distinct tiles of the three groups get distinct ids, for every index the grid can hold.
     */
    public static long id(TileKey key) {
        return ((long) key.group() & 3L) << 62
                | ((long) key.tx() & 0x7FFF_FFFFL) << 31
                | ((long) key.tz() & 0x7FFF_FFFFL);
    }

    /**
     * Every tile of a group whose nearest point lies within the outer range (the largest of the three), exactly once,
     * sorted nearest first. Each entry's ring follows its distance: FIELD up to {@code fieldRange}, then DECK up to
     * {@code deckRange}, then STORM. Ranges are clamped to {@link #MAX_RANGE} and counted.
     */
    public static List<Entry> coverage(int group, double cx, double cz,
                                       double fieldRange, double deckRange, double stormRange) {
        double f = sanitizeRange(fieldRange);
        double dk = sanitizeRange(deckRange);
        double s = sanitizeRange(stormRange);
        double outer = Math.max(f, Math.max(dk, s));
        int g = clampGroup(group);
        int x0 = tileIndex(cx - outer);
        int x1 = tileIndex(cx + outer);
        int z0 = tileIndex(cz - outer);
        int z1 = tileIndex(cz + outer);
        List<Entry> out = new ArrayList<>();
        for (int tx = x0; tx <= x1; tx++) {
            for (int tz = z0; tz <= z1; tz++) {
                TileKey key = new TileKey(g, tx, tz);
                double d = horizontalDistance(key, cx, cz);
                if (d > outer) {
                    continue;
                }
                Ring ring = d <= f ? Ring.FIELD : d <= dk ? Ring.DECK : Ring.STORM;
                out.add(new Entry(key, d, ring));
            }
        }
        out.sort(ORDER);
        return out;
    }

    /** Whether the visible set must be recomputed: the camera moved {@link #RECOMPUTE_BLOCKS} or more, or
     *  {@link #RECOMPUTE_TICKS} ticks passed, since the last {@link #refresh}. A time that went back also counts. */
    public boolean due(double cx, double cz, long tick) {
        if (!anchored) {
            return true;
        }
        double dx = cx - anchorX;
        double dz = cz - anchorZ;
        if (dx * dx + dz * dz >= RECOMPUTE_BLOCKS * RECOMPUTE_BLOCKS) {
            return true;
        }
        return tick < anchorTick || tick - anchorTick >= RECOMPUTE_TICKS;
    }

    /**
     * Recomputes the visible set around the camera: marks every covered tile seen at {@code tick}, queues the tiles not yet
     * handed to a builder (nearest first, bounded), and drops queued tiles that left the coverage. Returns the coverage.
     */
    public List<Entry> refresh(double cx, double cz, long tick,
                               double fieldRange, double deckRange, double stormRange) {
        List<Entry> cover = coverage(group, cx, cz, fieldRange, deckRange, stormRange);
        Set<TileKey> covered = new HashSet<>(cover.size() * 2);
        for (Entry e : cover) {
            covered.add(e.key());
            seen.put(e.key(), tick);
            if (!handedOff.contains(e.key())) {
                queue.offer(e);
            }
        }
        queue.removeIf(e -> !covered.contains(e.key()));
        anchored = true;
        anchorX = cx;
        anchorZ = cz;
        anchorTick = tick;
        return cover;
    }

    /** The nearest pending tile, handed to a builder (removed from the queue), or null when none is pending. */
    public Entry nextToBuild() {
        Entry e = queue.poll();
        if (e != null) {
            handedOff.add(e.key());
        }
        return e;
    }

    /** A builder failed: the tile may be queued again by the next {@link #refresh}. */
    public void markUnbuilt(TileKey key) {
        handedOff.remove(key);
    }

    /**
     * Tiles unseen for {@link #UNSEEN_TICKS} ticks at {@code tick}: forgotten here, and returned so their buffers can be
     * freed. The list is sorted by group, tx, tz; it never reflects the iteration order of the internal map.
     */
    public List<TileKey> expire(long tick) {
        List<TileKey> gone = new ArrayList<>();
        Iterator<Map.Entry<TileKey, Long>> it = seen.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<TileKey, Long> e = it.next();
            if (tick - e.getValue() >= UNSEEN_TICKS) {
                it.remove();
                handedOff.remove(e.getKey());
                gone.add(e.getKey());
            }
        }
        gone.sort(KEY_ORDER);
        return gone;
    }

    /** Forgets every tile and pending build (a level, source or dimension change). */
    public void clear() {
        seen.clear();
        handedOff.clear();
        queue.clear();
        anchored = false;
    }

    /** Tiles seen within the expiry window. */
    public int residentCount() {
        return seen.size();
    }

    /** Tiles waiting for a builder. Never more than {@link #QUEUE_CAPACITY}. */
    public int pendingCount() {
        return queue.size();
    }

    /** Tiles handed to a builder and not yet expired or failed. */
    public int handedOffCount() {
        return handedOff.size();
    }

    /** The queue itself, for its counters. */
    public BuildQueue queue() {
        return queue;
    }

    /** Process-wide count of clamped inputs (ranges, coordinates, groups and Cloud Distance). */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    /**
     * A bounded queue of tile entries, nearest first. Offering to a full queue keeps the nearest {@code capacity} entries:
     * a nearer entry evicts the farthest, and an entry no nearer than the farthest is rejected. An offer for a key already
     * queued replaces its distance. Counts rejections and evictions.
     */
    public static final class BuildQueue {
        private final int capacity;
        private final TreeSet<Entry> order = new TreeSet<>(ORDER);
        private final Map<TileKey, Entry> byKey = new HashMap<>();
        private long rejected;
        private long evicted;

        /** A queue holding at most {@code capacity} entries (at least 1). */
        public BuildQueue(int capacity) {
            this.capacity = Math.max(1, capacity);
        }

        /** Offers an entry. Returns true if it is queued afterwards. */
        public boolean offer(Entry entry) {
            Entry old = byKey.remove(entry.key());
            if (old != null) {
                order.remove(old);
            }
            if (order.size() >= capacity) {
                Entry farthest = order.last();
                if (ORDER.compare(entry, farthest) >= 0) {
                    rejected++;
                    return false;
                }
                order.remove(farthest);
                byKey.remove(farthest.key());
                evicted++;
            }
            order.add(entry);
            byKey.put(entry.key(), entry);
            return true;
        }

        /** Removes and returns the nearest entry, or null when empty. */
        public Entry poll() {
            Entry e = order.pollFirst();
            if (e != null) {
                byKey.remove(e.key());
            }
            return e;
        }

        /** Removes every entry matching the predicate. Returns how many were removed. */
        public int removeIf(Predicate<Entry> predicate) {
            int removed = 0;
            Iterator<Entry> it = order.iterator();
            while (it.hasNext()) {
                Entry e = it.next();
                if (predicate.test(e)) {
                    it.remove();
                    byKey.remove(e.key());
                    removed++;
                }
            }
            return removed;
        }

        public int size() {
            return order.size();
        }

        public int capacity() {
            return capacity;
        }

        /** Offers refused because the queue was full of nearer entries. */
        public long rejected() {
            return rejected;
        }

        /** Entries pushed out by a nearer offer. */
        public long evicted() {
            return evicted;
        }

        public void clear() {
            order.clear();
            byKey.clear();
        }
    }

    private static double gap(double v, double lo, double hi) {
        if (v < lo) {
            return lo - v;
        }
        if (v > hi) {
            return v - hi;
        }
        return 0.0;
    }

    private static double sanitizeRange(double range) {
        if (Double.isNaN(range) || range < 0) {
            CLAMPED.incrementAndGet();
            return 0.0;
        }
        if (range > MAX_RANGE) {
            CLAMPED.incrementAndGet();
            return MAX_RANGE;
        }
        return range;
    }

    private static int clampGroup(int group) {
        if (group < 0 || group >= GROUPS) {
            CLAMPED.incrementAndGet();
            return Math.max(0, Math.min(GROUPS - 1, group));
        }
        return group;
    }
}
