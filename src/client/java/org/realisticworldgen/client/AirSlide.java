package org.realisticworldgen.client;

/** R375. How far down a slope a thing that has let go has got, and how far ahead of it the dust is.
 *
 *  R375 is one sentence of physics said twice. A mass of loose material lets go, accelerates down the fall line, and
 *  stops where the ground flattens; the cloud it raises is not the mass. Dust and powder weigh almost nothing and are
 *  PUSHED, so the cloud runs FASTER than what pushed it and keeps going after the mass has stopped -- which is why
 *  R375 asks that an avalanche's powder blast be "faster than the snow itself and past the foot of the slope", and why
 *  a scree slide's cloud is still hanging over the line the rock took long after the rock has come to rest.
 *
 *  So there is one motion here, used twice at two speeds. {@link #run} is a body starting from rest and approaching a
 *  terminal speed: distance {@code v*(t - RAMP*(1-e^-t/RAMP))}, which is what a thing accelerating against friction
 *  actually does and is monotonic, smooth and zero at zero. The powder cloud is the SAME function at {@link #LEAD}
 *  times the speed, so it is provably never behind the mass and is always further ahead the longer it has run. That
 *  provability is the point of writing it here rather than inline: {@code AtmosphereCheckMain} checks it, and an effect
 *  whose dust lagged its own rockfall would be a thing a player sees immediately and a reviewer never does.
 *
 *  Nothing here knows about blocks, slopes or particles. Where the fall line goes is read off the ground by
 *  {@link FallingDust}; how far along it the mass and the cloud have got is this. */
public final class AirSlide {
    private AirSlide() {}

    /** How much faster the cloud runs than the mass that pushed it. */
    public static final double LEAD=1.7;
    /** Ticks a slide takes to come up to speed. A slide does not leave at its terminal speed. */
    public static final double RAMP=9;

    /** Blocks travelled down the fall line after {@code ticks}, by something whose terminal speed is {@code speed}
     *  blocks a tick. Zero at zero, never backwards, and never faster than {@code speed}. */
    public static double run(double speed,double ticks) {
        if(!(ticks>0)||!(speed>0)) return 0;
        return speed*(ticks-RAMP*(1-Math.exp(-ticks/RAMP)));
    }

    /** Where the cloud is: the same motion, faster, so it is ahead from the first tick and further ahead every tick. */
    public static double lead(double speed,double ticks) {return run(speed*LEAD,ticks);}

    /** How wide the cloud has spread after {@code ticks}, which is what turns a puff into a blast. */
    public static double spread(double ticks) {return 1.2+.055*Math.max(0,ticks);}
}
