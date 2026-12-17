package org.realisticworldgen.client;

/** R383. Whether a player is standing in a CORRIDOR, decided from eight numbers, kept where it can be checked.
 *
 *  A slot canyon's warning cannot be gated on a biome or on a landform the atmosphere lane does not own. The lane that
 *  is cutting the canyons is cutting them now, on its own branch, and what it lands will be a shape in the ground: a
 *  passage a block or two wide and twenty or more deep. So the test here is of the SHAPE and of nothing else, which
 *  means this works the day the canyons land without a line changing, and works as well in a gorge, a ravine or a
 *  narrow wash that nobody built on purpose -- all of which fill in a flood for exactly the same reason.
 *
 *  THE EIGHT NUMBERS are how far the ground stands above the player's own floor in each of the eight compass
 *  directions, within a few blocks. From them everything follows:
 *
 *  THE AXIS is the pair of opposite directions holding the most open way out -- which is the way the corridor runs,
 *  because a corridor is a place you can go one or two ways and not the other six. A PIT has no axis and must not be
 *  read as one: in a pit every direction is a wall, so {@link #corridor} additionally demands that the axis really is
 *  open, which is the line that tells a hole in the ground from a passage through it. A CLIFF FACE has walls on one
 *  side only, and {@link #walls} takes the LOWER of the two sides for the same reason: standing at the foot of one
 *  cliff in open country is not standing in a canyon and must not be warned about as though it were.
 *
 *  THE CONFINEMENT is how strongly the place is a corridor, and it is what a warning is scaled by: deeper walls and a
 *  clearer axis mean a place that fills faster and drains slower, and a shallow wash is a place to be told about
 *  quietly. It is never above one and never below nothing.
 *
 *  Nothing here knows about blocks, biomes, weather or particles, which is the point: {@code AtmosphereCheckMain}
 *  turns a flat plain, a pit, a cliff foot and a corridor at every orientation into eight numbers and checks that this
 *  says the right thing about each. */
public final class AirSlot {
    private AirSlot() {}

    /** Compass directions sampled, going clockwise from +X. Opposite of {@code d} is {@code d+4} modulo eight. */
    public static final int DIRS=8;
    /** How high a wall may stand at the corridor's more open end and still count as a way out, in blocks. A place with
     *  a twenty-block wall at both ends of it is a pit with a long plan, not a passage. */
    public static final int OPEN=3;
    /** The wall height at which a corridor is as confining as it gets, in blocks over the floor. */
    public static final double FULL=18;

    /** The axis a corridor runs along: the pair of opposite directions holding the single MOST OPEN way out.
     *
     *  The most open of the pair rather than the least, because of the blind slot. A passage that runs in from one
     *  side and stops has a wall at one end as high as the walls at its sides, and a rule that scored a pair by its
     *  worse end would score that pair below the side walls and read the canyon as running across itself. Scoring by
     *  the better end finds the way out, which is the thing a player in one needs to know about anyway. A PIT, where
     *  there is no open direction at all, is then excluded by {@link #ends} rather than here. */
    public static int axis(int[] rise) {
        int best=0,lowest=Integer.MAX_VALUE;
        for(int d=0;d<DIRS/2;d++) {
            int pair=Math.min(rise[d],rise[d+DIRS/2]);
            if(pair<lowest) {lowest=pair;best=d;}
        }
        return best;
    }

    /** How high the walls stand ACROSS a corridor running along {@code axis}: the lower of the two sides, because one
     *  wall and open country on the other side is a cliff foot and not a canyon. */
    public static int walls(int[] rise,int axis) {
        int across=(axis+2)%(DIRS/2);
        // The two sides are the pair perpendicular to the axis; the higher of the two diagonals counts for neither.
        int left=rise[across],right=rise[across+DIRS/2];
        return Math.min(left,right);
    }

    /** How shut in the corridor is at its MORE OPEN end: the lower of the two walls along the axis.
     *
     *  The lower, not the higher, because a blind slot that runs in from one side and stops is a real thing and is the
     *  worst place in the canyon to be caught -- there is one way out and it is the way the water is coming. What this
     *  has to exclude is a PIT, where there is no open end at all, and the lower of the two says that exactly. */
    public static int ends(int[] rise,int axis) {
        return Math.min(rise[axis],rise[axis+DIRS/2]);
    }

    /** Whether this is a corridor at all: walls at least {@code deep} on both sides across it, and a way out along it. */
    public static boolean corridor(int[] rise,int deep) {
        int axis=axis(rise);
        return walls(rise,axis)>=deep&&ends(rise,axis)<=OPEN;
    }

    /** How strongly confined the place is, 0 to 1: nothing outside a corridor, and full in a deep narrow one. */
    public static double confine(int[] rise,int deep) {
        if(!corridor(rise,deep)) return 0;
        int high=walls(rise,axis(rise));
        return Math.clamp((high-deep)/(FULL-deep),.25,1);
    }

    /** The unit step of direction {@code d}, x then z, going clockwise from +X. */
    public static int[] step(int d) {
        return switch(Math.floorMod(d,DIRS)) {
            case 0->new int[]{1,0};
            case 1->new int[]{1,1};
            case 2->new int[]{0,1};
            case 3->new int[]{-1,1};
            case 4->new int[]{-1,0};
            case 5->new int[]{-1,-1};
            case 6->new int[]{0,-1};
            default->new int[]{1,-1};
        };
    }
}
