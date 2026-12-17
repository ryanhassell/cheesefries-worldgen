package org.realisticworldgen.client.clouds;

/**
 * Where a far funnel's foot stands when the chunk under its axis is not drawn (TL-r3 fix 2). The ground under the axis is then a guess (the
 * nearest loaded chunk toward the camera), and that guess, drawn at the axis distance, sits above the drawn terrain edge on screen, so a band
 * of sky or fog shows between the foot and the land. The foot is projected onto the drawn terrain edge along the view ray instead: a point
 * at the axis distance on the ray from the camera through the edge. It is never above the ground estimate.
 *
 * <p>Pure: no Minecraft types.
 */
public final class FunnelFoot {
    /** The step the view ray is sampled at, blocks (a chunk). */
    public static final double STEP = 16.0;

    private FunnelFoot() {}

    /** Ground height at a column, NaN where the chunk is not loaded (or is still empty). */
    public interface Terrain {
        double heightAt(double x, double z);
    }

    /** The outcome: the ground estimate, where it came from (0 axis chunk, 1 nearest loaded chunk toward the camera, 3 none), the foot. */
    public record Result(double groundY, int src, double footY, double edgeDist) {}

    /**
     * @param axisHeight the ground under the axis when its chunk is loaded and drawn, else NaN
     * @param reach      how far from the camera terrain is drawn, blocks (render distance in blocks)
     * @param rc         the funnel's core radius, blocks (the foot ring's near side is this much closer to the camera)
     */
    public static Result resolve(double camX, double camY, double camZ, double ax, double az, double rc, double reach,
                                 double axisHeight, Terrain terrain) {
        if (!Double.isNaN(axisHeight)) return new Result(axisHeight, 0, axisHeight, 0);
        double dx = camX - ax, dz = camZ - az, d = Math.hypot(dx, dz);
        int steps = (int) Math.min(96, d / STEP);
        for (int i = 1; i <= steps; i++) {
            double dEdge = d - i * STEP;
            // a loaded chunk past the drawn range is no edge anyone sees
            if (dEdge > reach) continue;
            double t = i * STEP / d;
            double h = terrain.heightAt(ax + dx * t, az + dz * t);
            if (!Double.isNaN(h)) return new Result(h, 1, onEdge(camY, d, dEdge, h, h, rc), dEdge);
        }
        return new Result(Double.NaN, 3, Double.NaN, 0);
    }

    /**
     * The ground a debris or skirt ring stands on, at one of the 8 samples round the axis: the sampled terrain when the axis chunk is drawn
     * ({@code src} 0), NaN otherwise. NaN makes the geometry stand the ring on the foot ({@code p.groundY}), so the rings go down with the
     * foot onto the drawn terrain edge instead of hanging at the un-projected ground estimate or on a loaded but undrawn chunk (TL-r4: that
     * left a bowl of debris floating over the sky, 30 blocks above the funnel tip at 300 blocks).
     */
    public static double ringGround(int src, double sampled) {
        return src == 0 ? sampled : Double.NaN;
    }

    /**
     * The foot height: on the ray from the camera through the drawn edge ({@code edgeY} at {@code dEdge}), at the axis distance
     * {@code dAxis}, and never above the ground estimate. A camera above the edge looks down at it, so the foot is lower than the edge;
     * one below it looks up, the ray would put the foot above the estimate, and the estimate (lower on screen than the edge) holds.
     */
    public static double onEdge(double camY, double dAxis, double dEdge, double edgeY, double estimate, double rc) {
        if (!(dEdge > 1) || !(dAxis > dEdge)) return estimate;
        double slope = (edgeY - camY) / dEdge;
        // a rising ray: the near side of the foot ring is closer than the axis, so project at that distance
        double d = slope > 0 ? Math.max(dEdge, dAxis - rc) : dAxis;
        return Math.min(estimate, camY + slope * d);
    }
}
