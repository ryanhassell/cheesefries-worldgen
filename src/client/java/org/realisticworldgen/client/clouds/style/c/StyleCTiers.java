package org.realisticworldgen.client.clouds.style.c;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * CR18: style C's per-object voxel tiers (CLOUD-RENDERER.md 1.4 "LOD choice is per object, never per ring", 1.9 "per-object
 * tier hand-over by stepped opacity"). The march's walk still steps by ray distance (4 blocks to 600, doubling at
 * {@code 600 · 2^n}), but every cumulus record and every storm part is sampled on <b>its own</b> voxel grid: the march
 * snaps the sample point to the centre of the object's voxel of its tier, in the walk's anchor frame, and uses that
 * width as the footprint. So an object straddling a shell is drawn at one voxel size, never with a seam through it.
 *
 * <h2>Rule</h2>
 * A cumulus record's tier is the walk's voxel width at its <b>farthest</b> point ({@link #needed}), so the walk's voxels
 * inside it are never coarser than its own: each walk voxel lies inside one of the record's voxels. The choice is held
 * between decisions with the design's hysteresis: up as soon as the farthest point (plus {@link #MARGIN} of camera motion
 * before the next decision) needs it, down only at {@link #HYSTERESIS} of the lower shell.
 *
 * <p>A <b>storm part</b> (tower with its flank line, anvil) can be kilometres wide, so its tier comes from its
 * <b>nearest</b> point ({@link #chooseNear}, design 1.4) and the march samples it at {@code max(tier, walk voxel)}: the
 * near side is never coarser than the walk's voxel there (a storm whose anvil is overhead keeps 4-block detail under it),
 * and the far side falls back to the walk's own voxel instead of being drawn on the coarse voxels of its farthest point.
 *
 * <h2>Hand-over</h2>
 * When an object's tier changes, the old and the new voxelisations are drawn together with stepped opacity
 * ({@link #weightOld}): the old at 2/3 and the new at 1/3, then the old at 1/3 and the new at 2/3, then the new alone. One
 * phase lasts at least {@code stepTicks} (the caller's: a record's phase advances with the 20-tick field pack, a storm's
 * every {@link #STORM_STEP_TICKS} ticks). A change asked for during a hand-over waits until it has finished.
 *
 * <h2>Code</h2>
 * A tier state travels to the shader as one float ({@link #code}): {@code new + 8 old + 64 phase}, the widths as
 * {@code 1 + log2(width / 4)} (1 to 6); 0 is "no tier", which the march samples at the walk's own voxel (CR17's per-ray
 * rule). Records carry it in {@code t1.y} plus {@link #RECORD_OFFSET} (the reference's layer-top slot, which the game
 * never uses: the offset keeps any reference-mode reader's {@code y > layerTop + 2} gate open); storms in their tier
 * texel.
 *
 * <p>Pure: {@code java.*} only. Not thread-safe: one book per thread of use (the records' on the pack worker, one job at a
 * time; the storms' on the render thread). Nothing here throws on a numeric range: a non-finite distance asks for the
 * coarsest tier.
 */
public final class StyleCTiers {
    /** Voxel widths: 4 blocks at index 0 to 128 at index 5. */
    public static final int TIERS = 6;
    /** The finest voxel's width, and the distance up to which it serves (the walk's first shell). */
    public static final double FINEST = 4, FIRST_SHELL = 600;
    /** Switch down only when the farthest point is within this share of the lower shell. */
    public static final double HYSTERESIS = 0.9;
    /** Blocks of camera motion between two decisions that the up switch already covers. */
    public static final double MARGIN = 64;
    /** A storm's hand-over phase lasts this many ticks; a record's lasts one field pack. */
    public static final long STORM_STEP_TICKS = 10;
    /** Added to a record's code in {@code t1.y}. */
    public static final float RECORD_OFFSET = 60_000f;

    /** One object's state: tier index, previous index, hand-over phase (0 settled, 1 and 2), the phase's start. */
    private static final class State {
        int tier;
        int old;
        int phase;
        double since;
        long seen;
    }

    private final Map<Long, State> book = new HashMap<>();
    private long generation;

    /** The walk's voxel index at a ray distance: the smallest {@code n} with {@code d <= 600 · 2^n}, at most 5. */
    public static int needed(double d) {
        if (!(d <= FIRST_SHELL)) {
            if (!Double.isFinite(d)) {
                return TIERS - 1;
            }
            int n = 0;
            double shell = FIRST_SHELL;
            while (d > shell && n < TIERS - 1) {
                n++;
                shell *= 2;
            }
            return n;
        }
        return 0;
    }

    /** The voxel width of tier index {@code n}. */
    public static double width(int n) {
        return FINEST * (1 << Math.max(0, Math.min(TIERS - 1, n)));
    }

    /**
     * The tier an object at farthest distance {@code d} should have, holding {@code current} (-1 for a new object) with
     * the hysteresis: up as soon as {@code d + MARGIN} needs a coarser voxel, down only to what {@code (d + MARGIN) / 0.9}
     * needs.
     */
    public static int choose(int current, double d) {
        int up = needed(d + MARGIN);
        if (current < 0 || up > current) {
            return up;
        }
        int down = needed((d + MARGIN) / HYSTERESIS);
        return Math.min(current, down);
    }

    /**
     * CR18 fix round 2: the tier a <b>storm part</b> at nearest distance {@code d} should have (design 1.4: the object's
     * nearest point). The walk samples the part at {@code max(tier, walk voxel)}, so the far side of a kilometre-wide
     * anvil falls back to the walk's own voxel and the near side is drawn on the finest voxel the walk has there. Up
     * (finer) as soon as {@code d - MARGIN} needs it (the camera may come closer before the next decision); down
     * (coarser) only to what {@code 0.9 (d - MARGIN)} needs, so the tier is never coarser than the walk's voxel at the
     * nearest point.
     */
    public static int chooseNear(int current, double d) {
        double dm = Double.isFinite(d) ? Math.max(0, d - MARGIN) : Double.POSITIVE_INFINITY;
        int want = needed(dm);
        if (current < 0 || want < current) {
            return want;
        }
        return Math.max(current, needed(dm * HYSTERESIS));
    }

    /**
     * The nearest distance from a camera to a vertical cylinder (centre, horizontal radius, heights): 0 inside it. A
     * conservative bound for a storm part, whose real shape (an anvil box, bubbles, a flank line) lies inside it.
     */
    public static double nearest(double camX, double camY, double camZ, double cx, double cz, double radius, double y0,
                                 double y1) {
        double h = Math.max(0, Math.hypot(cx - camX, cz - camZ) - Math.max(0, radius));
        double v = !Double.isFinite(camY) ? 0 : Math.max(0, Math.max(Math.min(y0, y1) - camY, camY - Math.max(y0, y1)));
        double d = Math.hypot(h, v);
        return Double.isNaN(d) ? Double.POSITIVE_INFINITY : d;
    }

    /** The farthest distance from a camera to a vertical cylinder (centre, horizontal radius, heights). */
    public static double farthest(double camX, double camY, double camZ, double cx, double cz, double radius, double y0,
                                  double y1) {
        double h = Math.hypot(cx - camX, cz - camZ) + Math.max(0, radius);
        double v = Double.isFinite(camY) ? Math.max(Math.abs(y0 - camY), Math.abs(y1 - camY)) : 0;
        return Math.hypot(h, v);
    }

    /** Starts one round of decisions (a pack, a frame): objects not updated in it are forgotten at {@link #end}. */
    public void begin() {
        generation++;
    }

    /**
     * Decides object {@code id} at farthest distance {@code d} and time {@code now} (ticks), advancing its hand-over by
     * one phase when the phase is at least {@code stepTicks} old, and returns its code.
     */
    public float update(long id, double d, double now, long stepTicks) {
        return update(id, d, now, stepTicks, false);
    }

    /**
     * {@link #update} for a storm part, decided on its <b>nearest</b> point ({@link #chooseNear}) at distance {@code d}
     * (CR18 fix round 2).
     */
    public float updateNear(long id, double d, double now, long stepTicks) {
        return update(id, d, now, stepTicks, true);
    }

    private float update(long id, double d, double now, long stepTicks, boolean near) {
        State s = book.get(id);
        if (s == null) {
            s = new State();
            s.tier = near ? chooseNear(-1, d) : choose(-1, d);
            s.old = s.tier;
            s.since = now;
            book.put(id, s);
        } else {
            if (s.phase > 0 && (now - s.since >= stepTicks || !Double.isFinite(now - s.since))) {
                s.phase = s.phase >= 2 ? 0 : s.phase + 1;
                s.since = now;
            }
            if (s.phase == 0) {
                int next = near ? chooseNear(s.tier, d) : choose(s.tier, d);
                if (next != s.tier) {
                    s.old = s.tier;
                    s.tier = next;
                    s.phase = 1;
                    s.since = now;
                }
            }
        }
        s.seen = generation;
        return code(s.tier, s.phase == 0 ? s.tier : s.old, s.phase);
    }

    /** Forgets the objects not updated since {@link #begin}. */
    public void end() {
        for (Iterator<State> it = book.values().iterator(); it.hasNext(); ) {
            if (it.next().seen != generation) {
                it.remove();
            }
        }
    }

    /** Objects in the book. */
    public int size() {
        return book.size();
    }

    /** The code of a state: tier index, previous index (both 0 to 5) and phase (0 to 2). */
    public static float code(int tier, int old, int phase) {
        int n = 1 + Math.max(0, Math.min(TIERS - 1, tier));
        int o = 1 + Math.max(0, Math.min(TIERS - 1, old));
        int p = Math.max(0, Math.min(2, phase));
        return n + 8 * o + 64 * p;
    }

    /** The width of a code's current tier, 0 for no tier. */
    public static double newWidth(double code) {
        int c = (int) Math.round(Double.isFinite(code) ? Math.max(0, Math.min(255, code)) : 0);
        int n = c & 7;
        return n == 0 ? 0 : width(n - 1);
    }

    /** The width of a code's previous tier, 0 for none. */
    public static double oldWidth(double code) {
        int c = (int) Math.round(Double.isFinite(code) ? Math.max(0, Math.min(255, code)) : 0);
        int o = (c >> 3) & 7;
        return o == 0 ? 0 : width(o - 1);
    }

    /** A code's hand-over phase (0 settled, 1, 2). */
    public static int phase(double code) {
        int c = (int) Math.round(Double.isFinite(code) ? Math.max(0, Math.min(255, code)) : 0);
        return Math.min(2, c >> 6);
    }

    /** The old voxelisation's weight in a phase: 0, 2/3, 1/3 (the new one's is the rest). */
    public static double weightOld(int phase) {
        return phase == 1 ? 2.0 / 3 : (phase == 2 ? 1.0 / 3 : 0);
    }

    /** A record's {@code t1.y} for a code. */
    public static float recordValue(float code) {
        return RECORD_OFFSET + code;
    }

    /** The code a record's {@code t1.y} carries (0 for none, such as the reference's layer tops). */
    public static double recordCode(double t1y) {
        double c = t1y - RECORD_OFFSET;
        return c >= 0.5 && c < 256 ? c : 0;
    }
}
