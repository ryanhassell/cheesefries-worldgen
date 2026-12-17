package org.realisticworldgen.fabric;

final class SeepCandidate {
    private SeepCandidate() {}

    /** Tools only: build a start on a cold head (skips the COLD refusal). Never set in generation. */
    static volatile boolean allowCold = false;

    private static int len(int base, double k) {return (int) Math.round(base * k);}
    private static int hgt(int base, double k) {return (int) Math.round(base * Math.pow(k, .75));}
    private static int cnt(int base, double k) {return (int) Math.round(base * Math.pow(k, 1.5));}
    private static int area(int base, double k) {return (int) Math.round(base * k * k);}

    /** Today's sizes (k = 1) back in place. */
    static void reset() {apply(1.0);}

    /** Sets the size tunables of the three looks to the scale {@code k} of today's; {@code apply(1.0)} writes today's exact numbers. */
    static void apply(double k) {
        // C: the rock-face spring
        SeepFace.REACH_MIN = 2;
        SeepFace.REACH_MAX = Math.min(14, len(8, k));
        SeepFace.WIDTH_MIN = len(4, k);
        SeepFace.WIDTH_MAX = len(8, k);
        SeepFace.HALF_RUN = Math.min(11, Math.max(7, (SeepFace.WIDTH_MAX + 1) / 2 + 2));
        SeepFace.POOL_MIN = cnt(6, k);
        SeepFace.TARGET_MIN = cnt(9, k);
        SeepFace.POOL_MAX = cnt(14, k);
        SeepFace.EXPOSED_MIN = cnt(12, k);
        SeepFace.HF_LO = hgt(4, k);
        SeepFace.HF_HI = hgt(5, k);
        SeepFace.FACE_FLOOR = hgt(3, k);
        SeepFace.FALL_BASE = k < 1.3 ? 1 : k < 2 ? 2 : 3;
        // B: the bubbling spring pool
        SeepBasin.R = Math.min(14, len(8, k));
        SeepBasin.CELLS_LO = cnt(10, k);
        SeepBasin.CELLS_HI = cnt(30, k);
        // A: the mossy seep hollow
        SeepHollow.R = Math.min(14, len(12, k));
        SeepHollow.MAX_CELLS = cnt(64, k);
        SeepHollow.MIN_CELLS = cnt(18, k);
        SeepHollow.MIN_WIDTH = len(5, k);
        SeepHollow.SAP_LO = len(3, k);
        SeepHollow.SAP_HI = len(6, k);
        SeepHollow.WALL_LO = hgt(2, k);
        SeepHollow.WALL_HI = hgt(4, k);
        SeepHollow.FACE_MIN = area(10, k);
        SeepHollow.SRC2 = cnt(30, k);
        SeepHollow.SRC3 = cnt(45, k);
    }
}
