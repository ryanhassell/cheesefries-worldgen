package org.realisticworldgen.client;

/** Smooth visual handoff for modeled saturation; values remain dimensionless model proxies. */
final class LowFogMoistureHandoff {
    static final double MAX_CHANGE=.025;
    private LowFogMoistureHandoff() {}
    static double step(double previous,Double modeledSaturation) {
        if(!Double.isFinite(previous)||previous<0||previous>1)throw new IllegalArgumentException("invalid prior fog saturation");
        double target=modeledSaturation==null?1:modeledSaturation;
        if(!Double.isFinite(target)||target<0||target>1)throw new IllegalArgumentException("invalid modeled fog saturation");
        return previous<target?Math.min(target,previous+MAX_CHANGE):Math.max(target,previous-MAX_CHANGE);
    }
}
