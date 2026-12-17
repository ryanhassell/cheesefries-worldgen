package org.realisticworldgen.client;

import org.realisticworldgen.fabric.RiverCurrentPackets;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.planet.RiverFlowLaw.SpeedClass;

/**
 * RAPIDS-SPEED RS-3: the pure rules of the river water look. Which speed-class sprite a river cell draws, how the class
 * frays over a boundary (a deterministic per-cell dither, because the chunk mesher is stateless and cannot use the 6 %
 * hysteresis of {@link SpeedClass#of(double, SpeedClass)}), how far the water tint is lightened toward white, and when a
 * resent column needs its chunk section re-meshed. No game state; {@link RiverWaterRender} wires it to the fluid renderer.
 */
public final class RiverWaterLook {
    private RiverWaterLook() {}

    /** Half-width of the dithered hand-over around every class boundary, as a fraction of the boundary speed. */
    public static final double BAND = 0.12;
    /** Tint lightening toward white by class ordinal STILL..TORRENT: the fast three read as whitewater. */
    public static final double[] WHITEN = {0, 0, 0, 0, .12, .35, .55};
    /** Vanilla's own sprites: still water (off river only) and the flowing sprite (the rejected-slow-sprites fallback). */
    public static final String WATER_STILL = "minecraft:block/water_still";
    public static final String WATER_FLOW = "minecraft:block/water_flow";
    private static final String NS = "realistic_worldgen:block/";

    /** Smooth Hermite step, 0 below {@code lo}, 1 above {@code hi}. */
    static double smoothstep(double lo, double hi, double x) {
        double t = Math.clamp((x - lo) / (hi - lo), 0.0, 1.0);
        return t * t * (3 - 2 * t);
    }

    /** A fixed integer hash of the cell, uniform on [0,1). The same cell always gives the same value, so a re-mesh never flickers. */
    public static double hash01(int x, int z) {
        int h = x * 0x27d4eb2d ^ z * 0x165667b1;
        h ^= h >>> 15; h *= 0x85ebca6b;
        h ^= h >>> 13; h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return (h >>> 8) / (double) (1 << 24);
    }

    /**
     * The class this cell draws: {@link SpeedClass#of(double)} far from a boundary, and within {@link #BAND} either side of
     * a boundary {@code b} the upper class with probability {@code smoothstep(b(1-BAND), b(1+BAND), speed)}, decided by the
     * cell's own hash. Bands of different boundaries never overlap, so the class is the number of boundaries whose upper
     * share beats the hash.
     */
    public static int cellClass(double speed, int x, int z) {
        if(!(speed >= 0)) return 0;
        double h = hash01(x, z);
        SpeedClass[] all = SpeedClass.values();
        int cls = 0;
        for(int i = 1; i < all.length; i++) {
            double b = all[i].min;
            if(h < smoothstep(b * (1 - BAND), b * (1 + BAND), speed)) cls = i;
        }
        return cls;
    }

    public static String sprite(boolean riverSample, int cls, boolean slowSprites) {
        if(!riverSample) return WATER_STILL;
        SpeedClass[] all = SpeedClass.values();
        int c = Math.clamp(cls, 0, all.length - 1);
        if(c == 0) c = 1;
        if(!slowSprites && c <= SpeedClass.RUN.ordinal()) return WATER_FLOW;
        return NS + all[c].sprite;
    }

    /** How many cells above a column's received range still draw its class: the one lip the push shares ({@link RiverFlow#LIP}, RW-F3). */
    public static final int LIP = RiverFlow.LIP;

    /**
     * Whether a water cell of a river column draws a river class sprite: its y is inside the column's received water range
     * {@code [minY, maxY]} or the {@link #LIP} cells above it (the surface cell of a column whose range ends at the water floor top, and the lip of a rapid step, which the saved world shows up to two above).
     * Source and flowing water alike: the rapid's steps and chutes are mostly flowing water, and a flowing cell keeps its own
     * vanilla flow direction (the fluid renderer rotates the sprite by the fluid's flow vector).
     */
    public static boolean carriesCurrent(int minY, int maxY, int y) {
        return y >= minY && y <= maxY + LIP;
    }

    /**
     * The class index a river water cell draws, or -1 for vanilla water: -1 when the column has no received range, or the
     * cell is outside {@link #carriesCurrent}, or the speed is not a finite non-negative number. Takes no fluid state on
     * purpose: source and flowing water of a current column draw the same way.
     */
    public static int classFor(int[] range, int y, double speed, int x, int z) {
        if(range == null || !carriesCurrent(range[0], range[1], y)) return -1;
        if(!(speed >= 0) || !Double.isFinite(speed)) return -1;
        return cellClass(speed, x, z);
    }

    /** Per channel {@code t + round((255 - t) x w)} on the low 24 bits; the top byte is kept. */
    public static int whiten(int rgb, double w) {
        int out = rgb & 0xFF000000;
        for(int shift = 0; shift <= 16; shift += 8) {
            int t = (rgb >> shift) & 0xFF;
            out |= (t + (int) Math.round((255 - t) * w)) << shift;
        }
        return out;
    }

    /**
     * Whether a resent column needs its chunk section re-meshed: it appeared or vanished, its water range moved, its quantized
     * direction changed, or the class it draws (after the dither) changed. A scale resend that moves the speed within a class
     * marks nothing.
     */
    public static boolean needsRemesh(RiverCurrentPackets.Column old, RiverCurrentPackets.Column now, int x, int z) {
        if(old == null || now == null) return old != now;
        if(old.minY() != now.minY() || old.maxY() != now.maxY()) return true;
        if(old.directionX() != now.directionX() || old.directionZ() != now.directionZ()) return true;
        return cellClass(old.speedBlocksPerTick(), x, z) != cellClass(now.speedBlocksPerTick(), x, z);
    }
}
