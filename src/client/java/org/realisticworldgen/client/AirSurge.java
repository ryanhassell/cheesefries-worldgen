package org.realisticworldgen.client;

/** R370. When a wave reaches a rock face, and what the face throws back, kept where it can be checked.
 *
 *  R379's surf field already knows everything about a crest that is worth knowing: where it is at any moment (a phase
 *  per cell and one clock), how tall it stands there after shoaling and focusing, and how far past breaking it is. The
 *  spray up a cliff is not a second opinion about any of that. It is what happens at ONE cell, the water against the
 *  face, at the moment that cell's phase comes round to a crest -- so a cliff throws white on the beat of the very
 *  waves drawn on the water in front of it, the big ones where the two trains agree and small ones where they do not,
 *  and nothing at all between them. A steady trickle of spray off a cliff was what this replaced, and a trickle is
 *  exactly what a player reads as "too many particles": the sea does not do trickles, it does SETS.
 *
 *  THE ARRIVAL. The field draws a crest where {@code phase + base - omega*t} is a whole number of turns, and that value
 *  falls as the clock runs, so at a fixed cell a crest has arrived on the tick the wrapped phase passes from just
 *  ahead of zero to zero or behind it. {@link #arrived} is that and only that: one arrival per period per train, never
 *  two, and never one at the trough, where the wrap jumps from minus half a turn to plus half.
 *
 *  THE CLIMB. A wave that meets a wall without breaking is reflected, and the incident and reflected waves stand up
 *  against the wall to about twice the height of either -- a clapotis, which is a slap and a surge and very little
 *  white. A wave that arrives already breaking hits the wall as a jet, and that is what throws water many times its
 *  own height up a face. So the climb is twice the height, raised with how far past breaking the wave is, and pushed
 *  further by a gale, which is the requirement's "higher in a storm" arriving through the field's own wind rather
 *  than through a second guess at the weather. It is bounded by the face: water that runs out of cliff goes over the
 *  top only in a storm, and not far.
 *
 *  THE BOOM. Where the sea has cut a notch into the foot of a cliff, a wave that fills it traps the air in the back of
 *  it and compresses it, and the notch booms -- the sound sea caves are named for. It needs the water to reach the
 *  notch's roof, which a reflected wave of height H does when 2H clears it; a roof higher than {@link #NOTCH} blocks
 *  is a cave a wave runs into without filling, and one lower than {@link #AIR} has no air in it to squeeze.
 *
 *  Nothing here knows a block, a particle or a sound, which is the point: {@code AtmosphereCheckMain} runs a clock over
 *  it and counts. */
public final class AirSurge {
    private AirSurge() {}
    /** Seconds of the surf clock in one game tick. */
    public static final double TICK=1/20.0;
    /** The least height of rock over the water that counts as a face a wave can climb, in blocks. */
    public static final int FACE=3;
    /** The highest roof over the water a notch may have and still be filled, and boom. */
    public static final double NOTCH=4;
    /** The most particles one arrival may throw. */
    public static final int BURST=16;
    /** How close to zero, either side, the phase must be for a crossing to be a crest and not the wrap at the trough. */
    static final double NEAR=1.2;
    private static final double TAU=2*Math.PI;

    /** The surf field's own clock, in seconds, computed as {@code SurfRenderer} computes it: the game time and the
     *  partial tick over twenty, in double and never wrapped. (It used to be wrapped every 2^20 ticks, and the waves
     *  jumped at the wrap; the renderer now keeps each train's phase in double instead, and the spray must keep the
     *  same clock or it lands a beat away from its crest.) */
    public static double clock(long gameTime,double partial) {return (gameTime+partial)/20.0;}

    /** An angle wrapped into [-pi, pi). */
    public static double wrap(double a) {return a-TAU*Math.floor(a/TAU+.5);}

    /** Where a train's wave stands at a cell, from the field's own three numbers and the clock. */
    public static double phase(double cell,double base,double omega,double seconds) {return wrap(cell+base-omega*seconds);}

    /** Whether a crest reached a cell between two readings of its phase: from just ahead of zero to zero or behind. */
    public static boolean arrived(double before,double now) {return before>0&&before<NEAR&&now<=0&&now>-NEAR;}

    /** How far up a face the water goes when a wave of this height, this far past breaking, arrives in this wind.
     *  {@code wind} is the surf field's own, in blocks a second; {@code face} is how high the rock stands over the water. */
    public static double climb(double height,double breaking,double wind,double face) {
        if(!(height>0)||!(face>0)) return 0;
        double reach=height*(2+5*Math.clamp(breaking,0,1));
        reach*=1+.06*Math.max(0,wind-6);
        double over=Math.clamp((wind-9)/6,0,1)*2.5;
        return Math.min(reach,face+over);
    }

    /** How many particles one arrival throws. A wave too small to show white against a rock throws none. */
    public static int burst(double height,double breaking) {
        double energy=Math.max(0,height)*(.4+.6*Math.clamp(breaking,0,1));
        if(energy<.08) return 0;
        return (int)Math.min(BURST,Math.round(2+10*energy));
    }

    /** The least air a notch must hold over the water to boom. Rock lying on the water has none to squeeze: a wave
     *  slaps it and throws white, and that is all. */
    public static final double AIR=.5;

    /** Whether a wave of this height fills a notch whose roof stands {@code roof} blocks over the water, and booms. */
    public static boolean booms(double height,double roof) {return roof>=AIR&&roof<=NOTCH&&2*height>=roof;}
}
