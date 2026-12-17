package org.realisticworldgen.client;

/** Pure continuity curve between a locally dry observer and rain inside the approaching storm. */
final class DistantStormVisibility {
    private DistantStormVisibility() {}
    static double cloudShare(double localRain){
        double t=Math.clamp((localRain-.02)/.53,0,1);
        double smooth=t*t*(3-2*t);
        return 1-.72*smooth;
    }
}
