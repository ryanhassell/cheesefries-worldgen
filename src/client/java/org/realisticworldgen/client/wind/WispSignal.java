package org.realisticworldgen.client.wind;

import org.realisticworldgen.planet.WindCues;

/** Pure weather visibility of the wind. */
public final class WispSignal {
    private WispSignal() {}

    /** The weather-obscured wind cue. Moved verbatim from the old trace signal; the canopy rustle test shares it. */
    public static double cue(double wind,double rain,double snow,double fog) {
        double raw=WindCues.strength(wind,0);
        double obscuration=Math.max(Math.clamp(rain,0,1),Math.max(Math.clamp(snow,0,1),Math.clamp(fog,0,1)));
        // Weather owns most of the air, but retains enough of a strong cue to communicate its downwind direction.
        return raw*(1-.62*obscuration);
    }

    /** The wisp's own weather reduction of its spawn rate: 1 in clear air, at least 0.7 in any weather. */
    public static double weatherFactor(double rain,double snow,double fog) {
        double obscuration=Math.max(Math.clamp(rain,0,1),Math.max(Math.clamp(snow,0,1),Math.clamp(fog,0,1)));
        return 1-WispTuning.WEATHER_MAX_CUT*obscuration;
    }
}
