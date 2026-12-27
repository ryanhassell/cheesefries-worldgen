package org.realisticworldgen.fabric.wood;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import org.realisticworldgen.fabric.NestPlacement;
import org.realisticworldgen.fabric.mob.Spots;

import java.util.function.Predicate;

/** R303, R306, R307. How an animal finds its way about a wood: which block is a TRUNK, which trunk is DEAD, where on a
 *  trunk a hole can be cut, and where the nearest hollow is.
 *
 *  Everything a woodpecker and a squirrel need of the trees is asked here once rather than twice, and asked cheaply: a
 *  search walks out from the animal and stops at the first answer, and nothing here is ever asked every tick.
 *
 *  <h2>What "dead or dying" means</h2>
 *  R307 puts its woodpecker on "any wood with dead or dying trunks", and a woodpecker is useless to a player unless it is
 *  honestly drawn to them, because its drumming is what "tells a player where dead wood is". So {@link #dying} is three
 *  plain signs a player could read off the tree themselves: the bark coming away (a stripped log in the trunk), a hole
 *  already in it, or no living crown -- no leaves anywhere near the top of the trunk, which is what a snag is. */
public final class Hollows {
    private Hollows() {}

    /** How far a woodpecker looks for a trunk, and how far a squirrel looks for a den. */
    public static final int TRUNK_LOOK=20,DEN_LOOK=16;
    /** How tall a trunk must be to hold an animal, and the most of one a search walks. */
    public static final int TRUNK_LEAST=3,TRUNK_MOST=28;

    /** Bark an animal can cling to: a standing log or a hollow. A log lying on its side is a fallen tree, not a trunk. */
    public static boolean trunk(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return true;
        if(!state.is(BlockTags.LOGS)) return false;
        return !state.hasProperty(RotatedPillarBlock.AXIS)||state.getValue(RotatedPillarBlock.AXIS)==Direction.Axis.Y;
    }
    /** Room in front of a face for an animal to be: air, or a plant it goes through. Leaves are not room. */
    public static boolean room(LevelReader level,BlockPos pos) {
        if(!level.hasChunkAt(pos)) return false;
        var state=level.getBlockState(pos);
        if(state.isAir()) return true;
        return state.canBeReplaced()&&state.getFluidState().isEmpty()&&!state.is(BlockTags.LEAVES);
    }
    /** Where an animal of a given half-width clings on a face of a trunk block, at a height. It is the air in front of
     *  the face, pressed up against the bark. */
    public static Vec3 onFace(BlockPos trunk,Direction face,double halfWidth,double y) {
        double out=.5+halfWidth+.01;
        return new Vec3(trunk.getX()+.5+face.getStepX()*out,y,trunk.getZ()+.5+face.getStepZ()*out);
    }

    /** The first face of a trunk block with room in front of it, tried in an order fixed by the block's own position so
     *  that two callers asking about the same block agree -- a woodpecker choosing where to cling and the hollow it then
     *  cuts there must face the same way. Null if the trunk is boxed in. */
    public static Direction openFace(LevelReader level,BlockPos trunk) {
        int start=Math.floorMod(trunk.getX()*31+trunk.getZ()*17+trunk.getY()*7,4);
        for(int k=0;k<4;k++) {
            var face=Direction.from2DDataValue((start+k)%4);
            if(room(level,trunk.relative(face))) return face;
        }
        return null;
    }
    /** The face of a trunk turned furthest from something, among those with room: where a squirrel goes to keep the
     *  tree between itself and a player. Null if there is none. */
    public static Direction awayFrom(LevelReader level,BlockPos trunk,Vec3 from) {
        Direction best=null;double score=-Double.MAX_VALUE;
        double dx=from.x-(trunk.getX()+.5),dz=from.z-(trunk.getZ()+.5);
        for(var face:Direction.Plane.HORIZONTAL) {
            if(!room(level,trunk.relative(face))) continue;
            double s=-(face.getStepX()*dx+face.getStepZ()*dz);
            if(s>score) {score=s;best=face;}
        }
        return best;
    }

    /** The lowest block of the trunk column a trunk block belongs to, or null if it does not stand on anything. */
    public static BlockPos base(LevelReader level,BlockPos any) {
        if(!level.hasChunkAt(any)) return null;
        var cursor=any.mutable();
        for(int k=0;k<TRUNK_MOST&&trunk(level.getBlockState(cursor.below()));k++) cursor.move(Direction.DOWN);
        var under=level.getBlockState(cursor.below());
        return under.isFaceSturdy(level,cursor.below(),Direction.UP)?cursor.immutable():null;
    }
    /** How many trunk blocks stand in a column from its base up. */
    public static int height(LevelReader level,BlockPos base) {
        if(!level.hasChunkAt(base)) return 0;
        int n=0;
        while(n<TRUNK_MOST&&trunk(level.getBlockState(base.above(n)))) n++;
        return n;
    }

    /** R307. DEAD OR DYING: bark coming away, a hole already in it, or no living crown. Walks one trunk column. */
    public static boolean dying(LevelReader level,BlockPos any) {
        var base=base(level,any);
        if(base==null) return false;
        int tall=height(level,base);
        for(int k=0;k<tall;k++) {
            var state=level.getBlockState(base.above(k));
            if(state.getBlock() instanceof TreeHollowBlock||Wood.bare(state)) return true;
        }
        return !crowned(level,base.above(tall-1));
    }
    /** Whether a trunk top carries leaves: anything leafy within two blocks of the top, or on the block above it. */
    static boolean crowned(LevelReader level,BlockPos top) {
        var columns=new Spots.LoadedColumns(level,top.getX(),top.getZ());
        for(int dx=-2;dx<=2;dx++) for(int dz=-2;dz<=2;dz++) {
            // An unavailable crown is not evidence that the tree has died.
            if(!columns.loaded(top.getX()+dx,top.getZ()+dz)) return true;
            for(int dy=-2;dy<=2;dy++) if(level.getBlockState(top.offset(dx,dy,dz)).is(BlockTags.LEAVES)) return true;
        }
        return false;
    }

    /** Whether a hole can be cut into this block: a log of a known wood, inside a trunk -- trunk above it and below it, so
     *  it is not the top of a stump or a lone post -- a little way up, with room in front of it. */
    public static boolean boreable(LevelReader level,BlockPos pos) {
        if(!level.hasChunkAt(pos)) return false;
        var state=level.getBlockState(pos);
        if(state.getBlock() instanceof TreeHollowBlock||Wood.of(state)==null||!trunk(state)||NestPlacement.protectedBlock(state)) return false;
        if(!trunk(level.getBlockState(pos.above()))||!trunk(level.getBlockState(pos.below()))) return false;
        var base=base(level,pos);
        if(base==null||pos.getY()-base.getY()<1) return false;
        // A stripped post under a roof looks just like dead wood. Check both ends of
        // this column before a bird, generated hollow or bee colony cuts into it.
        if(NestPlacement.protectedBlock(level.getBlockState(base.below()))
                ||NestPlacement.protectedBlock(level.getBlockState(base.above(height(level,base))))) return false;
        return openFace(level,pos)!=null;
    }
    /** Only live excavation is governed by mobGriefing. Generation and reuse of an existing cavity are separate. */
    public static boolean mayBore(LevelReader level) {
        return !(level instanceof net.minecraft.server.level.ServerLevel server)
                ||server.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.MOB_GRIEFING);
    }

    /** A hollow still counts as a log for leaves, but cannot support a cocoa pod.
     * Check again at the cut in case the player planted after the bird chose its site. */
    public static boolean canExcavate(LevelReader level,BlockPos pos) {
        if(!mayBore(level)||!boreable(level,pos)) return false;
        if(!level.getBlockState(pos).is(BlockTags.SUPPORTS_COCOA)) return true;
        for(var face:Direction.Plane.HORIZONTAL) {
            var side=pos.relative(face);
            if(!level.hasChunkAt(side)) return false;
            var state=level.getBlockState(side);
            if(state.is(Blocks.COCOA)&&state.getValue(CocoaBlock.FACING)==face.getOpposite()) return false;
        }
        return true;
    }

    /** A hole just begun in a log, facing the side there is room on: the first stroke of a woodpecker's work. */
    public static BlockState bored(LevelReader level,BlockPos pos) {
        if(!canExcavate(level,pos)) return null;
        var face=openFace(level,pos);
        return face==null?null:TreeHollowBlock.of(level.getBlockState(pos),face,TreeHollowBlock.Held.BORE);
    }

    /** R307. WHERE A WOODPECKER CUTS ITS NEST. A trunk that is dead or dying -- a woodpecker excavates soft wood, which is
     *  rotten wood -- a block from two to seven up it, with room in front, and no other nest with a clutch in it within a
     *  few blocks, because a woodpecker holds a territory round its tree. Random samples out to {@link #TRUNK_LOOK}, the
     *  first that fits. */
    public static BlockPos nestSite(LevelReader level,BlockPos from,RandomSource random) {
        if(!mayBore(level)) return null;
        var cursor=new BlockPos.MutableBlockPos();
        for(int tries=0;tries<40;tries++) {
            int x=from.getX()+random.nextInt(TRUNK_LOOK*2+1)-TRUNK_LOOK,z=from.getZ()+random.nextInt(TRUNK_LOOK*2+1)-TRUNK_LOOK;
            var trunk=trunkNear(level,cursor,x,from.getY(),z);
            if(trunk==null) continue;
            var base=base(level,trunk);
            if(base==null||!dying(level,base)) continue;
            int tall=height(level,base);
            if(tall<TRUNK_LEAST+1) continue;
            int up=2+random.nextInt(Math.max(1,Math.min(6,tall-2)));
            var at=base.above(Math.min(up,tall-2));
            if(!canExcavate(level,at)) continue;
            if(clutchNear(level,at,6)) continue;
            return at;
        }
        return null;
    }
    /** A standing trunk in the column at x,z within a few blocks of a height, or null. */
    public static BlockPos trunkNear(LevelReader level,BlockPos.MutableBlockPos cursor,int x,int y,int z) {
        if(!level.hasChunk(x>>4,z>>4)) return null;
        for(int dy=8;dy>=-8;dy--) {
            cursor.set(x,y+dy,z);
            if(trunk(level.getBlockState(cursor))) return cursor.immutable();
        }
        return null;
    }
    /** R307. A trunk worth a woodpecker's time: the nearest standing trunk it can cling to, found by random samples out to
     *  {@link #TRUNK_LOOK}, and a DYING one taken over a living one whenever one turns up. Returns a block of the trunk
     *  about the height asked, or null. */
    public static BlockPos workTrunk(LevelReader level,BlockPos from,RandomSource random,boolean wantDying) {
        var cursor=new BlockPos.MutableBlockPos();
        BlockPos living=null;
        for(int tries=0;tries<28;tries++) {
            int x=from.getX()+random.nextInt(TRUNK_LOOK*2+1)-TRUNK_LOOK,z=from.getZ()+random.nextInt(TRUNK_LOOK*2+1)-TRUNK_LOOK;
            var trunk=trunkNear(level,cursor,x,from.getY(),z);
            if(trunk==null) continue;
            var base=base(level,trunk);
            if(base==null||height(level,base)<TRUNK_LEAST) continue;
            var at=base.above(1+random.nextInt(2));
            if(openFace(level,at)==null) continue;
            if(!wantDying||dying(level,base)) return at;
            if(living==null) living=at;
        }
        return living;
    }
    /** Keep a woodpecker out of occupied territory, or territory we cannot check yet. */
    public static boolean clutchNear(LevelReader level,BlockPos at,int reach) {
        var cursor=new BlockPos.MutableBlockPos();
        var columns=new Spots.LoadedColumns(level,at.getX(),at.getZ());
        for(int dx=-reach;dx<=reach;dx++) for(int dz=-reach;dz<=reach;dz++) {
            if(!columns.loaded(at.getX()+dx,at.getZ()+dz)) return true;
            for(int dy=-4;dy<=4;dy++) {
                cursor.set(at.getX()+dx,at.getY()+dy,at.getZ()+dz);
                var state=level.getBlockState(cursor);
                if(state.getBlock() instanceof TreeHollowBlock&&state.getValue(TreeHollowBlock.HELD).eggs()>0) return true;
            }
        }
        return false;
    }

    /** R303, R306. THE NEAREST HOLLOW an animal could live in -- open, and not holding a clutch -- that the caller will
     *  have. Expanding rings, first hit. The predicate is the caller's: a squirrel refuses one another squirrel already
     *  dens in. */
    public static BlockPos den(LevelReader level,BlockPos from,int reach,Predicate<BlockPos> wanted) {
        var cursor=new BlockPos.MutableBlockPos();
        var columns=new Spots.LoadedColumns(level,from.getX(),from.getZ());
        for(int r=0;r<=reach;r++) {
            for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) {
                if(r>0&&Math.max(Math.abs(dx),Math.abs(dz))!=r) continue;
                if(!columns.loaded(from.getX()+dx,from.getZ()+dz)) continue;
                for(int dy=-4;dy<=8;dy++) {
                    cursor.set(from.getX()+dx,from.getY()+dy,from.getZ()+dz);
                    var state=level.getBlockState(cursor);
                    if(!TreeHollowBlock.vacant(state)) continue;
                    if(!room(level,cursor.relative(state.getValue(TreeHollowBlock.FACING)))) continue;
                    var found=cursor.immutable();
                    if(wanted.test(found)) return found;
                }
            }
        }
        return null;
    }
}
