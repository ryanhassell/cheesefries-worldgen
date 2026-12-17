package org.realisticworldgen.client;

import java.util.List;

/** Pure sky-darkening signal from the same bounded storm cues used by the distant cloud renderer. */
final class DistantStormGloom {
    private static final double NEAR=96,FAR=560,MIN_STRENGTH=.38;
    private DistantStormGloom() {}
    static double strength(List<DistantStormLayout.Cue> cues,double x,double z,double localRain) {
        double strongest=0;
        for(var cue:cues) {
            double storm=smooth((cue.strength()-MIN_STRENGTH)/(1-MIN_STRENGTH));
            double approach=1-smooth((Math.hypot(cue.x()-x,cue.z()-z)-NEAR)/(FAR-NEAR));
            strongest=Math.max(strongest,storm*approach);
        }
        // Vanilla's darkening takes over smoothly as the curtain reaches the observer, but the cast keeps 60% of its
        // strength under heavy local rain instead of going to zero.
        return strongest*(1-.4*smooth((localRain-.04)/.66));
    }
    private static double smooth(double value){double t=Math.clamp(value,0,1);return t*t*(3-2*t);}
}
