package org.realisticworldgen.fabric;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverNetwork;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.SalmonRuns;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverFeatures;

/** R397. WHERE A REDD CAN BE, and nowhere else.
 *
 *  A redd is a nest a salmon digs in the bed of a stream: she turns on her side and beats a hollow in clean gravel,
 *  lays in it and covers it with the gravel she has moved, so what is there afterwards is a PIT with a MOUND just
 *  below it and the eggs under the mound. R397 asks that the mark be readable as a record of R310's run -- "follow a
 *  river up and the redds stop where the falls or the rapids beat them, so a player can read how far the run reached
 *  from the bed of the stream" -- and that it never appear where a salmon would never cut one.
 *
 *  So NOTHING HERE IS NOISE and nothing here is a probability over a region. Every clause is a field the model already
 *  computes, and the first three are the ones that do the work:
 *
 *  <ol>
 *  <li>THE RUN GOT HERE. {@link SalmonRuns} already walks the drainage from every river mouth upstream and stops at
 *      the first fall a fish cannot leap, so "where the fish actually got to" is a question that has been answered
 *      since R310. A redd needs {@link SalmonRuns#reaches} and, past that, {@link #HEAD_SHARE} of the way up: the
 *      lower river is a road and the top of it is the spawning ground.</li>
 *  <li>THE WATER MOVES. A redd is oxygenated by the current running THROUGH the gravel, which is the entire reason a
 *      salmon cuts one in a riffle instead of a pond. The coarse half of that is the reach's own
 *      {@link RiverNetwork#gradient}, bounded at BOTH ends -- below {@link #LEAST_GRADE} the water is not moving
 *      through anything and above {@link #MOST_GRADE} the bed is being torn out from under the eggs every spate. The
 *      fine half is {@link #moving}, at the block, and it is R396's own reading: a river in this game is a STAIRCASE,
 *      its treads are level, and the water is only falling at the risers -- so a block of water has a current through
 *      it when there is a riser within reach of it, and none at all when there is not.</li>
 *  <li>THE BED IS GRAVEL. {@link RiverNetwork#bedSediment} at the cell, and the actual block under the water at the
 *      block, because a model that says gravel over a bed the generator laid as stone is a redd cut in bedrock.</li>
 *  </ol>
 *
 *  And the three refusals R397 names by name: never on silt (the sediment class, and the fines round the nest), never
 *  in still water ({@link #moving}), never below the tidal reach ({@link #TIDAL} above sea level -- a fish spawns in
 *  fresh water, and a redd in the brackish is a redd drowned twice a day).
 *
 *  THE DEPTH BAND is the last of it and the most visible: "water a metre or two deep with current through it". Below
 *  {@link #LEAST_DEPTH} the redd dries or freezes; above {@link #MOST_DEPTH} it is a pool, the current is gone, and a
 *  player standing on the bank cannot see the eggs, which for a thing whose whole point is to be READ is a fault as
 *  real as putting it in the wrong place.
 *
 *  Everything above the block half is PURE -- a model, two integers, no level -- so {@code gradlew reddReport}
 *  measures the same sites the game cuts redds in rather than measuring a different thing that happens to agree. */
public final class Redds {
    private Redds() {}

    // ---------------------------------------------------------------- the coarse half: the model's own fields

    /** How far up its own run a reach must be before the fish stop travelling and start spawning, 0 at the sea and 1
     *  at the gravel. Not 1: R397 asks that redds "cluster" on the good gravel rather than sit in one ring round the
     *  very top of every branch, and a salmon that finds the right bed with a mile still to go spawns on it. */
    public static final double HEAD_SHARE=.55;
    /** How far from the channel's own centre line a redd may lie, in channel widths. Tighter than the run's
     *  ({@link SalmonRun#CHANNEL}) because a fish may swim at the margin and a redd is cut in the BED -- and tighter than
     *  the channel itself, because the first census render showed nests paving pool tails from one bank to the other,
     *  where a real bar of redds lies down the middle of the flow and thins to nothing at the banks. */
    public static final double CHANNEL=.8;
    /** How far UPSTREAM of a riser a redd may lie, in blocks: the tail of the pool above it. THIS is the clause that
     *  makes the nests cluster, and it was missing from the first version, which the census renders showed at once --
     *  every other clause here is a field of the COARSE CELL, so inside a qualifying cell every column of channel
     *  qualified, and a SMALL headwater came out paved for a hundred and ninety blocks at a stretch with straight cut-offs
     *  where one cell met the next. A salmon does not choose a cell. It chooses the place where a pool shallows into a
     *  riffle, because that is where the current turns DOWN through the gravel and carries oxygen to the eggs; and in
     *  this game's staircase river that place is a few blocks above the next step down. */
    public static final int TAIL_REACH=9;
    /** Blocks above sea level a redd must be: R397's "never below the tidal reach". */
    public static final int TIDAL=3;
    /** The band of reach gradient a redd sits in. Below the first there is no current through the gravel and the eggs
     *  smother; above the second the bed itself moves and they are washed out. Real redds sit between about a half and
     *  four per cent, which is what these are. */
    public static final double LEAST_GRADE=.005,MOST_GRADE=.045;
    /** How broken the water over a redd may be, on the model's own per-block rapid intensity. A redd is at the TAIL OF
     *  A POOL and the HEAD OF A RIFFLE -- where the water has just begun to break -- and not in the middle of a
     *  boulder rapid, where there is no gravel left to cut. */
    public static final double MOST_BROKEN=.38;
    /** The depth band, in blocks of water over the bed: R397's "a metre or two". The first version allowed three and a
     *  bit, and every site the census drew down its best channel stood in 2.7 to 3.0 blocks of water -- a pool, not the
     *  tail of one. */
    public static final double LEAST_DEPTH=.9,MOST_DEPTH=2.4;

    /** How good a column is as spawning gravel, 0 (never) to 1 (what a salmon would choose), from the model alone.
     *
     *  The three bands are MULTIPLIED rather than added, so no single clause can carry a site: a perfect depth on a
     *  dead-flat reach is still zero, which is R202's rule applied to a nest. */
    public static double gravelAt(PlanetModel model,SalmonRuns runs,int x,int z) {
        var column=model.column(x,z);
        if(!Double.isFinite(column.riverWater())||column.channelDistance()>=CHANNEL) return 0;
        if(column.riverWater()<=model.config.seaLevel()+TIDAL) return 0;
        // RR-15b. A bend can lie in another reach's drainage cell. Use the same cached
        // owner as SalmonRun.runBend for the run, progress, bedload, rapid and grade.
        long owner=model.channelOwner(x,z);
        if(owner==ChannelLayer.NO_OWNER||RiverFeatures.isRill(owner)) return 0;
        int cell=ChannelLayer.reachOf(owner);
        if(!runs.reaches(cell)) return 0;
        double progress;
        var grid=model.grid;
        if(cell==grid.cellAt(x,z)) progress=runs.progressAt(x,z);
        else {
            if(!Double.isFinite(column.water())||RiverTypes.standingWater(model,x,z,column)) return 0;
            // progressAt takes block coordinates. Only the run's cell lookup moves;
            // depth and the downstream step are still measured under the fish.
            var center=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
            progress=runs.progressAt(center[0],center[1]);
        }
        if(progress<HEAD_SHARE) return 0;
        // Silt is not gravel, and the model already classed every cell's bed.
        if(model.rivers.bedSediment(cell,Sediment.values()[model.sediment(cell)])!=Sediment.GRAVEL) return 0;
        // A cataract has no bed left to cut a nest in, whatever its gradient says.
        var rapid=model.rivers.rapid(cell);
        if(rapid!=null&&rapid.kind()==RiverNetwork.RapidClass.CATARACT) return 0;
        if(column.rapid()>MOST_BROKEN) return 0;
        double grade=model.rivers.gradient(cell);
        if(grade<LEAST_GRADE||grade>MOST_GRADE) return 0;
        double depth=column.riverWater()-column.height();
        if(depth<LEAST_DEPTH||depth>MOST_DEPTH) return 0;
        // The tail of a pool: a step down in the river's own water within reach -- and the reach is LONGEST DOWN THE
        // MIDDLE OF THE FLOW and shortens to nothing toward the banks. The census renders are why. With one fixed reach
        // the spawning ground above each step came out as a STRIPE across the river: its lower edge is the step, which
        // on a straight reach is a straight line, and its upper edge was the same line nine blocks up. A pool tail is a
        // lens, because the water shallowing into the riffle is the tongue down the thalweg, and a lens has a curved
        // upper edge whatever the step below it does. Asked last, because it reads more than one column.
        double across=column.channelDistance()/CHANNEL;
        int reach=(int)Math.round(TAIL_REACH*(1-across*across));
        if(reach<2) return 0;
        int tail=tailOfPool(model,x,z,column.riverWater(),reach);
        if(tail>reach) return 0;
        // Best in the middle of every band, right above the step, down the middle of the flow, and thickening toward
        // the head of navigation.
        return band(grade,LEAST_GRADE,MOST_GRADE)*band(depth,LEAST_DEPTH,MOST_DEPTH)
                *(1-.7*(tail-1)/(double)TAIL_REACH)*(1-across*across)
                *Math.min(1,(progress-HEAD_SHARE)/(1-HEAD_SHARE)+.35);
    }

    /** Blocks to the nearest column of channel, within {@link #TAIL_REACH}, whose water stands a WHOLE BLOCK lower than
     *  {@code water} -- the riser this column is the pool tail above -- or {@code Integer.MAX_VALUE} where there is none.
     *  Whole blocks, because that is what the generator builds: a river's surface is flat treads and one-block risers,
     *  and a smooth model surface that has fallen half a block has not yet made a step anybody can see. Eight rays out
     *  to the reach, nearest first. */
    public static int tailOfPool(PlanetModel model,int x,int z,double water) {return tailOfPool(model,x,z,water,TAIL_REACH);}
    /** The same, looking no further than {@code reach} blocks. */
    public static int tailOfPool(PlanetModel model,int x,int z,double water,int reach) {
        int level=(int)Math.floor(water);
        for(int r=2;r<=reach;r++) for(int i=0;i<8;i++) {
            double a=i*Math.PI/4;
            int px=x+(int)Math.round(Math.cos(a)*r),pz=z+(int)Math.round(Math.sin(a)*r);
            var there=model.column(px,pz);
            if(!Double.isFinite(there.riverWater())||there.channelDistance()>=SalmonRun.CHANNEL) continue;
            if(Math.floor(there.riverWater())<level) return r;
        }
        return Integer.MAX_VALUE;
    }
    /** One in the middle of a band, nothing at either edge, and smooth between. */
    private static double band(double value,double low,double high) {
        double u=(value-low)/(high-low);
        return u<=0||u>=1?0:Math.sin(Math.PI*u);
    }

    // ---------------------------------------------------------------- the fine half: the blocks under the fish

    /** How far a riser may be and still count as putting a current through this gravel, in blocks. R396's own reading
     *  of a river: within a tread the surface is LEVEL, the fall is at the risers, and a reach only runs because its
     *  risers are close together. Ten blocks is a reach a salmon would call moving water; fifty is a pond with a
     *  trickle at the end of it. */
    public static final int FLOW_REACH=10;
    /** The deepest water a redd may have over it, in blocks, as the block half counts it. */
    public static final int DEEPEST=3;
    /** Fines within this many blocks of the nest, and how many of them smother it. */
    public static final int SILT_LOOK=2,SILT_ENOUGH=3;

    /** Whether the water standing at {@code surfaceY} over a column is GOING anywhere: whether this same sheet of
     *  water either gives out within reach with water a block lower beyond it, or is fed by a sheet a block higher.
     *
     *  This is the one measurement R396 had to get right and the one a fixed window cannot make: a river's treads are
     *  fifty blocks long in a riffle and three in a drop, so a reading taken over any set distance either smears a
     *  short tread into nothing or misses a long one entirely. Asking instead for the NEAREST riser answers at every
     *  scale, costs at most eight rays of five steps, and is exactly what a redd needs to know. */
    public static boolean moving(LevelReader level,int surfaceY,int x,int z) {
        var cursor=new BlockPos.MutableBlockPos();
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4,dx=Math.cos(a),dz=Math.sin(a);
            for(int r=2;r<=FLOW_REACH;r+=2) {
                int px=x+(int)Math.round(dx*r),pz=z+(int)Math.round(dz*r);
                if(!level.hasChunkAt(px,pz)) break;
                cursor.set(px,surfaceY,pz);
                boolean here=level.getFluidState(cursor).is(FluidTags.WATER);
                cursor.set(px,surfaceY-1,pz);
                boolean under=level.getFluidState(cursor).is(FluidTags.WATER);
                // The sheet has given out and there is still water below it: that is a riser, and the water at this
                // block is on its way to it.
                if(!here&&under) return true;
                cursor.set(px,surfaceY+1,pz);
                // Or the tread above this one is within reach, which says the same thing from the other end.
                if(here&&level.getFluidState(cursor).is(FluidTags.WATER)) return true;
            }
        }
        return false;
    }

    /** The fines that kill a redd: mud, clay and the grey mud of R224, in the bed round the nest. Sand is not counted
     *  -- a salmon's gravel always has sand in it -- but mud in a streambed is a redd suffocated, and a player who
     *  tips a stack of it into the water over one has done exactly that. */
    public static boolean fines(BlockState state) {
        return state.is(Blocks.MUD)||state.is(Blocks.PACKED_MUD)||state.is(Blocks.MUDDY_MANGROVE_ROOTS)
                ||state.is(Blocks.CLAY)||state.is(WorldgenContent.GREY_MUD);
    }

    /** Whether the nest at this bed block is smothered: still water over it, or fines packed into the gravel round it.
     *  R397: "never on silt... in still water", and a block that goes visibly SILTED is how a player sees that rather
     *  than waiting on eggs that were never going to hatch. */
    public static boolean smothered(LevelReader level,BlockPos bed) {
        int surface=surfaceY(level,bed);
        if(surface<0) return true;
        if(!moving(level,surface,bed.getX(),bed.getZ())) return true;
        var cursor=new BlockPos.MutableBlockPos();
        int found=0;
        for(int dx=-SILT_LOOK;dx<=SILT_LOOK;dx++) for(int dz=-SILT_LOOK;dz<=SILT_LOOK;dz++) for(int dy=-1;dy<=0;dy++) {
            cursor.set(bed.getX()+dx,bed.getY()+dy,bed.getZ()+dz);
            if(!level.hasChunkAt(cursor.getX(),cursor.getZ())) continue;
            if(fines(level.getBlockState(cursor))&&++found>=SILT_ENOUGH) return true;
        }
        return false;
    }

    /** The surface of the water standing over a bed block, or -1 where there is none, where it is too deep for a redd,
     *  or where it is capped by anything but open air. A redd is in SHALLOW water a player can see into. */
    public static int surfaceY(LevelReader level,BlockPos bed) {
        var cursor=new BlockPos.MutableBlockPos();
        for(int up=1;up<=DEEPEST+1;up++) {
            cursor.set(bed.getX(),bed.getY()+up,bed.getZ());
            if(level.getFluidState(cursor).is(FluidTags.WATER)) continue;
            // The first thing that is not water. It has to be open air, and there has to have been water under it.
            return up>1&&level.getBlockState(cursor).isAir()?bed.getY()+up-1:-1;
        }
        return -1;
    }

    // The river painter uses source-rock gravel on current presets and plain gravel on legacy maps.
    private static final TagKey<Block> GRAVELS=TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"gravels"));

    public static boolean spawningGravel(BlockState state) {
        return state.is(Blocks.GRAVEL)||state.is(GRAVELS);
    }

    /** Whether a redd may be cut at this bed block: the model says the reach is spawning gravel, the block really is
     *  gravel, and the water over it is shallow, open and moving. The cheap half is asked first. */
    public static boolean canCut(LevelAccessor level,BlockPos bed) {
        if(!spawningGravel(level.getBlockState(bed))) return false;
        int surface=surfaceY(level,bed);
        if(surface<0) return false;
        var planet=MobSpawns.planet(level);
        if(planet==null) return false;
        if(gravelAt(planet,SalmonRuns.of(planet),bed.getX(),bed.getZ())<=0) return false;
        return moving(level,surface,bed.getX(),bed.getZ());
    }

    // ---------------------------------------------------------------- cutting one

    /** THE SHAPES a nest's mound takes below its pit, as (blocks downstream, blocks across) from the pit, for a nest
     *  whose hen worked to the right; {@link #cut} mirrors one to the left half the time.
     *
     *  A redd is an OVAL -- R397's "pale oval of cleaned, turned gravel" -- and the tailspill below the pit is the
     *  wide end of it, because the gravel the hen throws back spreads as it goes downstream. The first version of this
     *  laid the mound as a straight run of blocks down the flow, and drawn on a bed of vanilla gravel a three-block
     *  nest came out as a PLANK: a pale bar with ruler edges, the thing R168 fails first. A block world cannot draw an
     *  oval, but it can draw the one thing an oval has and a bar does not, which is being WIDER BELOW THE MIDDLE than at
     *  either end. So every shape here narrows to the pit above and to one block below, no two are the same outline,
     *  and none is a line. Two to four blocks of mound, which at a metre a block is a real redd's size. */
    static final int[][][] MOUNDS={
            {{1,0},{2,0},{2,1}},
            {{1,0},{2,0},{2,1},{3,0}},
            {{1,0},{2,-1},{2,0},{2,1}},
            {{1,0},{1,1},{2,0}}};

    /** A clean gravel patch, including the neighbouring cells the new water would touch.
     *  Avoid block entities, tagged building materials and reads across an unloaded edge. */
    private static boolean safeBed(LevelAccessor level,BlockPos at) {
        if(!RunningWater.loaded(level,at)||RunningWater.wouldRun(level,at)) return false;
        if(level instanceof ServerLevel server&&!server.getWorldBorder().isWithinBounds(at)) return false;
        for(var direction:Direction.values()) {
            var beside=level.getBlockState(at.relative(direction));
            if(beside.hasBlockEntity()||beside.is(EruptionWritesLevel.PLAYER_BUILT)) return false;
        }
        return !level.getBlockState(at).is(EruptionWritesLevel.PLAYER_BUILT);
    }

    /** Cut a redd at {@code bed}: the PIT here, and the MOUND downstream of it, which is where the eggs go. Returns
     *  the first block of the mound, or null if nothing could be cut.
     *
     *  The direction is read from the water itself -- the way to the nearest riser is downstream -- so a nest lies
     *  along its own river rather than along an axis, and two nests in the same reach are not the same stamp. */
    public static BlockPos cut(ServerLevel level,BlockPos bed) {
        return cut(level,bed,level.getGameRules());
    }

    static BlockPos cut(LevelAccessor level,BlockPos bed,GameRules rules) {
        // A run can reach good spawning gravel even when the fish may not dig it.
        // Read the current rule on every attempt in case it changed during the run.
        if(!rules.get(GameRules.MOB_GRIEFING)||!canCut(level,bed)) return null;
        // A redd is a waterlogged bed block: water where the gravel was. Only where that water would stand -- the bed
        // round it and under it holding it -- or the game runs it out into the next tread down (RunningWater).
        if(!safeBed(level,bed)) return null;
        int surface=surfaceY(level,bed);
        var down=downstream(level,surface,bed.getX(),bed.getZ());
        if(down==null) return null;
        var random=level.getRandom();
        var original=level.getBlockState(bed);
        if(!level.setBlock(bed,WorldgenContent.REDD.defaultBlockState()
                .setValue(ReddBlock.PART,ReddBlock.Part.PIT)
                .setValue(ReddBlock.STAGE,ReddBlock.Stage.EMPTY)
                .setValue(ReddBlock.WATERLOGGED,true),3)) return null;
        var tail=WorldgenContent.REDD.defaultBlockState()
                .setValue(ReddBlock.PART,ReddBlock.Part.TAIL)
                .setValue(ReddBlock.STAGE,ReddBlock.Stage.FRESH)
                .setValue(ReddBlock.WATERLOGGED,true);
        var first=layMound(bed,down,random.nextInt(MOUNDS.length),random.nextBoolean()?1:-1,
                at->moundSite(level,at),at->level.setBlock(at,tail,3));
        // A pit with no mound below it is not a redd: put the gravel back rather than leave half a nest.
        if(first==null) {
            var here=level.getBlockState(bed);
            if(here.is(WorldgenContent.REDD)&&here.getValue(ReddBlock.PART)==ReddBlock.Part.PIT)
                level.setBlock(bed,original,3);
            return null;
        }
        return first;
    }

    // Allow one block of drop in the streambed. Check every candidate against the same
    // loaded-water, building and border protections, including the other side of the pit.
    private static BlockPos moundSite(LevelAccessor level,BlockPos at) {
        if(!level.hasChunkAt(at)) return null;
        if(!spawningGravel(level.getBlockState(at))) {
            at=at.below();
            if(!spawningGravel(level.getBlockState(at))) return null;
        }
        return surfaceY(level,at)>=0&&safeBed(level,at)?at:null;
    }

    // A boulder may cover every cell of the chosen outline on a narrow bar. Try its
    // reflection, then the other outlines, only if there was nowhere to lay at all.
    static BlockPos layMound(BlockPos bed,int[] down,int shape,int side,
                             java.util.function.UnaryOperator<BlockPos> fit,
                             java.util.function.Predicate<BlockPos> place) {
        int checked=0;
        for(int attempt=0;attempt<2*MOUNDS.length;attempt++,side=-side) {
            BlockPos first=null;
            boolean attempted=false;
            for(var block:MOUNDS[(shape+attempt/2)%MOUNDS.length]) {
                int along=block[0],across=block[1]*side;
                // Across is -1, 0 or 1. Visit each of the seven possible cells at most once.
                int bit=1<<(along*3+across);
                if((checked&bit)!=0) continue;
                checked|=bit;
                var at=fit.apply(bed.offset(down[0]*along-down[1]*across,0,down[1]*along+down[0]*across));
                if(at==null) continue;
                attempted=true;
                if(place.test(at)&&first==null) first=at;
            }
            // Keep partial nests. Never switch outlines to retry a denied write.
            if(attempted) return first;
        }
        return null;
    }

    /** Direction to a lower tread, snapped to the nearer axis. Unlike {@link #moving}, a higher
     *  upstream tread alone cannot tell us where to place the mound.
     *
     *  SNAPPED, and that fixed a real fault. This used to return the SIGN of the ray's cosine and sine, and
     *  {@code Math.cos(PI/2)} is not zero but six times ten to the minus seventeen: a nest facing due north was laid
     *  diagonally, a chain of blocks touching only at their corners. A nest is laid along one axis and widens across
     *  the other ({@link #MOUNDS}), so the answer is one axis. */
    public static int[] downstream(LevelReader level,int surfaceY,int x,int z) {
        return downstream(surfaceY,x,z,p->level.hasChunkAt(p.getX(),p.getZ()),
                p->level.getFluidState(p).is(FluidTags.WATER));
    }

    static int[] downstream(int surfaceY,int x,int z,Predicate<BlockPos> loaded,Predicate<BlockPos> water) {
        var cursor=new BlockPos.MutableBlockPos();
        // Keep every established direction first. A narrow bend can cross a ray only
        // between the original samples, so retry those gaps only after a complete miss.
        for(int first=2;first<=3;first++) {
            for(int r=first;r<=FLOW_REACH;r+=2) for(int i=0;i<8;i++) {
                double a=i*Math.PI/4,dx=Math.cos(a),dz=Math.sin(a);
                int px=x+(int)Math.round(dx*r),pz=z+(int)Math.round(dz*r);
                cursor.set(px,surfaceY,pz);
                if(!loaded.test(cursor)||water.test(cursor)) continue;
                cursor.set(px,surfaceY-1,pz);
                if(water.test(cursor)) return axis(dx,dz);
            }
        }
        return null;
    }
    /** A direction snapped to the nearer axis: one of (1,0), (-1,0), (0,1), (0,-1). A diagonal goes to x. */
    public static int[] axis(double dx,double dz) {
        return Math.abs(dx)>=Math.abs(dz)-1e-9?new int[]{dx>=0?1:-1,0}:new int[]{0,dz>=0?1:-1};
    }

    // ---------------------------------------------------------------- what takes them

    /** How far a predator reaches for a nest, and how close a fish has to be to be guarding one. */
    public static final double ROB_REACH=3.2,GUARD_REACH=4.5;

    /** R397. Something turns a redd over: a bear (R304) at a rapid with no fish coming past it, a heron (R314) with
     *  nothing to strike at. Takes the nearest nest within {@code reach} that still has eggs in it and is NOT being
     *  guarded, and leaves the gravel turned and empty.
     *
     *  Returns the block it took, or null. The caller decides what that is worth to the animal; nothing here knows
     *  what a bear is.
     *
     *  Nothing is invented for this. R397 says to wire it to the animals that already work a river, so the whole of
     *  the predator side of the feature is one method that two existing goals call at the moment they already have --
     *  the moment they looked for a fish and there was not one. */
    public static BlockPos rob(ServerLevel level,BlockPos from,double reach) {
        return rob(level.getGameRules(),from,reach,()->SalmonRun.onRunReach(level,from),
                level::isLoaded,pos->ReddBlock.holdsEggs(level.getBlockState(pos)),
                pos->!guarded(level,pos)&&ReddBlock.tryTurnOver(level,pos));
    }

    // Read the live rule before the reach lookup, even for nests laid before a rule change.
    // Only a successful change to the nearest mound counts as a meal.
    static BlockPos rob(GameRules rules,BlockPos from,double reach,BooleanSupplier onRun,
                        Predicate<BlockPos> loaded,Predicate<BlockPos> eggs,Predicate<BlockPos> take) {
        if(!rules.get(GameRules.MOB_GRIEFING)||!onRun.getAsBoolean()) return null;
        int r=(int)Math.ceil(reach);
        BlockPos best=null;double closest=reach*reach;
        var cursor=new BlockPos.MutableBlockPos();
        for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) for(int dy=-2;dy<=1;dy++) {
            cursor.set(from.getX()+dx,from.getY()+dy,from.getZ()+dz);
            double d=cursor.distSqr(from);
            if(d>=closest||!loaded.test(cursor)||!eggs.test(cursor)) continue;
            closest=d;best=cursor.immutable();
        }
        return best!=null&&take.test(best)?best:null;
    }

    /** Whether a fish is standing over this nest. The hen that cut it holds station on it and drives off what comes
     *  near, so a predator has to wait for the guard to leave. */
    public static boolean guarded(ServerLevel level,BlockPos redd) {
        var box=new net.minecraft.world.phys.AABB(redd).inflate(GUARD_REACH);
        for(var fish:level.getEntitiesOfClass(net.minecraft.world.entity.animal.fish.Salmon.class,box)) {
            if(!fish.isAlive()||fish.entityTags().contains(SalmonRun.FRY_TAG)) continue;
            if(org.realisticworldgen.fabric.mob.SalmonRunGoal.guarding(fish,redd)) return true;
        }
        return false;
    }

    /** A drift of silt lifting off a nest, which is what a player sees where one is dying. Client-side, called from
     *  the block's own animate tick, so it costs nothing until somebody is standing on the bank. */
    public static void siltPlume(net.minecraft.world.level.Level level,BlockPos pos,net.minecraft.util.RandomSource random) {
        level.addParticle(new net.minecraft.core.particles.BlockParticleOption(
                        net.minecraft.core.particles.ParticleTypes.BLOCK,Blocks.MUD.defaultBlockState()),
                pos.getX()+random.nextDouble(),pos.getY()+1.0+random.nextDouble()*.4,pos.getZ()+random.nextDouble(),
                (random.nextDouble()-.5)*.02,.015,(random.nextDouble()-.5)*.02);
    }

    /** The most blocks of one nest the collapse will walk. The biggest mound is four and a pit is one, so this is a
     *  nest and a neighbour's, and never a whole bar. */
    static final int NEST_BLOCKS=8;

    /** A nest is ONE thing. When a player digs the eggs out of the mound, or a bear turns it over, the pit at its head
     *  goes back to gravel too, because the hollow is what the digging destroyed. Found by walking the nest itself --
     *  every redd block joined to this one, a block up or down allowed -- rather than by looking beside the broken
     *  block, because a mound is wider below than above ({@link #MOUNDS}) and its far corner is not next to its pit. */
    public static void collapse(ServerLevel level,BlockPos from) {
        var seen=new java.util.HashSet<BlockPos>();
        var open=new java.util.ArrayDeque<BlockPos>();
        open.add(from);seen.add(from);
        while(!open.isEmpty()&&seen.size()<=NEST_BLOCKS) {
            var here=open.poll();
            var state=level.getBlockState(here);
            if(!here.equals(from)&&state.is(WorldgenContent.REDD)&&state.getValue(ReddBlock.PART)==ReddBlock.Part.PIT) {
                level.setBlock(here,Blocks.GRAVEL.defaultBlockState(),3);
                continue;
            }
            for(var direction:Direction.Plane.HORIZONTAL) for(int dy=-1;dy<=1;dy++) {
                var next=here.offset(direction.getStepX(),dy,direction.getStepZ());
                if(seen.contains(next)||!level.isLoaded(next)||!level.getBlockState(next).is(WorldgenContent.REDD)) continue;
                seen.add(next);open.add(next);
            }
        }
    }
}
