package org.realisticworldgen.client;

/** R369. The arithmetic of a swarm, kept where it can be checked.
 *
 *  R369's standard for a swarm is that it reads as ONE BODY OF MANY SMALL THINGS THAT MOVES TOGETHER, and not as N
 *  particles. That is a claim about motion, and it can be measured without a world: run a body's centre along the path
 *  {@link #body} gives it, let a few dozen midges chase their stations with {@link #pull} and {@link #carry} and the
 *  particle's own friction, and ask whether the cloud's middle stays with the body's middle and the cloud stays the size
 *  of a body. Then raise the wind and ask whether the cloud goes downwind and spreads out, which is dispersing.
 *  {@code AtmosphereCheckMain} does exactly that, with these functions -- the same ones {@link LivingAir} moves a body
 *  with and {@link SwarmParticle} moves a midge with -- so the thing measured is the thing drawn.
 *
 *  Nothing here knows a block or a particle. */
public final class AirSwarm {
    private AirSwarm() {}
    /** Blocks a tick: below the first a swarm holds fully, past the second it has come apart. */
    public static final double STILL_FROM=.010,STILL_TO=.024;
    /** The share of the open wind that reaches the air in the lee of a tree. */
    public static final double LEE=.45;
    /** How hard a midge is drawn back to its station each tick, and how much of its speed it keeps. */
    public static final double PULL=.09,FRICTION=.72;
    /** How much of the wind a midge the body has let go of is carried by, per tick. */
    public static final double CARRY=.35;
    /** How far a body can be pushed aside by a player walking into it, and from how close. */
    public static final double PART=1.1,PART_REACH=2.5;
    /** How fast the body's centre moves toward where it is going, per tick. */
    public static final double FOLLOW=.08;

    /** How strongly a swarm can hold together in this wind, 0 to 1. The lee of a tree gets a fraction of it. */
    public static double hold(double wind,boolean lee) {
        double felt=Math.max(0,wind)*(lee?LEE:1);
        return Math.clamp(1-(felt-STILL_FROM)/(STILL_TO-STILL_FROM),0,1);
    }

    /** Where the body stands relative to its marker at a moment: its rise and fall, and its sway. {@code t} is in
     *  twentieths of a tick count, i.e. game ticks times .05; {@code phase} is the swarm's own. */
    public static double bob(double t,double phase) {return .55*Math.sin(t*1.1+phase)+.25*Math.sin(t*2.7+1.3+phase);}
    public static double swayX(double t,double phase) {return .45*Math.sin(t*.63+phase*2)+.2*Math.sin(t*1.9+phase);}
    public static double swayZ(double t,double phase) {return .45*Math.cos(t*.57+phase)+.2*Math.sin(t*1.7+2+phase);}
    /** How far the body leans down the wind, in blocks. */
    public static double lean(double wind,boolean lee) {return Math.min(1.6,Math.max(0,wind)*(lee?LEE:1)*60);}
    /** How far a player standing {@code apart} blocks from the body's centre pushes it aside. */
    public static double part(double apart) {return apart<PART_REACH?(PART_REACH-apart)/PART_REACH*PART:0;}
    /** The body's breathing, as a scale on every station in it. */
    public static double breathe(double t,double phase) {return 1+.18*Math.sin(t*.9+phase);}

    /** The speed a midge gains this tick toward its station, along one axis. */
    public static double pull(double at,double station,double hold) {return (station-at)*PULL*Math.clamp(hold,0,1);}
    /** The speed a midge gains this tick from the wind, along one axis, for what the body no longer holds. {@code drag}
     *  is the midge's own, about one: no two insects give way to a breeze alike, and that difference is what draws a
     *  swarm the wind has let go of out into a streak rather than moving it off whole. */
    public static double carry(double wind,double hold,double drag) {return wind*(1-Math.clamp(hold,0,1))*CARRY*drag;}
    /** A midge's own drag, from a roll in [0,1). */
    public static double drag(double roll) {return .7+.6*Math.clamp(roll,0,1);}
}
