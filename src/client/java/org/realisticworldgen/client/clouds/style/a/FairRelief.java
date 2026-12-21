package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudBase;

/** Relief in the cloud's moving frame. A retained shape knows its id and thickness, not its original lobes. */
final class FairRelief {
    private FairRelief() {}

    static int bottom(long id, double dx, double dz, double radius, double layer, int thickness) {
        int cap = (int) (8 / layer);
        if (cap == 0 || thickness <= 1) return cap;
        double length = Math.max(30, .50 * radius);
        double fold = StyleAEnvelope.valueNoise(dx / length, dz / length, id);
        double rise = CloudBase.rise(dx, dz, radius) + (fold - .5) * 10;
        // Thin edges grow down to meet thicker neighbours. Every occupied column
        // crosses the same layer even as the held shape steps toward its target.
        return Math.clamp((int) Math.round(rise / layer), Math.max(0, cap + 1 - thickness), cap);
    }
}
