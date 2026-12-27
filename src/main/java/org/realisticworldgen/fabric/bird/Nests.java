package org.realisticworldgen.fabric.bird;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.fabric.wood.Hollows;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.LongFunction;
import java.util.function.Predicate;

/** R336, R366. WHERE a nest of each kind belongs, and how a bird finds one.
 *
 *  R336 asks for "a nest in a real place chosen for the bird", and this is the half of that which the block cannot
 *  answer: {@link BirdNestBlock#canSurvive} says what a nest may sit on, and this says where to go looking. One method
 *  a kind, so a new bird is a {@link BirdNestBlock.Kind} and a reach and nothing else -- which is the whole point of
 *  putting it here rather than in the heron.
 *
 *  THE COLONY SEARCH IS THE ONE THAT MATTERS, and the first version of it ate itself. Half the birds queued behind the
 *  heron are colonial -- gannets on a ledge, herons in a heronry, weavers in one tree -- and a colony is not a spawn
 *  setting or a group size. It is one rule: BEFORE looking for a place of your own, look for a nest of your own kind
 *  and put yours BESIDE it.
 *
 *  BESIDE is the whole word. Reported from play: a dozen herons "all crowded on a single block". Every one of them
 *  found the same neighbour and was handed the same answer, because nothing in the rule knew what the OTHER birds
 *  looking at that same moment had already chosen. A colony rule needs three things and had one:
 *  <ol>
 *  <li>SPACING. A site is only a site if it is {@link #APART} blocks from every nest and every claim already there.</li>
 *  <li>CLAIMS. "Taken" means a bird has CHOSEN it, not that a bird is standing on it. Two birds deciding in the same
 *      tick must not be able to choose the same block, so the caller passes in what its own kind has already claimed
 *      and {@link #spread} refuses those as firmly as it refuses a nest that is already built.</li>
 *  <li>A REFUSAL. When a colony is full or its canopy has no room left, the answer is NULL and the bird goes and does
 *      something else. It is never a shared block. That is the one outcome this rule must not have.</li>
 *  </ol>
 *  {@link #spread} is the arithmetic of all three and takes no level at all, so a dozen birds round one anchor can be
 *  run offline in a test and asserted to come out on a dozen different blocks -- which is how the reported fault is
 *  actually held down, because no render will ever show it.
 *
 *  Every search here walks out in expanding rings and stops at the first hit, so a bird standing under a good tree
 *  costs a handful of block reads and a bird in the open costs the reach once, at a state change and never in a tick
 *  loop. */
public final class Nests {
    private Nests() {}

    /** How far out a bird looks for a place of its own, and how far it looks for one of its own kind's nests. Company
     *  is worth going further for than a good branch is. */
    public static final int SITE_LOOK=28,COLONY_LOOK=64;
    /** THE FRAMEWORK'S OWN CROWDING, which is what a bird gets when it does not care: a heronry's. A bird that DOES
     *  care carries its own in {@link BirdBehaviour.Colony}, because R344's gannetry is nests one neck-length apart
     *  and R297's ledges are crowded by definition, and those are this rule with different numbers rather than a
     *  different rule. These three stayed constants for as long as one bird used them.
     *
     *  How many nests one colony site will hold before a bird looks for a place of its own instead. A heronry is
     *  several nests in one tree, not a hundred. */
    public static final int COLONY_FULL=6;
    /** How far apart two nests in one colony stand, in blocks: far enough that they are two nests and not one pile.
     *  Two was too close -- nests of the same kind at two blocks read as a single lump from any distance. */
    public static final int APART=3;
    /** How far from the first nest a colony spreads. Wide enough to hold {@link #COLONY_FULL} nests at {@link #APART}
     *  and still be one grove rather than a scatter across a wood. */
    public static final int SPREAD=7;

    /** A nest of the given kind already standing within {@link #COLONY_LOOK}, or null. This is the colony: a bird that
     *  finds one puts its own beside it, so the second heron to nest in a wood joins the first. */
    public static BlockPos colony(LevelReader level,BlockPos from,BirdNestBlock.Kind kind) {
        var found=near(level,from,COLONY_LOOK,kind,1);
        return found.isEmpty()?null:found.getFirst();
    }
    /** Every nest of a kind within a reach, nearest first, up to a limit. The census reads this too. */
    public static List<BlockPos> near(LevelReader level,BlockPos from,int reach,BirdNestBlock.Kind kind,int most) {
        if(level instanceof ServerLevel server&&reach>=0&&reach<=COLONY_LOOK&&most>0) {
            var source=server.getChunkSource();
            return nearLoaded(from,reach,most,level.getMinSectionY(),state->isNest(state,kind),key->{
                var chunk=source.getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
                return chunk==null?null:chunk.getSections();
            });
        }
        var out=new ArrayList<BlockPos>();
        var cursor=new BlockPos.MutableBlockPos();
        for(int r=0;r<=reach&&out.size()<most;r++) {
            for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) {
                if(r>0&&Math.max(Math.abs(dx),Math.abs(dz))!=r) continue;
                if(!level.hasChunkAt(from.getX()+dx,from.getZ()+dz)) continue;
                // A colony is a place, not a column: a heronry's nests are at different heights in one canopy.
                for(int dy=-8;dy<=8;dy++) {
                    cursor.set(from.getX()+dx,from.getY()+dy,from.getZ()+dz);
                    var state=level.getBlockState(cursor);
                    if(!isNest(state,kind)) continue;
                    out.add(cursor.immutable());
                    if(out.size()>=most) return out;
                }
            }
        }
        return out;
    }
    /** One synchronous search. The 17-block band always intersects exactly two section heights.
     *  Visit chunks lazily so a bird reusing its own nest never has to inspect the whole colony. */
    static List<BlockPos> nearLoaded(BlockPos from,int reach,int most,int minSectionY,
                                     Predicate<BlockState> matches,LongFunction<LevelChunkSection[]> ready) {
        return nearLoaded(from,reach,most,minSectionY,matches,ready,p->true);
    }
    // Palette checks only see the state. Test claims, access and occupancy at the actual position
    // before counting a hit, so a blocked or occupied first choice never hides a free one.
    static List<BlockPos> nearLoaded(BlockPos from,int reach,int most,int minSectionY,
                                     Predicate<BlockState> matches,LongFunction<LevelChunkSection[]> ready,
                                     Predicate<BlockPos> usable) {
        var out=new ArrayList<BlockPos>();
        int x0=(from.getX()-reach)>>4,z0=(from.getZ()-reach)>>4;
        int width=((from.getX()+reach)>>4)-x0+1,depth=((from.getZ()+reach)>>4)-z0+1;
        int low=from.getY()-8,high=from.getY()+8,base=low>>4;
        var seen=new boolean[width*depth];
        var layers=new LevelChunkSection[seen.length*2];
        // Same order as the original square rings: radius, then x, z, and finally bottom to top.
        for(int r=0;r<=reach;r++)for(int dx=-r;dx<=r;dx++) {
            int step=Math.abs(dx)==r?1:2*r;
            for(int dz=-r;dz<=r;dz+=step) {
                int x=from.getX()+dx,z=from.getZ()+dz;
                int cx=x>>4,cz=z>>4,slot=(cz-z0)*width+cx-x0;
                if(!seen[slot]) {
                    seen[slot]=true;
                    var sections=ready.apply(ChunkPos.pack(cx,cz));
                    if(sections==null)continue;
                    for(int i=0;i<2;i++) {
                        int index=base+i-minSectionY;
                        if(index<0||index>=sections.length)continue;
                        var section=sections[index];
                        if(!section.hasOnlyAir()&&section.maybeHas(matches))layers[2*slot+i]=section;
                    }
                }
                for(int i=0;i<2;i++) {
                    var section=layers[2*slot+i];
                    if(section==null)continue;
                    int bottom=(base+i)<<4;
                    for(int y=Math.max(low,bottom);y<=Math.min(high,bottom+15);y++) {
                        if(!matches.test(section.getBlockState(x&15,y&15,z&15)))continue;
                        var hit=new BlockPos(x,y,z);
                        if(!usable.test(hit)) continue;
                        out.add(hit);
                        if(out.size()>=most)return out;
                    }
                }
            }
        }
        return out;
    }
    /** How many nests of a kind a colony site holds, which is what says whether it is full and what a census counts.
     *  The reach is the colony's own spread, so a gannetry packed into six blocks of ledge is not counted as full by
     *  the nests of the gannetry along the cliff from it. */
    public static int colonySize(LevelReader level,BlockPos at,BirdNestBlock.Kind kind,BirdBehaviour.Colony colony) {
        return near(level,at,colony.spread(),kind,colony.full()*3).size();
    }
    /** The same at the framework's own spacing, which is what a census that names no bird asks. */
    public static int colonySize(LevelReader level,BlockPos at,BirdNestBlock.Kind kind) {
        return colonySize(level,at,kind,BirdBehaviour.LOOSE);
    }

    /** A place for a nest of the given kind, within reach of a bird standing at {@code from}, or null.
     *
     *  A COLONIAL BIRD ASKS FOR COMPANY FIRST. If there is a nest of its kind about and its site is not full, the
     *  answer is a free spot beside that one; only a bird that finds nowhere, or finds it crowded, goes and looks for
     *  ground of its own. BN-9: {@code claimed} is every nest cell any species has chosen near the bird and {@code free}
     *  says whether a cell is unclaimed ({@link NestClaims}), so no site is ever handed to two pairs. */
    public static BlockPos site(LevelReader level,BlockPos from,BirdBehaviour.Kind bird,Collection<BlockPos> claimed,
                                Predicate<BlockPos> free,RandomSource random) {
        var kind=bird.nest();
        var colony=bird.colony();
        if(colony.joins()) {
            var neighbour=colony(level,from,kind);
            if(neighbour!=null&&colonySize(level,neighbour,kind,colony)+claimedNear(claimed,neighbour,colony)<colony.full()) {
                // Everything already in this grove, built or merely chosen, is something the new nest must stand clear
                // of. Passing the claims in is what stops two birds deciding on one block in the same tick.
                var busy=new java.util.ArrayList<>(near(level,neighbour,colony.spread(),kind,colony.full()*3));
                busy.addAll(claimed);
                var beside=spread(neighbour,colony.spread(),colony.apart(),busy,at->holds(level,at,kind)&&free.test(at),random);
                if(beside!=null) return beside;
            }
        }
        var own=own(level,from,bird,free,random);
        // Even a place of its own has to stand clear of what its neighbours have chosen, or two birds that both failed
        // to find a colony can still land on the same branch.
        return own!=null&&clear(own,colony.apart(),claimed)?own:null;
    }
    /** THE ARITHMETIC OF A COLONY, with no level in it and nothing to mock: an anchor, how far the colony spreads, how
     *  far apart its nests stand, everything already there or already chosen, and a test for whether a block would hold
     *  a nest at all. Returns a free, spaced spot or NULL -- never something already taken.
     *
     *  It is pulled out here precisely because the fault it fixes cannot be seen in a render. A dozen birds round one
     *  anchor is a loop in a test, and the assertion is that the dozen answers are a dozen different blocks. */
    public static BlockPos spread(BlockPos anchor,int reach,int apart,java.util.Collection<BlockPos> taken,
                                  java.util.function.Predicate<BlockPos> holds,RandomSource random) {
        // Tried nearest-out, so a colony fills in tightly round its first nest instead of scattering to the edges.
        for(int ring=apart;ring<=reach;ring++) {
            for(int k=0;k<12;k++) {
                double angle=random.nextDouble()*Math.PI*2;
                int dx=(int)Math.round(Math.cos(angle)*ring),dz=(int)Math.round(Math.sin(angle)*ring);
                if(dx==0&&dz==0) continue;
                // A canopy is not flat, so a colony spreads up and down it as well as across.
                for(int dy=0;dy<=2;dy++) for(int sign=1;sign>=-1;sign-=2) {
                    var at=anchor.offset(dx,dy*sign,dz);
                    if(!clear(at,apart,taken)) continue;
                    if(holds.test(at)) return at;
                    if(dy==0) break;
                }
            }
        }
        return null;
    }
    /** Whether a position stands clear of everything already taken. */
    public static boolean clear(BlockPos at,int apart,java.util.Collection<BlockPos> taken) {
        for(var other:taken) {
            if(other==null) continue;
            // Horizontal spacing is what reads as two nests; a nest directly above another is still one pile.
            int dx=Math.abs(other.getX()-at.getX()),dz=Math.abs(other.getZ()-at.getZ());
            if(Math.max(dx,dz)<apart&&Math.abs(other.getY()-at.getY())<apart) return false;
        }
        return true;
    }
    /** How many of the claims fall in this colony, so a full one is full whether its nests are built yet or not. */
    private static int claimedNear(java.util.Collection<BlockPos> claimed,BlockPos anchor,BirdBehaviour.Colony colony) {
        int n=0;
        for(var at:claimed) if(at!=null&&at.distSqr(anchor)<=(double)colony.spread()*colony.spread()*4) n++;
        return n;
    }
    /** Ground of its own, looked for the way each kind of nest is actually placed (BN-9: {@link NestSites} for every site
     *  but the canopy and the bore). */
    private static BlockPos own(LevelReader level,BlockPos from,BirdBehaviour.Kind bird,Predicate<BlockPos> free,RandomSource random) {
        var finder=bird.finder();
        // R303, R307. A HOLLOW a bird bores is not found in a column the way a cup or a scrape is: it is CUT, into a dead
        // or dying trunk, by the bird that nests in it, and the finding is the wood's own business (Hollows.nestSite).
        if(finder==NestSites.Finder.BORE) {
            var at=org.realisticworldgen.fabric.wood.Hollows.nestSite(level,from,random);
            return at!=null&&free.test(at)?at:null;
        }
        if(finder==NestSites.Finder.CANOPY) {
            var kind=bird.nest();
            var cursor=new BlockPos.MutableBlockPos();
            for(int k=0;k<24;k++) {
                int x=from.getX()+random.nextInt(SITE_LOOK*2+1)-SITE_LOOK;
                int z=from.getZ()+random.nextInt(SITE_LOOK*2+1)-SITE_LOOK;
                var found=inCanopy(level,cursor,x,z,from.getY(),kind);
                if(found!=null&&free.test(found)) return found;
            }
            return null;
        }
        java.util.List<BlockPos> mates=finder==NestSites.Finder.GROUND_BURROW?near(level,from,NestSites.COLONY_FAR+4,BirdNestBlock.Kind.BURROW,NestSites.COLONY_MOST):List.of();
        var found=NestSites.find(new NestSites.LevelTerrain(level),finder,bird.species(),from,random,mates,free);
        return found==null?null:found.pos();
    }
    /** In a tree: walked DOWN from well above, so what is found is the TOP of a canopy and not a gap inside one. A
     *  platform goes on top of the leaves, a cup into the fork where a log meets them, a purse under a branch tip. */
    private static BlockPos inCanopy(LevelReader level,BlockPos.MutableBlockPos cursor,int x,int z,int fromY,
                                     BirdNestBlock.Kind kind) {
        if(!level.hasChunkAt(x,z)) return null;
        for(int y=fromY+28;y>fromY-8;y--) {
            cursor.set(x,y,z);
            if(!level.getBlockState(cursor).is(BlockTags.LEAVES)) continue;
            var at=kind==BirdNestBlock.Kind.WOVEN?cursor.below():cursor.above();
            if(!holds(level,at,kind)) return null;
            // A cup wants a fork, which is a log within a block or two of the leaves it sits in.
            if(kind==BirdNestBlock.Kind.CUP&&!nearLog(level,at)) return null;
            return at.immutable();
        }
        return null;
    }
    private static boolean nearLog(LevelReader level,BlockPos at) {
        for(var side:net.minecraft.core.Direction.values())
            if(level.hasChunkAt(at.relative(side))&&level.getBlockState(at.relative(side)).is(BlockTags.LOGS)) return true;
        return false;
    }
    /** Whether a nest of this kind would stand at this position and there is room for it. A hollow is the exception
     *  that proves the rule: it does not stand IN a space, it is cut INTO wood, so the place that holds one is a log a
     *  hole can be cut in -- or a hollow standing open and empty, which a bird moves straight into. */
    public static boolean holds(LevelReader level,BlockPos at,BirdNestBlock.Kind kind) {
        if(!level.hasChunkAt(at)) return false;
        var here=level.getBlockState(at);
        if(kind==BirdNestBlock.Kind.BURROW) {
            // An abandoned burrow is reused; else earth with a legal mouth (a bank face over water, or open level ground).
            if(here.is(BirdContent.BIRD_BURROW)) return here.getValue(BirdBurrowBlock.EGGS)==0;
            var t=new NestSites.LevelTerrain(level);
            return NestSites.bankFace(t,at)!=null||NestSites.groundBurrowLegal(t,at);
        }
        if(kind==BirdNestBlock.Kind.WALL) {
            if(here.is(BirdContent.WALL_NEST)) return here.getValue(WallNestBlock.EGGS)==0;
            return NestSites.wallFace(new NestSites.LevelTerrain(level),at)!=null;
        }
        if(kind==BirdNestBlock.Kind.HOLLOW) {
            // Empty, or holding only what the tree dropped into it: a bird clears out a drift of catkins or moss.
            if(here.getBlock() instanceof TreeHollowBlock) {
                var held=here.getValue(TreeHollowBlock.HELD);
                // R336, from play: "birds should be able to nest in the hollows AND the nests". A hollow already lined
                // with a woven nest and standing empty is the readiest site there is -- a bird moves straight in and
                // lays -- so it counts beside a bare cavity and a drift of the tree's own litter.
                return isNest(here,kind)&&(held==TreeHollowBlock.Held.EMPTY||held==TreeHollowBlock.Held.NEST||held.litter());
            }
            return Hollows.canExcavate(level,at);
        }
        if(!kind.onBlock()) return false;
        if(!org.realisticworldgen.fabric.NestPlacement.open(level,at,here,false)) return false;
        return nest(kind).canSurvive(level,at);
    }

    // ---------------------------------------------------------------- R303: a clutch is in a nest OR in a hollow

    /** WHETHER A BLOCK IS A NEST OF A KIND. Until R303 a nest was always the framework's own block; a woodpecker's nest is
     *  a hole in a tree, which is a block of the WOOD's and not of the bird's, and a hollow has to stay one block that
     *  holds a squirrel's acorns as readily as a woodpecker's eggs. So every question the goals ask of a nest is asked
     *  here, of whichever block it is, and nothing else in this package names either block's properties.
     *
     *  A hollow is a nest from the first stroke of the bore to the last egg: its three stages of work are the three
     *  build stages, and a squirrel's store in it is not a nest at all. */
    public static boolean isNest(BlockState state,BirdNestBlock.Kind kind) {
        if(kind==BirdNestBlock.Kind.HOLLOW) {
            return state.getBlock() instanceof TreeHollowBlock
                    &&!state.getValue(TreeHollowBlock.HELD).kept(state.getValue(TreeHollowBlock.SPECIES));
        }
        if(kind==BirdNestBlock.Kind.BURROW) return state.is(BirdContent.BIRD_BURROW);
        if(kind==BirdNestBlock.Kind.WALL) return state.is(BirdContent.WALL_NEST);
        return state.is(BirdContent.BIRD_NEST)&&state.getValue(BirdNestBlock.KIND)==kind;
    }
    /** BN-5, BN-7. The crack stage of a nest (0 fresh, 1 cracked, 2 very cracked, 3 nestlings on a nest block); a hollow's
     *  is the crack of its clutch (0..2). */
    public static int hatch(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return state.getValue(TreeHollowBlock.HELD).crack();
        if(state.is(BirdContent.BIRD_BURROW)) return state.getValue(BirdBurrowBlock.HATCH);
        if(state.is(BirdContent.WALL_NEST)) return state.getValue(WallNestBlock.HATCH);
        return state.is(BirdContent.BIRD_NEST)?state.getValue(BirdNestBlock.HATCH):0;
    }
    /** Whether a block is any nest at all, of any kind: what a defending bird asks of the block it is defending. */
    public static boolean anyNest(BlockState state) {
        return state.is(BirdContent.BIRD_NEST)||state.is(BirdContent.BIRD_BURROW)||state.is(BirdContent.WALL_NEST)
                ||isNest(state,BirdNestBlock.Kind.HOLLOW);
    }
    /** How many eggs are in a nest. */
    public static int eggs(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return state.getValue(TreeHollowBlock.HELD).eggs();
        if(state.is(BirdContent.BIRD_BURROW)) return state.getValue(BirdBurrowBlock.EGGS);
        if(state.is(BirdContent.WALL_NEST)) return state.getValue(WallNestBlock.EGGS);
        return state.is(BirdContent.BIRD_NEST)?state.getValue(BirdNestBlock.EGGS):0;
    }
    /** Whether a nest is built far enough to lay in. A hollow is finished when it is lined with chips. */
    public static boolean finished(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return state.getValue(TreeHollowBlock.HELD).nest();
        // A dug burrow is finished the moment it is carved; a wall cup is glued up in stages.
        if(state.is(BirdContent.BIRD_BURROW)) return true;
        if(state.is(BirdContent.WALL_NEST)) return WallNestBlock.finished(state);
        return BirdNestBlock.finished(state);
    }
    /** The same nest with a different number of eggs in it: a hatching, or a theft. */
    public static BlockState withEggs(BlockState state,int eggs) {
        if(state.getBlock() instanceof TreeHollowBlock)
            return state.setValue(TreeHollowBlock.HELD,state.getValue(TreeHollowBlock.HELD).withEggs(eggs));
        if(state.is(BirdContent.BIRD_BURROW)) return BirdBurrowBlock.withEggs(state,eggs);
        if(state.is(BirdContent.WALL_NEST)) return WallNestBlock.withEggs(state,eggs);
        // BN-5: the crack stage is kept (taking an egg keeps the stage); none left means none to crack.
        return BirdNestBlock.withEggs(state,eggs);
    }
    /** A new nest of a kind at a place: the framework's own block for everything that is built, and for a hollow, the
     *  first stroke of the bore in the log that is there -- or, if a hollow already stands open and empty, that hollow. */
    public static BlockState fresh(LevelReader level,BlockPos at,BirdNestBlock.Kind kind,BirdEggs.Species species) {
        if(!level.hasChunkAt(at)) return null;
        if(kind==BirdNestBlock.Kind.HOLLOW) {
            var here=level.getBlockState(at);
            if(here.getBlock() instanceof TreeHollowBlock) return isNest(here,kind)?here:null;
            return Hollows.bored(level,at);
        }
        if(kind==BirdNestBlock.Kind.BURROW) {
            var here=level.getBlockState(at);
            // An abandoned burrow is moved straight into.
            if(here.is(BirdContent.BIRD_BURROW)) return BirdBurrowBlock.fits(here,species)?here:null;
            // Digging is a block change by an animal: mobGriefing says whether it may.
            if(level instanceof net.minecraft.server.level.ServerLevel server&&!server.getGameRules().get(GameRules.MOB_GRIEFING)) return null;
            var t=new NestSites.LevelTerrain(level);
            var facing=species==BirdEggs.Species.BURROWING_OWL?(NestSites.groundBurrowLegal(t,at)?net.minecraft.core.Direction.UP:null):NestSites.bankFace(t,at);
            return facing==null?null:BirdBurrowBlock.carved(here,facing,species);
        }
        if(kind==BirdNestBlock.Kind.WALL) {
            var here=level.getBlockState(at);
            if(here.is(BirdContent.WALL_NEST)) return here;
            var wall=NestSites.wallFace(new NestSites.LevelTerrain(level),at);
            return wall==null?null:BirdContent.WALL_NEST.defaultBlockState().setValue(WallNestBlock.FACING,wall)
                    .setValue(WallNestBlock.EGGS,0).setValue(WallNestBlock.BUILT,0).setValue(WallNestBlock.HATCH,0);
        }
        return kind.onBlock()&&holds(level,at,kind)?nest(kind,species):null;
    }
    /** One stage further along the building: a nest's next stage, or a hollow cut deeper -- bore, cavity, bed of chips.
     *  The chips a woodpecker throws out of the hole land at the foot of the tree, so the work shows from the ground. */
    public static void build(net.minecraft.server.level.ServerLevel level,BlockPos at,BlockState state) {
        if(!canWork(level,at,state)) return;
        if(state.getBlock() instanceof TreeHollowBlock) {
            var held=state.getValue(TreeHollowBlock.HELD);
            var next=held==TreeHollowBlock.Held.BORE?TreeHollowBlock.Held.EMPTY
                    :held==TreeHollowBlock.Held.EMPTY||held.litter()?TreeHollowBlock.Held.CHIPS:held;
            // A hollow that already holds a woven nest needs no more work: it is lined, and the next thing that happens
            // in it is an egg.
            if(held.woven()) return;
            if(next==held) return;
            level.setBlock(at,state.setValue(TreeHollowBlock.HELD,next),3);
            MaterialSounds.get(level,BlockSoundSets.WOOD).breakSound().ifPresent(sound->
                    level.playSound(null,at,sound,net.minecraft.sounds.SoundSource.BLOCKS,.5F,1.5F));
            var foot=org.realisticworldgen.fabric.wood.LitterBlock.foot(level,at.relative(state.getValue(TreeHollowBlock.FACING)));
            if(foot!=null) org.realisticworldgen.fabric.WoodChipsBlock.lay(level,foot);
            return;
        }
        if(state.is(BirdContent.BIRD_BURROW)) return;
        if(state.is(BirdContent.WALL_NEST)) {WallNestBlock.build(level,at,state);return;}
        BirdNestBlock.build(level,at,state);
    }
    // A player may have filled the hollow between site selection, lining and laying.
    private static boolean canWork(LevelReader level,BlockPos at,BlockState state) {
        return level.hasChunkAt(at)&&level.getBlockState(at)==state&&anyNest(state);
    }
    /** One more egg laid in a nest. A hollow carries its clutch's species (BN-7: woodpecker, duck, robin, hummingbird):
     *  the first egg of a clutch names it, a later egg joins only a clutch of its own species, and adding to a clutch
     *  never resets its crack stage ({@code Held.withEggs}). */
    public static void lay(net.minecraft.server.level.ServerLevel level,BlockPos at,BlockState state,BirdEggs.Species species) {
        if(!canWork(level,at,state)) return;
        layBlock(level,at,state,species);
        // The first egg makes the nest an active clutch in the ledger (2.9); every later one refreshes it.
        NestLedger.touch(level,at);
    }
    private static void layBlock(net.minecraft.server.level.ServerLevel level,BlockPos at,BlockState state,BirdEggs.Species species) {
        if(state.is(BirdContent.BIRD_BURROW)||state.is(BirdContent.WALL_NEST)) {
            var next=state.is(BirdContent.BIRD_BURROW)?BirdBurrowBlock.laid(state,species):WallNestBlock.laid(state,species);
            if(next==null) return;
            level.setBlock(at,next,3);
            level.playSound(null,at,net.minecraft.sounds.SoundEvents.CHICKEN_EGG,net.minecraft.sounds.SoundSource.BLOCKS,.4F,1.5F);
            return;
        }
        if(state.getBlock() instanceof TreeHollowBlock) {
            int eggs=state.getValue(TreeHollowBlock.HELD).eggs();
            if(!species.inHollow()||!finished(state)||eggs>=TreeHollowBlock.CLUTCH) return;
            var next=state.setValue(TreeHollowBlock.HELD,state.getValue(TreeHollowBlock.HELD).withEggs(eggs+1));
            if(eggs==0) next=next.setValue(TreeHollowBlock.SPECIES,species);
            else if(species!=state.getValue(TreeHollowBlock.SPECIES)) return;
            level.setBlock(at,next,3);
            level.playSound(null,at,net.minecraft.sounds.SoundEvents.CHICKEN_EGG,net.minecraft.sounds.SoundSource.BLOCKS,.4F,1.5F);
            return;
        }
        BirdNestBlock.lay(level,at,state,species);
    }
    /** A fresh, unbuilt nest of a kind, belonging to a species. The species is carried from the moment the nest goes
     *  up rather than from the first egg, so an empty nest a player finds still says whose it is (R336, R337). */
    public static BlockState nest(BirdNestBlock.Kind kind,BirdEggs.Species species) {
        // The block carries seven species and six kinds (BN-5); anything else is asked for a nest it cannot be.
        return BirdContent.BIRD_NEST.defaultBlockState().setValue(BirdNestBlock.KIND,kind.onBlock()?kind:BirdNestBlock.Kind.CUP)
                .setValue(BirdNestBlock.EGGS,0).setValue(BirdNestBlock.BUILT,0)
                .setValue(BirdNestBlock.SPECIES,species.onNestBlock()?species:BirdEggs.DEFAULT).setValue(BirdNestBlock.HATCH,0);
    }
    /** A fresh nest of a kind with nothing said about whose it is: what a placement test asks for. */
    public static BlockState nest(BirdNestBlock.Kind kind) {return nest(kind,BirdEggs.DEFAULT);}
    /** BN-9. WHAT KIND OF NEST IS REALLY AT A PLACE: the block says, and a bird whose preferred kind is another (the duck
     *  that took a hollow instead of a scrape) follows the block. {@code fallback} when the place holds no nest block yet. */
    public static BirdNestBlock.Kind kindAt(LevelReader level,BlockPos at,BirdNestBlock.Kind fallback) {
        if(at==null||!level.hasChunkAt(at)) return fallback;
        var state=level.getBlockState(at);
        return anyNest(state)?kindOf(state):fallback;
    }
    /** The kind of any nest block (HOLLOW, BURROW and WALL are site kinds, not values of the nest block's property). */
    public static BirdNestBlock.Kind kindOf(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return BirdNestBlock.Kind.HOLLOW;
        if(state.is(BirdContent.BIRD_BURROW)) return BirdNestBlock.Kind.BURROW;
        if(state.is(BirdContent.WALL_NEST)) return BirdNestBlock.Kind.WALL;
        return state.getValue(BirdNestBlock.KIND);
    }
    /** Whose clutch a nest block carries. */
    public static BirdEggs.Species speciesOf(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return state.getValue(TreeHollowBlock.SPECIES);
        if(state.is(BirdContent.BIRD_BURROW)) return state.getValue(BirdBurrowBlock.SPECIES);
        if(state.is(BirdContent.WALL_NEST)) return WallNestBlock.SPECIES;
        return state.getValue(BirdNestBlock.SPECIES);
    }
    /** The nest a bird is standing at, if it is still there and still its kind. A bird whose nest has been taken down
     *  finds this out here rather than by walking to the place and standing over a hole. */
    public static BlockState standing(LevelReader level,BlockPos at,BirdNestBlock.Kind kind) {
        if(at==null||!level.hasChunkAt(at)) return null;
        var state=level.getBlockState(at);
        return isNest(state,kind)?state:null;
    }
    /** How close a bird has to be to work at its nest. */
    public static boolean at(Mob mob,BlockPos nest) {
        return nest!=null&&mob.blockPosition().distSqr(nest)<=6;
    }
}
