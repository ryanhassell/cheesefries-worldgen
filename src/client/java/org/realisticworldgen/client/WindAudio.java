package org.realisticworldgen.client;

/** The arithmetic of the wind bed and of the storm roars, with no game types so it can be checked outside the game.
 *
 *  The wind is the planet's own wind in blocks a tick, turned into metres a second with the same factor the sea surface
 *  uses. Loudness climbs with a smooth curve from silence under six metres a second to a full bed at thirty, is breathed
 *  on by a slow gust envelope, and is hushed under a roof. Nothing here is a sound; it says how loud and how high a loop
 *  should be this tick, and {@link AirLoopVoice} is the only thing that moves the real volume toward it. */
final class WindAudio {
    /** The loudest the ease may move a loop in one tick, so a gust never snaps and a loop never clicks. */
    static final double STEP=.01;
    /** The loudness the curve reaches above its last point. */
    static final double FULL=.7;
    private static final double[][] CURVE={{6,0},{8,.06},{15,.25},{22,.45},{30,FULL}};
    private WindAudio() {}

    /** Metres a second for a wind in blocks a tick, never negative. */
    static double metresPerSecond(double blocksPerTick) {
        return Math.max(0,blocksPerTick)*SurfWindAuthority.METRES_PER_SECOND_PER_BLOCK_TICK;
    }

    /** The gust envelope, 0.7 to 1.3, from one raw sample of value noise which lies in -1..1. */
    static double gust(double noise) {
        return .7+.6*Math.clamp((noise+1)/2,0,1);
    }

    /** Volume of the wind bed for a wind of {@code metres} a second: 0 under six, a smooth rise through the curve's points,
     *  then {@link #FULL} from thirty on, times the gust envelope, and times 0.35 indoors. Zero underground. */
    static double target(double metres,boolean skyOpen,boolean underground,double gust) {
        if(underground||!(metres>=CURVE[0][0]))return 0;
        double base=FULL;
        for(int i=0;i+1<CURVE.length;i++) {
            if(metres<CURVE[i+1][0]) {
                double t=(metres-CURVE[i][0])/(CURVE[i+1][0]-CURVE[i][0]);
                double s=t*t*(3-2*t);
                base=CURVE[i][1]+(CURVE[i+1][1]-CURVE[i][1])*s;
                break;
            }
        }
        double volume=base*Math.clamp(gust,0,2);
        if(!skyOpen)volume*=.35;
        return Math.clamp(volume,0,1);
    }

    /** Pitch of the wind bed: 0.55 in a breeze, rising to 1.0 at thirty metres a second; 0.85 times that indoors. */
    static double pitch(double metres,boolean skyOpen,boolean underground) {
        double pitch=.55+.45*Math.clamp((metres-6)/30,0,1);
        return skyOpen||underground?pitch:pitch*.85;
    }

    /** One tick of easing from {@code current} toward {@code target}, moving at most {@link #STEP}. */
    static double ease(double current,double target) {
        return ease(current,target,STEP);
    }

    /** One tick of easing from {@code current} toward {@code target}, moving at most {@code step}. */
    static double ease(double current,double target,double step) {
        return current+Math.clamp(target-current,-step,step);
    }
}
