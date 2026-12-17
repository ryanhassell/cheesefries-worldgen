package org.realisticworldgen.client;

import org.realisticworldgen.planet.WindCues;

/** Pure cadence, gain and placement policy for rustle from an observed loaded leaf canopy.
 *
 *  Rain does not hush a canopy. It is the wind moving the leaves that rustles them, and a wood in a storm is the loudest a
 *  wood gets, so the rustle is driven by the breeze alone. The rustle is a real, frequent sound: at a steady breeze a
 *  canopy speaks every few seconds, and it gets louder and more frequent as the wind builds.
 *
 *  WHERE IT IS HEARD FROM. A rustle is a quiet one-shot, and vanilla's linear falloff makes one of those silent past
 *  sixteen blocks. So a canopy is chosen from the ones in earshot ({@link #PICK_REACH}), and one that is still further off
 *  is voiced on the line toward it at {@link #PLACED} blocks ({@link #place}): it is audible, and it comes from the
 *  right direction. */
final class WindCanopyAudio {
    private WindCanopyAudio() {}
    /** Canopies within this many blocks of the listener are preferred as the anchor for a rustle. */
    static final double PICK_REACH=12;
    /** A canopy nearer than this is voiced where it is; any further is voiced at {@link #PLACED} on the line toward it. */
    static final double EARSHOT=10;
    /** Where a far canopy's rustle is voiced: inside the falloff of a quiet one-shot, and inside {@link #PICK_REACH}. */
    static final double PLACED=9;
    /** The rustle's strength: the breeze, with no rain or fog taken off it. Rain is not a parameter on purpose. */
    static double rustle(double wind){return WindCues.strength(wind,0);}
    /** Seconds between rustles, as ticks: at most every fourteen seconds in a breath of wind, at least every three in a gale. */
    static int gapTicks(double strength){return (int)Math.round(20*Math.max(3,14-11*Math.clamp(strength,0,1)));}
    /** The chance a tick speaks once the gap has passed. */
    static double chance(double strength){return .05*Math.clamp(strength,0,1);}
    static float volume(double strength){return (float)(.15+.35*Math.clamp(strength,0,1));}

    /** Where a rustle from the canopy at (cx,cy,cz) is voiced for a listener at (px,py,pz): the canopy itself when it is in
     *  earshot, otherwise a point on the line toward it, {@link #PLACED} blocks from the listener. The result is never
     *  further than {@link #PLACED} from the listener, however far the canopy is. */
    static double[] place(double px,double py,double pz,double cx,double cy,double cz) {
        double dx=cx-px,dy=cy-py,dz=cz-pz;
        double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(distance<=EARSHOT) return new double[]{cx,cy,cz};
        double k=PLACED/distance;
        return new double[]{px+dx*k,py+dy*k,pz+dz*k};
    }
}
