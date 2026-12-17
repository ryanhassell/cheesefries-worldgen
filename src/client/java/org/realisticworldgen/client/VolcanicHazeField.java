package org.realisticworldgen.client;

import java.util.function.DoubleSupplier;
import org.realisticworldgen.planet.VolcanicGas;

/** VOLCANOES-V2 VO-9. The arithmetic of the yellow-white haze over a fumarole, kept where it can be checked offline.
 *
 *  The server's gas field ({@link VolcanicGas#haze}) says the sulfur gases of one vent are {@code .35 * exp(-d / 4)} with
 *  {@code d = hypot(dx, dz, (dy - 1) / 2.5)}, a rising plume, cut at {@link VolcanicGas#HAZE_REACH}. The air bar falls
 *  wherever that is {@link VolcanicGas#HARM} or more, so the rule of this class is the R376 rule: THE HAZE IS DRAWN OVER
 *  EVERY PLACE THE AIR HURTS. {@link #REACH} is the same ten blocks, in the same metric, and the density of the motes follows
 *  the concentration itself, so the haze is thick where the air is bad and thins out toward the edge of the harm rather than
 *  stopping at a circle.
 *
 *  Nothing here knows what a particle is, a block is, or a player: it is numbers, and {@code VolcanicHazeTests} checks them
 *  against the real field. No effect on the player is applied here or anywhere in the haze; the air bar belongs to
 *  {@code fabric/Breath}. */
public final class VolcanicHazeField {
    private VolcanicHazeField() {}

    /** The drawn reach in blocks, in the plume's own metric ({@link #metric}). Never under the gas field's reach. */
    public static final double REACH=10;
    /** The concentration at the vent's own mouth, its e-folding length, the height of the plume's centre over the orifice
     *  block, and the stretch that makes the plume taller than it is wide. The gas field's numbers, copied on purpose and
     *  checked against it. */
    public static final double MOUTH=.35,SCALE=4,RISE=1,STRETCH=2.5;
    /** Over a crater lake the haze lies this thick above the water, at this concentration. */
    public static final double LAKE_THICK=2,LAKE_C=.3;

    /** The plume metric of a point {@code (dx, dy, dz)} from an orifice block: dy is measured from the block's y. */
    public static double metric(double dx,double dy,double dz) {
        double u=(dy-RISE)/STRETCH;
        return Math.sqrt(dx*dx+dz*dz+u*u);
    }
    /** What one vent puts at a metric distance: the gas field's term, zero past the reach. */
    public static double strength(double d) {return d<REACH?MOUTH*Math.exp(-d/SCALE):0;}
    /** Whether a point is inside the drawn haze of one vent. */
    public static boolean drawn(double dx,double dy,double dz) {return metric(dx,dy,dz)<REACH;}
    /** The metric distance at which one vent alone falls under the harm line: where the air stops hurting. */
    public static double harmRadius() {return SCALE*Math.log(MOUTH/VolcanicGas.HARM);}

    /** A mote's offset {@code {dx, dy, dz}} from an orifice block, from uniform rolls in [0, 1): the metric distance has
     *  the density {@code r^2 * exp(-r / 4)} (the plume's own concentration over its volume), the direction is uniform. The
     *  result is always {@link #drawn}. A pure function of the rolls it takes, in order. */
    public static double[] sample(DoubleSupplier roll) {
        // r^2 exp(-r/4) peaks at r = 8, so the envelope is its value there; the acceptance is two thirds.
        double peak=64*Math.exp(-2);
        double r=0;
        for(int i=0;i<64;i++) {
            r=REACH*roll.getAsDouble();
            if(roll.getAsDouble()*peak<=r*r*Math.exp(-r/SCALE)) break;
        }
        double cosTheta=2*roll.getAsDouble()-1,sinTheta=Math.sqrt(Math.max(0,1-cosTheta*cosTheta));
        double phi=roll.getAsDouble()*Math.PI*2;
        double dx=r*sinTheta*Math.cos(phi),dz=r*sinTheta*Math.sin(phi),u=r*cosTheta;
        return new double[]{dx,RISE+STRETCH*u,dz};
    }
    /** The height of a mote over a crater lake whose water surface is at {@code surface}: never under it, never more than
     *  {@link #LAKE_THICK} over it. */
    public static double lakeHeight(double surface,double roll) {
        return surface+LAKE_THICK*Math.clamp(roll,0,1);
    }
}
