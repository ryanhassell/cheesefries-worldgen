package org.realisticworldgen.client.clouds;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-object level of detail (CLOUD-RENDERER.md 1.4), shared by every style. The level of a tile, a cumulus cloud or a
 * storm is the smallest {@code n} whose cell {@code c(n)} still covers at least {@code k} pixels at the object's nearest
 * point, at the screen height and field of view in use. Equivalently, level {@code n} is valid while the distance is at
 * most its switch distance {@code D(n) = c(n)·P / k}, where {@code P = (lines / 2) / tan(fov / 2)} is the number of pixels
 * one block covers at unit distance.
 *
 * <p>Hysteresis: an object moves to a coarser level when its distance passes {@code D(L)}, and back to a finer level only
 * when the distance falls to {@link #HYSTERESIS} (0.9) of the finer level's switch distance. A distance jittering by
 * ±10 % around a switch distance therefore never flips the level back and forth. State is kept per object id, and an
 * object is never split across levels: one call gives one level.
 *
 * <p>Storms use the same table one level coarser than their cumulus level ({@link #stormLevel}), so a stretched storm
 * still covers its pixels. Distances and screen values are clamped and counted, never thrown on; see
 * {@link #clampedInputs()}. Render thread only (the map is not synchronised).
 */
public final class LodPolicy {
    /** Back-off factor of the hysteresis: a finer level needs the distance at or below this fraction of its switch distance. */
    public static final double HYSTERESIS = 0.9;
    /** A storm uses this many levels coarser than its cumulus level for the same distance. */
    public static final int STORM_EXTRA_LEVELS = 1;
    /** The screen height and field of view the distances are tuned for (1080 lines, 70 degrees). */
    public static final int DEFAULT_SCREEN_LINES = 1080;
    public static final double DEFAULT_FOV_DEGREES = 70.0;

    private static final int MAX_LINES = 16_384;
    private static final double MIN_FOV_DEGREES = 1.0;
    private static final double MAX_FOV_DEGREES = 179.0;
    /** A distance beyond this many blocks is clamped to it (also covers +infinity). */
    public static final double MAX_DISTANCE = 1.0e9;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private final StyleLodTable table;
    private final double pixelsPerBlockAtUnit;
    private final Map<Long, Integer> levels = new HashMap<>();

    /** A policy for one style at the given screen height and field of view. */
    public LodPolicy(StyleLodTable table, int screenLines, double fovDegrees) {
        if (table == null) {
            CLAMPED.incrementAndGet();
            this.table = StyleLodTable.A;
        } else {
            this.table = table;
        }
        this.pixelsPerBlockAtUnit = pixelsPerBlockAtUnit(screenLines, fovDegrees);
    }

    /**
     * Pixels one block covers at unit distance: {@code (lines / 2) / tan(fov / 2)}. Lines outside 1..16,384 and a field of
     * view outside 1..179 degrees (or not a number) are clamped and counted.
     */
    public static double pixelsPerBlockAtUnit(int screenLines, double fovDegrees) {
        int lines = screenLines;
        if (lines < 1 || lines > MAX_LINES) {
            CLAMPED.incrementAndGet();
            lines = Math.max(1, Math.min(MAX_LINES, lines));
        }
        double fov = fovDegrees;
        if (Double.isNaN(fov)) {
            CLAMPED.incrementAndGet();
            fov = DEFAULT_FOV_DEGREES;
        } else if (fov < MIN_FOV_DEGREES || fov > MAX_FOV_DEGREES) {
            CLAMPED.incrementAndGet();
            fov = Math.max(MIN_FOV_DEGREES, Math.min(MAX_FOV_DEGREES, fov));
        }
        return (lines / 2.0) / StrictMath.tan(StrictMath.toRadians(fov) / 2.0);
    }

    /** The style table this policy uses. */
    public StyleLodTable table() {
        return table;
    }

    /** Pixels one block covers at unit distance for this policy. */
    public double pixelsPerBlockAtUnit() {
        return pixelsPerBlockAtUnit;
    }

    /** The switch distance of a level in blocks: the distance at which its cell covers exactly {@code k} pixels. */
    public double switchDistance(int level) {
        int n = Math.max(0, Math.min(table.maxLevel(), level));
        return table.cellSize(n) * pixelsPerBlockAtUnit / table.pixelsRequired();
    }

    /**
     * The smallest level whose cell covers at least {@code k} pixels at {@code distance}, with no hysteresis. Beyond the
     * switch distance of the coarsest level, that coarsest level is returned.
     */
    public int levelAt(double distance) {
        double d = sanitize(distance);
        int max = table.maxLevel();
        for (int n = 0; n < max; n++) {
            if (d <= switchDistance(n)) {
                return n;
            }
        }
        return max;
    }

    /**
     * The level of object {@code id} at its nearest distance, with hysteresis against the object's previous level. The
     * first call for an id gives {@link #levelAt}. Clamps and counts a bad distance.
     */
    public int update(long id, double distance) {
        double d = sanitize(distance);
        Integer previous = levels.get(id);
        int level = previous == null ? levelAt(d) : hysteresis(previous, d);
        levels.put(id, level);
        return level;
    }

    /** The level of a storm whose cumulus level at the same distance is {@code cumulusLevel}: one coarser, capped. */
    public int stormLevel(int cumulusLevel) {
        int n = Math.max(0, cumulusLevel);
        return Math.min(table.maxLevel(), n + STORM_EXTRA_LEVELS);
    }

    /** The last level given to an object, or -1 if it has none. */
    public int levelOf(long id) {
        Integer level = levels.get(id);
        return level == null ? -1 : level;
    }

    /** Forgets an object: its next {@link #update} starts without hysteresis. */
    public void forget(long id) {
        levels.remove(id);
    }

    /** Forgets every object (a level change, or a style switch). */
    public void clear() {
        levels.clear();
    }

    /** The number of objects with a remembered level. */
    public int size() {
        return levels.size();
    }

    /** Process-wide count of clamped inputs (distances, screen values, field of view and a null table). */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private int hysteresis(int previous, double d) {
        int max = table.maxLevel();
        int level = Math.max(0, Math.min(max, previous));
        while (level > 0 && d <= HYSTERESIS * switchDistance(level - 1)) {
            level--;
        }
        while (level < max && d > switchDistance(level)) {
            level++;
        }
        return level;
    }

    private static double sanitize(double distance) {
        if (Double.isNaN(distance) || distance < 0) {
            CLAMPED.incrementAndGet();
            return 0.0;
        }
        if (distance > MAX_DISTANCE) {
            CLAMPED.incrementAndGet();
            return MAX_DISTANCE;
        }
        return distance;
    }
}
