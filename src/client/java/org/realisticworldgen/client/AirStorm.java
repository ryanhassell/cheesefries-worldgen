package org.realisticworldgen.client;

/** R367 and R374. The arithmetic of a storm that is still coming, and of the one it has left behind, kept where it
 *  can be checked.
 *
 *  Vanilla's weather is a boolean with a five-second ramp on it. Standing under it a player learns three things at
 *  once and all of them too late: that it is raining, that it is thundering, and that they are wet. R367 asks for the
 *  half hour before that, which is where all the information actually is -- and every part of that half hour is a
 *  number derived from the one number the client already has, so none of it costs a packet, a tick or an entity.
 *
 *  THE FRONT. The rain level climbing means a storm is arriving and falling means it is leaving, and that is the only
 *  signal there is. {@link #front} turns it into something with a memory: plus one while the rain climbs, minus one
 *  while it falls, and decaying toward nothing over {@link #TAIL} ticks after it stops moving, so the wind does not
 *  drop dead the instant vanilla's ramp happens to flatten. Everything else here is a function of it.
 *
 *  THE GUST. Wind arrives BEFORE rain does -- the outflow of a storm runs out ahead of the rain that made it, which is
 *  why the trees start moving while the sky over you is still clear. {@link #gust} is that: the wind's weather
 *  multiplier is raised by the front while the front is approaching, at full strength from the moment the curtain
 *  appears on the horizon, rather than rising with the rain the way a multiplier keyed to the rain level alone does.
 *
 *  THE LIGHT. Under a deep enough cloud the sky goes flat and faintly green: the direct sun is gone, so there are no
 *  shadows and no contrast, and what is left has been scattered through several kilometres of water. {@link #gloom} is
 *  strongest with a heavy storm bearing down and falls to NOTHING as the rain reaches the player, because past that
 *  the game's own weather darkening owns the picture and two answers to the same question is the R399 fault.
 *
 *  THE GAP. Light arrives at once and sound does not, and the seconds between a flash and its thunder are the one
 *  measurement of distance every player already knows how to take. {@link #gap} is that gap in ticks.
 *  {@link #SOUND} is not three hundred and forty metres a second, and the reason is worth writing down: this world is
 *  a metre to the block on the ground and something nearer a kilometre to the block in the sky, so a storm whose
 *  curtain stands a hundred and fifty blocks off is standing in for a storm a mile or two away. Timed at the true
 *  speed that gap is nine ticks -- half a second, which no one can count -- and the rule R367 is asking for would be
 *  invisible. Timed at {@link #SOUND} it is about two seconds at the horizon and nothing at all overhead, which is
 *  the rule, held exactly: the gap is linear in the distance and zero when the storm is on top of you.
 *
 *  Nothing here knows what a particle, a sound or a world is, which is the point: {@code AtmosphereCheckMain}
 *  exercises every line of it without the game. */
public final class AirStorm {
    private AirStorm() {}

    /** Below this rain level there is no storm to see yet; above it the player is INSIDE one and vanilla's own rain,
     *  darkening and thunder own the picture. Shared, so the curtain, the light and the thunder all agree on where
     *  the mod stops talking and the game starts. */
    public static final float START=.02F,INSIDE=.80F;
    /** Ticks the front outlives the last change in the rain level, so the wind eases rather than switching. */
    public static final int TAIL=200;
    /** How much a front at full strength raises the wind's weather multiplier by, ahead of its own rain. */
    public static final double GUST=2.2;
    /** Blocks a TICK the roll travels, at this world's sky scale. See the note above: a hundred and fifty
     *  blocks is about two seconds, and nothing overhead is no gap at all. */
    public static final double SOUND=4.2;
    /** Past this far the roll has spread out so much that it is no longer worth raising at all. */
    public static final double FARTHEST=420;
    /** How far off a front stands when its rain first starts to climb. The curtain is drawn at this distance, the
     *  gust is felt at it, and the thunder is timed off it, so it is one number and not three. */
    public static final double REACH=150;

    /** How far off the front is, from the rain level alone. The whole of {@link #REACH} as the level starts to move,
     *  and on top of the player by the time it has arrived; the same number falling and rising, because a storm
     *  leaving is a front walking away at the speed it came in at. */
    public static double range(double rain) {
        double progress=Math.clamp((rain-START)/(INSIDE-START),0,1);
        return REACH*(1-progress);
    }

    /** How far into a storm's arrival the world is: +1 while the rain is climbing, -1 while it is falling, decaying
     *  toward 0 over {@link #TAIL} ticks once it stops moving. */
    public static double front(double was,double rain,double previous) {
        if(rain>previous+1e-4) return 1;
        if(rain<previous-1e-4) return -1;
        if(was>0) return Math.max(0,was-1.0/TAIL);
        return Math.min(0,was+1.0/TAIL);
    }

    /** F20. A local storm's rain is a sample that steps every packet, and read raw the front would reverse on each
     *  step. So it is smoothed first, with a first-order filter of {@link #FRONT_TAU} ticks.  */
    public static final double FRONT_TAU=200,FRONT_BAND=.02;
    public static double smoothRain(double smooth,double rain) {return smooth+(rain-smooth)/FRONT_TAU;}

    /** F20. The front for a local storm, from smoothed rain and the level it last turned at. The front turns only once
     *  the smoothed rain has moved {@link #FRONT_BAND} from {@code hold}, so a wobble inside the band never flips it;
     *  inside the band it decays exactly as {@link #front} does after the rain stops moving. */
    public static double localFront(double was,double smooth,double hold) {
        double moved=smooth-hold;
        if(moved>FRONT_BAND) return 1;
        if(moved<-FRONT_BAND) return -1;
        if(was>0) return Math.max(0,was-1.0/TAIL);
        return Math.min(0,was+1.0/TAIL);
    }

    /** What the wind's weather multiplier gains from a front. Only an ARRIVING front gusts: the air behind a storm
     *  that has gone past is the calm, not the squall. */
    public static double gust(double front) {return GUST*Math.clamp(front,0,1);}

    /** How flat and green the light has gone, 0 to 1.
     *
     *  Needs a heavy storm -- a thunderstorm, or rain past the point where it stops being a shower -- and needs it to
     *  be still coming. It is gone by the time the player is standing in it. */
    public static double gloom(double rain,double thunder,double front) {
        if(front<=0) return 0;
        double heavy=Math.max(Math.clamp(thunder,0,1),Math.clamp((rain-.30)/.70,0,1));
        if(heavy<=0) return 0;
        // A heavy storm keeps a floor of its own under the rain: vanilla's darkening takes over inside it, but the storm's
        // cast does not switch off under the storm itself.
        double arrived=Math.clamp((rain-INSIDE)/(1-INSIDE),0,1);
        return heavy*Math.clamp(front,0,1)*Math.max(1-arrived,.55*heavy);
    }

    /** How long the wood goes on dripping after the rain stops, and how long it takes to let go of half of what it
     *  is holding. */
    public static final int WET=3600,HALF=600;

    /** R374. How hard it is still dripping, {@code elapsed} ticks after the rain stopped, 1 to 0.
     *
     *  R374's own word for this is that the rate must DECAY and not stop dead, and the difference is not decoration.
     *  A ramp down to zero says the wood holds a fixed amount of water and pays it out evenly, which is not what
     *  happens: what happens is that the wetter a thing is the faster it sheds, so the fall is steep at first and has
     *  a very long thin tail on it. That tail is the whole effect -- the drip a player hears ten minutes after the
     *  sky cleared, standing under one particular tree -- and it is what a linear ramp cannot produce.
     *
     *  A half every {@link #HALF} ticks, cut off at {@link #WET} where what is left is a drip every few seconds. */
    public static double drying(double elapsed) {
        if(elapsed<0) return 1;
        if(elapsed>=WET) return 0;
        return Math.pow(.5,elapsed/HALF);
    }
    /** How much longer a hollow goes on than the open ground beside it. Water runs OFF the slopes and INTO the
     *  hollows, so a hollow is still wet when the shoulder above it has dried: it starts with more and it drains
     *  last, which is one number and not two. */
    public static final double HOLLOW=3.4;

    /** Ticks between a flash and the sound of it, for a storm {@code distance} blocks off. Zero overhead, and linear
     *  in the distance, which is the whole of the rule a player counts. */
    public static double gap(double distance) {return Math.max(0,distance)/SOUND;}

    /** How loud a roll from {@code distance} blocks away arrives, 0 to 1, and how much of its edge is left. A near
     *  clap is a crack with a roll behind it; a far one has had every sharp thing in it bent away by the air and is a
     *  low roll and nothing else, which is why there are two sounds rather than one at two volumes. */
    public static double loudness(double distance) {return Math.clamp(1-Math.max(0,distance)/FARTHEST,0,1);}
    /** Whether a clap this far off still has its crack. */
    public static boolean close(double distance) {return distance<70;}
}
