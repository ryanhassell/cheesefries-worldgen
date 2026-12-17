package org.realisticworldgen.client;

/** R371, R375. The shape of an ash plume and of the ground it greys, kept where it can be checked.
 *
 *  Ash fall is the one thing in this lane whose whole content is a FIELD rather than a place: what a player sees is not
 *  the plume, it is how much ash is in the air and on the ground where they are standing, and that is a number that
 *  falls away from a vent along a wind. Getting it right is arithmetic and getting it wrong is invisible to a reviewer
 *  and obvious to anyone standing downwind, so it lives here with no world in it and {@code AtmosphereCheckMain}
 *  exercises every claim below.
 *
 *  THE COLUMN. A degassing vent's plume is not a straight stack. It leaves the throat with its own momentum, rises
 *  while it is hotter than the air round it, and is bent over by the wind as it goes, so the higher a mote stands the
 *  further downwind it has been carried and the wider the column has spread. {@link #bend} and {@link #width} are those
 *  two, both zero at the vent and both climbing with height, so the plume leans out of the vent and never back into it.
 *
 *  THE FALL. Tephra thins away from its vent along the wind like nothing else in this mod: what a real ash sheet does,
 *  measured, is halve its thickness every so many kilometres, which is an exponential and not a slope and not a circle.
 *  So {@link #deposit} is an exponential along the wind times a bell across it, and the bell WIDENS with distance
 *  ({@link #spread}), because the further the cloud has travelled the longer it has had to spread sideways. The two
 *  together give the tapering lobe that an ash sheet has on every map ever drawn of one, rather than the round stain a
 *  radius would give.
 *
 *  UPWIND IS NOTHING. The line that matters most is the cheapest: an ash sheet lies downwind of its vent and nowhere
 *  else, and a player who walks upwind of a plume must walk out of the ash. {@link #deposit} is zero for any negative
 *  distance along the wind, checked at every crosswind offset, and that is what makes the wind readable from the
 *  ground -- which is the whole of what R371 asks for when it says "thickest near the vent and fading with distance
 *  ALONG THE WIND". */
public final class AirPlume {
    private AirPlume() {}

    /** How high the column stands over the vent, in blocks.
     *
     *  This is a DEGASSING dome's plume, not an eruption column: the mod's volcanism is a district the model says is
     *  venting and a glass flow that came out of it, which in the world is a Santiaguito or a Sakurajima -- a small
     *  plume that stands for decades -- and not a Plinian stack that stands for a day and is remembered for a century.
     *  Fifty-four blocks is a plume a player sees over a ridge and walks toward; it is not a mushroom cloud, and it
     *  would be a lie if it were. */
    public static final double COLUMN=54;
    /** How far downwind the top of the column has been carried, as a multiple of its height at the strongest wind. */
    public static final double LEAN=2.2;
    /** The column's radius at the throat and at its top, in blocks. */
    public static final double THROAT=2.6,CAP=17;
    /** How far downwind ash is drawn at all, and the distance over which the fall thins by a factor of e. */
    public static final double REACH=260,THIN=72;
    /** How wide the fall stands across the wind at the vent, and how much wider it gets per block downwind. */
    public static final double SPREAD_AT_VENT=7,SPREAD_PER_BLOCK=.23;
    /** The band of the column lightning flickers in, as a fraction of its height: in the body of the cloud, never at
     *  the throat where there is not yet enough ash rubbing against itself to separate any charge. */
    public static final double BOLT_LOW=.38,BOLT_HIGH=.92;

    /** How far downwind a mote standing {@code up} of the way up the column (0 at the throat, 1 at the top) has been
     *  carried, in blocks, at a wind of {@code strength} (0 to 1). Zero at the throat, and never upwind. */
    public static double bend(double up,double strength) {
        double t=Math.clamp(up,0,1);
        // Squared, because the plume rises nearly straight out of the throat and is bent over as it loses its own
        // momentum: a plume that leaned linearly would leave the vent already sideways.
        return COLUMN*LEAN*Math.clamp(strength,0,1)*t*t;
    }

    /** The column's radius at {@code up} of the way up it, in blocks. Never smaller than the throat and never larger
     *  than the cap, and it only ever widens with height, because a cloud does not gather itself back together. */
    public static double width(double up) {
        double t=Math.clamp(up,0,1);
        return THROAT+(CAP-THROAT)*Math.pow(t,.75);
    }

    /** How wide the fall stands across the wind, {@code along} blocks downwind of the vent. */
    public static double spread(double along) {
        return SPREAD_AT_VENT+SPREAD_PER_BLOCK*Math.max(0,along);
    }

    /** How much ash reaches the ground at a point {@code along} blocks downwind of the vent and {@code across} blocks
     *  to the side of the wind, 1 at the vent and 0 past the reach.
     *
     *  Nothing upwind, nothing past {@link #REACH}, largest at the vent, and falling away from it in both directions. */
    public static double deposit(double along,double across) {
        if(!(along>=0)||along>REACH) return 0;
        double wide=spread(along);
        double side=across/wide;
        return Math.exp(-along/THIN)*Math.exp(-.5*side*side);
    }
}
