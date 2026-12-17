package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.MountainCover;

/** R411. SURFACES SHOW WHAT THEY ARE MADE OF. The landscape evolution (R405-R410) leaves two thicknesses behind it on
 *  every cell: the sediment the rivers laid down ({@link PlanetModel#depositAt}) and the rock that failed off faces steeper
 *  than it holds and came to rest at their foot ({@link PlanetModel#talusAt}). The ground's own shape says the rest: a
 *  convex crest is where creep and wash strip a slope, a concave foot is where what they carry collects. So the surface
 *  pass asks this, per dry column, what the top of the ground is made of:
 *
 *  <ul>
 *  <li>SCREE where talus lies: the rock's own gravel, with a clast of the rock itself here and there, as an apron at the
 *      foot of a face and never on the face;</li>
 *  <li>COLLUVIUM round it: thin, stony soil, coarse dirt at the top;</li>
 *  <li>FOOT, the concave footslopes where what creep and wash carry down collects: deeper soil, its grass kept;</li>
 *  <li>BEDROCK on the stripped convex crests of steep ground: no soil, the lithology itself;</li>
 *  <li>ALLUVIUM on valley floors and basin fills, where the rivers laid sediment on gentle ground: deep soil, and on the
 *      dry country's fans a gravel surface in patches.</li>
 *  </ul>
 *
 *  R413's hillslope position ({@link PlanetModel#hillslope}) weights the three classes drawn from the ground's shape: the
 *  convexity a crest is stripped by counts for more on a crest, and the concavity a foot gathers soil and scree by counts
 *  for more at a foot or in a ravine's hollow (POSITION_LOW, POSITION_HIGH).
 *
 *  Every class is concentrated where its cause is strongest and thins to nothing by a dither on its own threshold, so no
 *  class lays a uniform sheet (the biome skill's first failure mode) and no edge is a contour of the coarse grid.
 *  {@link #classify} is the one rule: the surface pass, {@code SurfaceReportMain}'s census and its tests all read it.
 *
 *  The dune fields and R386's oases put two more causes in front of the landscape's own, because each is laid on top of
 *  whatever the landscape left:
 *
 *  <ul>
 *  <li>SAND where the wind's sand lies ({@link PlanetModel.Sample#sand}, the aeolian layer the sampler laid last): the
 *      region's sand, through the whole depth of the dune -- a dune is sand to its foot, not a skin on rock. Only inside
 *      the deserts the biome field itself names, which is where {@code DesertDunes} lays any sand at all.</li>
 *  <li>OASIS in an oasis's dense green ({@link org.realisticworldgen.planet.Oases#green}): soil, where the water table
 *      keeps the ground damp, thinning out to the desert at a ragged edge. The pond, its rim and its salt are laid with
 *      the ground by the chunk generator, not here.</li>
 *  </ul> */
public final class Surfaces {
    private Surfaces() {}

    public enum Kind {NONE,SCREE,COLLUVIUM,FOOT,BEDROCK,ALLUVIUM,FAN,SAND,OASIS}

    /** Metres of the wind's sand over a column before it is SAND: under this the sheet is thinner than the top block's
     *  own rounding and the column shows what is under it. */
    public static final double SAND_MIN=.5;
    /** R386. How dense an oasis's green must be for the ground under it to be soil, and how far the dither moves that edge. */
    static final double OASIS_GREEN=.18,OASIS_RAG=.10;
    /** Blocks of soil an oasis's green keeps: a grass top over dirt. */
    public static final int OASIS_SOIL=3;

    /** Whether the wind's sand lies on a column deep enough to be what its surface is made of. */
    public static boolean sanded(PlanetModel.Sample s) {return s.sand()>=SAND_MIN;}
    /** Blocks of sand the surface pass lays in a SAND column: the whole aeolian layer, and one block into the ground
     *  under it so a thin sheet over rock is sand to the rock. */
    public static int sandDepth(PlanetModel.Sample s) {return s.sand()<SAND_MIN?0:(int)Math.ceil(s.sand())+1;}

    /** Scree: talus lies on a coarse cell (64 m on SMALL) and is interpolated smooth across it, so the field alone would
     *  pave a whole mountainside -- measured at seed 847, SMALL's window at -4736 -128 came out 36% scree and 33%
     *  colluvium. The field says a district HAS talus; the ground's own concavity over eight blocks says where in it the
     *  talus came to rest, at the foot of a face. The score is talus over SCREE_TALUS times that concavity over
     *  SCREE_CONCAVE: scree over 1, colluvium over COLLUVIUM_SCORE. */
    static final double SCREE_TALUS=4.0,SCREE_CONCAVE=1.2,COLLUVIUM_SCORE=.4;
    /** Scree is an apron: ground steeper than this is the face the talus fell from, which keeps its rock. */
    static final double SCREE_MAX_SLOPE=.9;
    /** Convex crests: a slope over CREST_SLOPE convex by more than CREST_CURVE blocks over eight blocks is stripped to
     *  rock. Over four blocks the lip of every step of stepped country qualified, and the crests came out as ruled
     *  parallel lines (27% of SMALL's window at 3200 2688); over eight, a step's lip lies on a straight slope. */
    static final double CREST_SLOPE=.7,CREST_CURVE=1.6;
    /** Concave footslopes: concavity over eight blocks past this, on ground between the two slopes, keep a deeper soil. */
    static final double FOOT_CURVE=1.0,FOOT_MIN=.12,FOOT_MAX=.7;
    /** Metres of river sediment at which gentle ground is an alluvial floor, the slope it must be under, and the moisture
     *  under which its surface is a fan's gravel rather than a meadow's soil. */
    static final double ALLUVIUM_DEPOSIT=1.0,ALLUVIUM_SLOPE=.2,FAN_MOISTURE=.35;
    /** How much the hillslope position (R413) scales the cause of each shape class: the curvature a crest's bedrock and a
     *  foot's soil and scree are read from counts POSITION_LOW times on the wrong end of the slope and POSITION_HIGH times
     *  on the right one. */
    static final double POSITION_LOW=.6,POSITION_HIGH=1.4;
    /** VF-3: the planed-metres mark (the field is interpolated, so a floor's edge fades through it) and the wall slope (tan 30 degrees, the
     *  softest rock's critical angle) past which a planed column is a wall and keeps its rock. */
    public static final double PLANED_MARK=.5,PLANED_SLOPE=.58;
    /** How far the dither moves a threshold, as a share of it: the ragged edge. */
    static final double RAG=.35;
    /** The most of any stretch of ground scree or rimrock may cover, however strong its cause. */
    static final double MOST=.7;
    /** Blocks of scree an apron lays, and of soil an alluvial floor and a footslope keep at least. */
    public static final int SCREE_DEPTH=2,ALLUVIUM_SOIL=4,FOOT_SOIL=3;
    private static final long SALT=0x5A5F4CE5L;

    /** The ordinary mountain override, shared with its preview without building a landform census.
     * Named surfaces are excluded by the caller; a river's planed floor keeps its own material here. */
    public static MountainCover.Result mountainCover(PlanetModel model,PlanetModel.Sample s,int x,int z,
                                                     double slope,double concave4,double concave8) {
        var face=model.grid.facePoint(x,z);
        if(!MountainCover.eligible(s.height(),model.config.seaLevel(),model.reliefAt(face.face(),face.u(),face.v()),
                s.water(),s.channelDistance(),s.sand())||model.planedAt(x,z)>PLANED_MARK)return null;
        return MountainCover.evaluate(s.temperature(),s.moisture(),s.uplift(),slope,concave4,concave8,
                model.talusAt(x,z),model.depositAt(x,z));
    }

    /** Whether a scree or fan column shows a clast of the rock itself at its top rather than its gravel. */
    public static boolean clast(long seed,int x,int z) {return Noise.value(seed^SALT^0x17L,x/2.3,0,z/2.3)>.55;}

    /** What the top of a dry column is made of. {@code slope} is rise over run across eight blocks; {@code concave4} and
     *  {@code concave8} are the mean height four and eight blocks off in the four directions less the column's (positive in
     *  a hollow, negative on a crest), as the surface pass computes them. */
    public static Kind classify(PlanetModel model,PlanetModel.Sample s,int x,int z,double slope,double concave4,double concave8) {
        // R386 and R385 first: each is laid over whatever the landscape left under it. The oasis's green before the sand,
        // though the two never share a column where the green is dense: the dunes stand back from the green (Oases.clearance).
        if(model.oases().touches(x,z)) {
            double green=model.oases().green(x,z);
            if(green>0&&green>OASIS_GREEN+OASIS_RAG*Noise.value(model.seed^SALT^0x0A5L,x/7.3,0,z/7.3)) return Kind.OASIS;
        }
        if(sanded(s)) return Kind.SAND;
        // VF-3 (design 3.3): ALLUVIUM, NEVER BARE ROCK. A column the valley-floor planation took ground off (or laid its floor on) is the
        // river's floodplain: the type's floor soil at least ALLUVIUM_SOIL blocks deep, whatever the rock under it. Bare rock shows only in
        // the walls, steeper than the softest rock's critical angle.
        if(slope<PLANED_SLOPE&&model.planedAt(x,z)>PLANED_MARK) {
            double[] type=model.floorTypeAt(x,z);
            return floorKind(type==null?0:type[0],type==null?1:type[1],s.moisture(),Noise.value(model.seed^SALT^0x9L,x/11.0,0,z/11.0));
        }
        double rag=(Noise.value(model.seed^SALT,x/9.7,0,z/9.7)*.7+Noise.value(model.seed^SALT^0x3L,x/3.3,0,z/3.3)*.3)*RAG;
        double talus=model.talusAt(x,z);
        // R413's hillslope position (0 at a foot or in a thalweg, 1 on a crest), which sees the ravines' interfluves and
        // hollows and the hills' crests and feet where the eight-block curvature sees only the ground under the column:
        // a crest is stripped harder and a foot gathers more. Read only where a class drawn from the ground's shape could
        // stand, since it costs about a sampler displacement.
        double crestward=1,footward=1;
        boolean shaped=slope<SCREE_MAX_SLOPE&&talus>0&&concave8>0
                ||slope>CREST_SLOPE*(1-RAG)&&concave4<0&&concave8<0
                ||concave8>0&&slope>FOOT_MIN&&slope<FOOT_MAX;
        if(shaped) {
            double position=model.hillslope(x,z).position();
            crestward=POSITION_LOW+(POSITION_HIGH-POSITION_LOW)*position;
            footward=POSITION_LOW+(POSITION_HIGH-POSITION_LOW)*(1-position);
        }
        double score=talus/SCREE_TALUS*Math.max(0,concave8)/SCREE_CONCAVE*footward;
        // Scree and rimrock by COVERAGE, not by a threshold: how strong the cause is decides what share of the ground the
        // class may take, never all of it, and a blotchy field decides where. A valley shoulder convex far past any
        // threshold drew one unbroken band of rock round a whole valley (SMALL's window at 6272 6784) however the threshold
        // was dithered; by coverage it is rock for a stretch and grassed for the next.
        if(slope<SCREE_MAX_SLOPE&&score>1&&blotch(model.seed^0x51L,x,z)<Math.min(MOST,.25+.5*(score-1))) return Kind.SCREE;
        double crest=-concave8/CREST_CURVE*crestward;
        if(slope>CREST_SLOPE*(1+rag)&&concave4<0&&crest>1&&blotch(model.seed^0x52L,x,z)<Math.min(MOST,.2+.45*(crest-1))) return Kind.BEDROCK;
        if(slope<SCREE_MAX_SLOPE&&score>COLLUVIUM_SCORE*(1+rag)) return Kind.COLLUVIUM;
        if(concave8*footward>FOOT_CURVE*(1+rag)&&slope>FOOT_MIN&&slope<FOOT_MAX) return Kind.FOOT;
        double deposit=model.depositAt(x,z);
        if(slope<ALLUVIUM_SLOPE&&deposit>ALLUVIUM_DEPOSIT*(1+rag))
            return s.moisture()<FAN_MOISTURE&&Noise.value(model.seed^SALT^0x9L,x/11.0,0,z/11.0)>0?Kind.FAN:Kind.ALLUVIUM;
        return Kind.NONE;
    }

    /** VF-3 (design 3.3), alluvium BY TYPE: the surface of a planed floor column from its reach. A braided or high-Phi floor (aggradation share
     *  {@link #COARSE_PHI} and over) lays its bars of gravel along the channel (within {@link #BAR_REACH} of the floor's half width), soil
     *  behind them; any other floor is soil, except that a dry one (moisture under {@link #FAN_MOISTURE}) shows patches of gravel where
     *  the dither is positive. Backswamp mud and clay are the painter's (they are not a soil kind). */
    public static Kind floorKind(double phiShare,double reachShare,double moisture,double dither) {
        if(phiShare>=COARSE_PHI) return reachShare<BAR_REACH?Kind.FAN:Kind.ALLUVIUM;
        return moisture<FAN_MOISTURE&&dither>0?Kind.FAN:Kind.ALLUVIUM;
    }
    public static final double COARSE_PHI=.6,BAR_REACH=.6;

    /** A blotchy field in 0..1: patches twenty-odd blocks across with ragged edges. */
    static double blotch(long seed,int x,int z) {
        return .5+.5*(Noise.value(seed^SALT,x/23.0,0,z/23.0)*.75+Noise.value(seed^SALT^0x7L,x/6.5,0,z/6.5)*.25);
    }

}
