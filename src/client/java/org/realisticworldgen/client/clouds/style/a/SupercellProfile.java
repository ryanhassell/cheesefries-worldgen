package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;

/** Shared by both meshers. Positions are offsets from the moving storm, heights in blocks. */
public final class SupercellProfile {
    private final double ux, uz, fx, fz, side, radius, reach, lift, depth, head, lean, shelf;
    private final double plumeHeight, plumeLength;
    private final long id;

    public static SupercellProfile of(CloudCell cell, StormVolume s, double ground) {
        if (cell.kind() != CloudCell.KIND_SUPERCELL || s.radius() < 1 || !(s.towerHeight() > 0)) return null;
        return new SupercellProfile(s, ground);
    }

    // A shallow supercell can have its entire vertical span inside the
    // anvil. Do not switch the packed footprint to a generic disk and shelf
    // just because the lid touches the base on one side of a sample.
    static SupercellProfile forPackedStorm(CloudCell cell, StormVolume s, double ground) {
        if (cell.kind() == CloudCell.KIND_SUPERCELL && s.radius() >= 1 && s.towerHeight() == 0
                && s.topY() > s.baseY() && s.anvilReach() > 0) {
            return new SupercellProfile(s, ground);
        }
        return of(cell, s, ground);
    }

    private SupercellProfile(StormVolume s, double ground) {
        radius = s.radius();
        reach = s.anvilReach();
        ux = s.anvilDirX();
        uz = s.anvilDirZ();
        id = s.id();
        lean = s.tierLean(StormVolume.TIERS - 1);
        // The shaft trails the inflow side. The wire carries no spin or separate inflow vector.
        // Use the shaft-to-tower axis, with a stable flank per cell (also when the heading wraps).
        RainShaft rain = RainShaft.of(s, ground, 0);
        double x = s.centreX() - rain.centreX, z = s.centreZ() - rain.centreZ;
        double length = Math.hypot(x, z);
        fx = length > 0 ? x / length : ux;
        fz = length > 0 ? z / length : uz;
        side = StyleAEnvelope.unit(id, 0x51DE, 0) < .5 ? -1 : 1;
        lift = smooth((s.updraft() - 10) / 18) * smooth(s.towerHeight() / 100);
        double clear = Double.isFinite(ground) ? Math.max(0, s.baseY() - ground - 48) : 0;
        depth = lift * Math.min(.125 * radius, .63 * clear);
        // A rainy leading edge can lower into a shelf. Keep the wall dominant,
        // including over high terrain where there is little room below the base.
        shelf = Math.min(.48, 2.2 * Math.sqrt(rain.intensity));
        head = Math.max(0, s.anvilFlatTopY() - s.anvilBaseY());
        // Only the part of a strong updraft that still breaks through the anvil feeds the plume.
        double rise = Math.max(0, s.topY() - s.anvilFlatTopY());
        plumeHeight = .80 * lift * Math.min(s.overshoot(), rise) * smooth((s.updraft() - 18) / 14);
        plumeLength = Math.min(.94 * radius, reach - lean);
    }

    private static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    // A deep rainy updraft spreads the feeder along both flanks of the wall.
    // Fade back to the circular lobe below 1 m/s, where heading is unstable.
    // Keep the existing compact shoulder under a low lid (100 blocks or less).
    // At full spread its half-width is at most .81 * .30 * 1.55 of the radius.
    double feederStretch(double speed, double height) {
        return 1 + lift * Math.min(.55, 1.5 * shelf) * smooth(speed) * smooth((height - 100) / 100);
    }

    public double maxDrop() { return depth; }

    /** One continuous lowering under the updraft. The thinner tail arcs back along the precipitation flank. */
    public double drop(double dx, double dz) {
        if (depth == 0 || dx * dx + dz * dz > .46 * .46 * radius * radius) return 0;
        double u = (dx * fx + dz * fz) / radius;
        double v = side * (dz * fx - dx * fz) / radius;
        double t = Math.clamp((.025 - u) / .41, 0, 1);
        double d = v - (.128 + t * (.30 - .315 * t));
        double w = (u - .025) / .154, cross = d / .107;
        double wall = smooth(1.65 * (1 - w * w - cross * cross));
        double band = d / (.072 - .039 * t);
        double tail = .64 * smooth(1 - band * band) * smooth((.09 - u) / .07) * smooth((1 - t) / .60);
        double weight = Math.max(Math.max(wall, tail), shelfWeight(u, v));
        if (weight <= 0) return 0;
        return depth * weight * (.78 + .22 * StyleAEnvelope.valueNoise(u * 21, v * 21, id));
    }

    /** A single tapered lip in the moving shaft frame. Its inside shoulder meets the inflow wall. */
    private double shelfWeight(double u, double v) {
        if (shelf == 0 || u <= 0 || u >= .235 || Math.abs(v) >= .21) return 0;
        double t = v / .21;
        // Curl back towards the wall flank. Coherent scallops move with the storm.
        double nose = .152 - t * (.031 + .088 * t)
                + .024 * (StyleAEnvelope.valueNoise(0, v * 18, id ^ 0xA71L) - .5);
        double offset = (u - nose) / (u < nose ? .116 : .074);
        // Remain under the central thermal (radius 1.08 times the tower half-width).
        double rim = smooth((.235 * .235 - u * u - v * v) / .016);
        return shelf * rim * smooth(u / .064) * smooth(1 - t * t * t * t) * Math.max(0, 1 - offset * offset);
    }

    /** Roll the thin outer edge below the equilibrium surface while keeping the centre buoyant. */
    public double roll(double thickness) {
        return Math.max(0, 12 - thickness * .32);
    }

    /** A crest swept off the overshooting dome, tapering into the existing anvil. */
    double plume(double dx, double dz, double thickness) {
        if (plumeHeight <= 0 || plumeLength <= 0) return 0;
        double t = (dx * ux + dz * uz - lean) / plumeLength;
        if (t <= -.32 || t >= 1) return 0;
        double v = side * (dz * ux - dx * uz) / plumeLength;
        double across = (v - .11 * (1 - t * t)) / (.39 - .23 * smooth(t));
        if (Math.abs(across) >= 1) return 0;
        double root = smooth((t + .32) / .34);
        // Reuse the canopy's existing lobes so thicker folds carry the raised edge.
        double folds = .66 + .34 * smooth((thickness - head) / 26);
        return plumeHeight * root * smooth(1 - t) * (1 - across * across) * folds * smooth(thickness / 18);
    }

    /** Fan downshear from the leaning head. Feather the rim and billow the underside towards the updraft. */
    public double canopy(double dx, double dz) {
        if (reach <= 0 || head <= 0) return 0;
        double along = (dx * ux + dz * uz) / reach;
        double t = (along + StormVolume.ANVIL_UPWIND) / (StormVolume.ANVIL_UPWIND + StormVolume.ANVIL_DOWNSHEAR);
        if (t <= 0 || t >= 1) return 0;
        double v = side * (dz * ux - dx * uz) / (reach * StormVolume.ANVIL_HALF_ACROSS);
        if (Math.abs(v) >= 1) return 0;
        double width = 4 * t * (1 - t);
        double bend = v - .12 * width * (t - .15);
        double edge = width * (.31 + .49 * smooth(1.6 * t)) - bend * bend;
        if (edge < -.04) return 0;
        double lobes = StyleAEnvelope.valueNoise(13 * t, v * 6, id);
        double rim = smooth((edge + .09 * (lobes - .5) * width) / .135);
        double root = smooth(1 - Math.abs(along * reach - lean) / (.52 * radius));
        double spread = Math.min(.066 * radius, 36);
        return rim * (head * (1 - .25 * t) + spread * lift * (.52 + .48 * root) * (.52 + .48 * lobes));
    }
}
