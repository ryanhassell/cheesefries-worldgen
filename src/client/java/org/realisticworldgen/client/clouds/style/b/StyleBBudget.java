package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;

import java.util.Locale;

/**
 * Style B's three self-limits (CLOUD-RENDERER.md 1.4, 2.3 and 2.5, task CR15), as a pure state machine the backend feeds once
 * per frame.
 *
 * <p><b>The 6 km rain cull.</b> Under steady rain the haze swallows the far sky, so style B builds and draws no tile beyond
 * {@link #RAIN_CULL_RANGE}: {@link #cullRange} caps the field and deck ranges, which the worker plans with and the objects
 * fade over (their last 15%). "Steady rain" is the rain intensity at the camera from {@link #RAIN_ON} (the intensity of a deck
 * raining 0.3 P0, scene S3, is 0.648), off again below {@link #RAIN_OFF}, so a shower at the threshold does not flicker the
 * far sky. The cap does not switch: {@link #ramp} moves it toward its target by {@link #RAMP_PER_TICK} of itself per tick
 * (at most one step a frame), so the range fade sweeps the edge inward block by block over about seven seconds, and the
 * tiles it passes have faded out before the worker stops planning them (design 1.9: nothing pops). A fade level changes by
 * at most {@code RAMP_PER_TICK / 0.15}, about 1/21, between two frames (under 1/16 with the 1/64 snap of fade levels). When
 * the cull lifts, the cap grows back the same way and the far ring it uncovers is built as a first build (with the grace).
 * The first reading, and the one after a source change, takes the target at once: nothing is on screen yet to pop. Storms
 * are objects, not tiles: they are never culled.
 *
 * <p><b>Memory pressure, from the outside in</b> (design 1.4's order). When the meshes style B holds pass
 * {@link #PRESSURE_ON} of the budget for {@link #PRESSURE_HOLD_TICKS} (2 s), {@link #pressure} rises by one: the mesher
 * then hands the outermost ring of voxel deck parts to style A's mesher (level 3, 2.4 to 6 km, first; then level 2), which
 * holds a fraction of the bytes. After each rise the tiles rebuild on their own schedule, so the next reading waits
 * {@link #PRESSURE_SETTLE_TICKS}. Pressure falls by one again only after {@link #PRESSURE_RELEASE_TICKS} under
 * {@link #PRESSURE_OFF} of the budget, so it does not swing.
 *
 * <p><b>The memory budget and the Detail step-down.</b> When, with the pressure spent ({@link #MAX_PRESSURE} and settled),
 * the meshes still exceed {@link #VRAM_BUDGET} (48 MB), or more than {@link #BACKLOG_TILES} tiles and storms in range have
 * never been built, continuously for {@link #HOLD_TICKS} (10 s), Detail steps down once (High to Medium, Medium to Low) and
 * the meshes rebuild coarser. If the same holds again after that (or Detail was already Low), {@link #fallbackReason} says
 * why, and the style router (CR20) switches the effective style to A with a toast. Choosing a Detail again resets all of it,
 * so "choosing the option again retries" (design 3.1).
 *
 * <p>Both limits count only after a {@link #GRACE_TICKS} grace from the start, a source change, a step or the end of the
 * rain cull, because a sky being built for the first time is not a worker falling behind, and a sky being rebuilt coarser
 * still holds its finer meshes until each is replaced. Dissolves briefly hold two meshes of one object; the hold times keep
 * them from tripping the budget.
 *
 * <p>Pure, render thread only. Bad numbers (a NaN rain, a negative byte count, a clock going back) are treated as harmless
 * values, never thrown on.
 */
public final class StyleBBudget {
    /** The memory budget of style B's meshes, in bytes (design 2.3: 48 MB). */
    public static final long VRAM_BUDGET = 48L * 1024 * 1024;
    /** Tiles and storms in range never built, above which the worker counts as behind (design 2.3: 64). */
    public static final int BACKLOG_TILES = 64;
    /** How long either limit must hold before it acts: 10 s. */
    public static final long HOLD_TICKS = 200;
    /** No backlog is counted for this long after a start, a source change or a step: 30 s. */
    public static final long GRACE_TICKS = 600;
    /** Tiles beyond this many blocks are culled under steady rain (design 2.3). */
    public static final double RAIN_CULL_RANGE = 6_000;
    /** Rain intensity at the camera from which the cull is on, and below which it is off again. */
    public static final double RAIN_ON = 0.6, RAIN_OFF = 0.5;
    /** The cull's cap moves by this fraction of itself per tick, at most one step a frame: 16 km to 6 km in about 7 s. */
    public static final double RAMP_PER_TICK = 0.007;
    /** Fractions of {@link #VRAM_BUDGET} above which the pressure rises, and below which it may fall again. */
    public static final double PRESSURE_ON = 0.85, PRESSURE_OFF = 0.5;
    /** The most pressure: level-3 and then level-2 deck parts meshed by A. */
    public static final int MAX_PRESSURE = 2;
    /** How long the meshes must stay over {@link #PRESSURE_ON} before the pressure rises: 2 s. */
    public static final long PRESSURE_HOLD_TICKS = 40;
    /** After a change of pressure the tiles rebuild on their own schedule (up to 15 s apart): the next reading waits 20 s. */
    public static final long PRESSURE_SETTLE_TICKS = 400;
    /** How long the meshes must stay under {@link #PRESSURE_OFF} before the pressure falls: 30 s. */
    public static final long PRESSURE_RELEASE_TICKS = 600;

    private static final long NONE = Long.MIN_VALUE;

    private CloudDetail chosen;
    private boolean stepped;
    private String fallback;
    private long overSince = NONE;
    private long graceUntil = NONE;
    private boolean rainCull;
    private long steps;
    private double cap = Double.POSITIVE_INFINITY;
    private long rampTick = NONE;
    private int pressure;
    private long pressureOverSince = NONE, pressureUnderSince = NONE, pressureSettleUntil = NONE;
    private long pressureRises;

    /**
     * The Detail style B builds at for the chosen one: one step coarser after a step-down (Low stays Low). Choosing another
     * Detail resets the step, the pressure and the fallback.
     */
    public CloudDetail effective(CloudDetail chosenDetail) {
        CloudDetail c = chosenDetail == null ? CloudDetail.MEDIUM : chosenDetail;
        if (c != chosen) {
            chosen = c;
            stepped = false;
            fallback = null;
            overSince = NONE;
            graceUntil = NONE;
            resetPressure();
        }
        return stepped ? down(c) : c;
    }

    /** One Detail coarser: High to Medium, Medium and Low to Low. */
    public static CloudDetail down(CloudDetail d) {
        return d == CloudDetail.HIGH ? CloudDetail.MEDIUM : CloudDetail.LOW;
    }

    /**
     * Starts (or restarts, on a source change) the backlog grace at {@code tick}; the pressure and the cull's ramp start
     * over (no mesh of the old source is left on screen).
     */
    public void restart(long tick) {
        graceUntil = tick + GRACE_TICKS;
        overSince = NONE;
        resetPressure();
        rampTick = NONE;
    }

    private void resetPressure() {
        pressure = 0;
        pressureOverSince = NONE;
        pressureUnderSince = NONE;
        pressureSettleUntil = NONE;
    }

    /**
     * One frame's reading: the bytes of style B's meshes and the never-built objects in range ({@code holes}). Raises or
     * lowers the {@link #pressure} first; returns true when it stepped Detail down this call (the backend then rebuilds
     * everything at the new Detail).
     */
    public boolean update(long tick, long heldBytes, int holes) {
        if (fallback != null) {
            return false;
        }
        if (graceUntil == NONE) {
            graceUntil = tick + GRACE_TICKS;
        }
        updatePressure(tick, heldBytes);
        boolean settled = tick >= graceUntil;
        // The Detail step comes only after the pressure has done what it can (design 1.4: from the outside in first).
        boolean spent = pressure >= MAX_PRESSURE && (pressureSettleUntil == NONE || tick >= pressureSettleUntil);
        boolean memory = heldBytes > VRAM_BUDGET && settled && spent;
        boolean backlog = holes > BACKLOG_TILES && settled;
        if (!memory && !backlog) {
            overSince = NONE;
            return false;
        }
        if (overSince == NONE || tick < overSince) {
            overSince = tick;
            return false;
        }
        if (tick - overSince < HOLD_TICKS) {
            return false;
        }
        CloudDetail current = chosen == null ? CloudDetail.MEDIUM : chosen;
        if (!stepped && current != CloudDetail.LOW) {
            stepped = true;
            steps++;
            overSince = NONE;
            graceUntil = tick + GRACE_TICKS;
            // The coarser Detail rebuilds everything: its own pressure starts from none.
            resetPressure();
            return true;
        }
        fallback = memory
                ? String.format(Locale.ROOT, "style B needed %.1f MB of cloud meshes, over its %d MB budget",
                        heldBytes / (1024.0 * 1024.0), VRAM_BUDGET / (1024 * 1024))
                : String.format(Locale.ROOT, "the cloud worker could not keep up: %d tiles never built", holes);
        return false;
    }

    private void updatePressure(long tick, long heldBytes) {
        if (pressureSettleUntil != NONE) {
            if (tick + PRESSURE_SETTLE_TICKS < pressureSettleUntil) {
                pressureSettleUntil = tick + PRESSURE_SETTLE_TICKS; // the clock went back
            }
            if (tick < pressureSettleUntil) {
                return;
            }
        }
        boolean over = heldBytes > PRESSURE_ON * VRAM_BUDGET;
        boolean under = heldBytes < PRESSURE_OFF * VRAM_BUDGET;
        if (over && pressure < MAX_PRESSURE) {
            pressureUnderSince = NONE;
            if (pressureOverSince == NONE || tick < pressureOverSince) {
                pressureOverSince = tick;
            } else if (tick - pressureOverSince >= PRESSURE_HOLD_TICKS) {
                pressure++;
                pressureRises++;
                pressureOverSince = NONE;
                pressureSettleUntil = tick + PRESSURE_SETTLE_TICKS;
            }
        } else if (under && pressure > 0) {
            pressureOverSince = NONE;
            if (pressureUnderSince == NONE || tick < pressureUnderSince) {
                pressureUnderSince = tick;
            } else if (tick - pressureUnderSince >= PRESSURE_RELEASE_TICKS) {
                pressure--;
                pressureUnderSince = NONE;
                pressureSettleUntil = tick + PRESSURE_SETTLE_TICKS;
            }
        } else {
            pressureOverSince = NONE;
            pressureUnderSince = NONE;
        }
    }

    /** Why style B should give way to style A, or null while it holds its budget. */
    public String fallbackReason() {
        return fallback;
    }

    /** Whether Detail has been stepped down. */
    public boolean stepped() {
        return stepped;
    }

    /** Step-downs since construction. */
    public long steps() {
        return steps;
    }

    /** The memory pressure, 0 to {@link #MAX_PRESSURE}: how many outer rings of voxel deck parts style A meshes. */
    public int pressure() {
        return pressure;
    }

    /** Times the pressure has risen since construction. */
    public long pressureRises() {
        return pressureRises;
    }

    /** Feeds the rain intensity at the camera (0 to 1) and returns whether the 6 km cull is on. NaN reads as no rain. */
    public boolean rain(double intensity) {
        double r = Double.isNaN(intensity) ? 0 : intensity;
        if (rainCull) {
            rainCull = r >= RAIN_OFF;
        } else {
            rainCull = r >= RAIN_ON;
        }
        return rainCull;
    }

    /** Whether the cull is on (its cap may still be moving: see {@link #cullCap}). */
    public boolean rainCull() {
        return rainCull;
    }

    /**
     * Moves the cull's cap one step toward its target at {@code tick} (once per frame, before {@link #cullRange}):
     * {@code widest} is the widest tile range in use (the deck range), where a shrinking cap starts and a growing one ends.
     * At most one step per frame, so a frame after a stall moves the edge no further than any other.
     */
    public void ramp(long tick, double widest) {
        double w = Double.isFinite(widest) ? Math.max(widest, RAIN_CULL_RANGE) : RAIN_CULL_RANGE;
        if (rampTick == NONE) {
            rampTick = tick;
            cap = rainCull ? RAIN_CULL_RANGE : Double.POSITIVE_INFINITY;
            return;
        }
        if (tick <= rampTick) {
            rampTick = Math.min(rampTick, tick);
            return;
        }
        rampTick = tick;
        if (rainCull) {
            double from = Math.min(cap, w);
            cap = Math.max(RAIN_CULL_RANGE, from * (1 - RAMP_PER_TICK));
        } else if (cap != Double.POSITIVE_INFINITY) {
            cap *= 1 + RAMP_PER_TICK;
            if (cap >= w) {
                cap = Double.POSITIVE_INFINITY;
            }
            // The far ring the cap uncovers is built for the first time: its never-built tiles are not a backlog.
            graceUntil = Math.max(graceUntil, tick + GRACE_TICKS);
        }
    }

    /** The cull's current cap, in blocks: infinite when nothing is culled, {@link #RAIN_CULL_RANGE} once the ramp is in. */
    public double cullCap() {
        return cap;
    }

    /** A field or deck range under the cull: capped at the ramped {@link #cullCap}. */
    public double cullRange(double range) {
        return Math.min(range, cap);
    }
}
