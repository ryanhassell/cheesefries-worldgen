package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** R401. What a tree looks like to an animal that lives ON it rather than under it.
 *
 *  Three questions, and they are all any arboreal animal in this mod needs: is this bark I could hold on to, where is
 *  the nearest trunk, and how far up does it go. They live here rather than inside the sugar glider's goals because the
 *  next arboreal animal -- the woodpecker of R307, whatever climbs after it -- asks exactly the same three, and because
 *  a search written inside a goal is a search the next author copies.
 *
 *  EVERY SEARCH HERE IS BOUNDED AND CHEAP, and that is not a style note. A goal that scans a 16-block cube every tick
 *  is 35,000 block lookups a tick per animal, and a colony is eight animals. So: the trunk search is a spiral over
 *  COLUMNS, not over blocks, it takes the first hit rather than the best, and it looks at one height band per column. A
 *  caller runs it on a cooldown, never per tick. */
public final class Trees {
    private Trees() {}

    /** Bark: anything in the logs tag, which is every wood in the game and every modded one that declared itself. A
     *  stripped log counts -- an animal does not care that a player took the bark off -- and so does a wood block, so a
     *  built house is climbable, which is correct and is also how a tame one follows a player home. */
    public static boolean bark(BlockState state) {return state.is(BlockTags.LOGS);}
    /** Canopy: leaves. What a glider feeds in and hides in, and what a launch has to clear. */
    public static boolean canopy(BlockState state) {return state.is(BlockTags.LEAVES);}
    /** Blossom, for R369's pollen: the flower tags, plus flowering azalea and the cherry and mangrove leaves that
     *  vanilla treats as flowering. A glider takes nectar off all of them. */
    public static boolean blossom(BlockState state) {
        return state.is(BlockTags.FLOWERS)||state.is(BlockTags.LEAVES)&&state.getBlock().defaultMapColor()
                ==net.minecraft.world.level.material.MapColor.COLOR_PINK;
    }

    /** Is the block at this position bark? */
    public static boolean barkAt(BlockGetter level,BlockPos pos) {return bark(level.getBlockState(pos));}

    /** THE TRUNK NEAREST A PLACE, as a position ON the trunk at about the searcher's own height.
     *
     *  Searched as a ring of columns outward, so the first hit is the nearest, and only over the height band an animal
     *  could reach: a log twelve blocks over its head is a tree it cannot get to from here. Returns null when there is
     *  no tree in range, which in a meadow is the whole answer.
     *
     *  @param radius how far out to look, in blocks. Kept small by callers: 10 is a wood, 16 is a search.
     *  @param band how far above and below the given y a log counts. */
    public static @Nullable BlockPos trunkNear(BlockGetter level,BlockPos from,int radius,int band) {
        return trunkNear(level,from,radius,band,false);
    }
    /** The same, kept inside the chunk {@code from} is in when {@code ownChunk}: what a SPAWN RULE asks at chunk
     *  generation, where 26.3 lets the spawn step read only the chunk being generated and logs every other read as an
     *  unsafe terrain read. The world smoke found this through the sugar glider's rule once another animal's spawn entry
     *  shifted which mob the old wood rolled: a six-block ring from a column near the chunk's corner read three chunks. */
    public static @Nullable BlockPos trunkNear(BlockGetter level,BlockPos from,int radius,int band,boolean ownChunk) {
        var cursor=new BlockPos.MutableBlockPos();
        int chunkX=from.getX()>>4,chunkZ=from.getZ()>>4;
        for(int r=1;r<=radius;r++) {
            for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) {
                // The ring only: the inside of it was covered by a smaller r.
                if(Math.max(Math.abs(dx),Math.abs(dz))!=r) continue;
                if(ownChunk&&((from.getX()+dx)>>4!=chunkX||(from.getZ()+dz)>>4!=chunkZ)) continue;
                for(int dy=band;dy>=-band;dy--) {
                    cursor.set(from.getX()+dx,from.getY()+dy,from.getZ()+dz);
                    if(bark(level.getBlockState(cursor))) return cursor.immutable();
                }
            }
        }
        return null;
    }

    /** BIRDS-NESTS 2.7 (BN-6). A trunk for an ANIMAL to go to, chosen LOOSELY ({@link LooseSpots#trunk}): up to eight bark columns by a
     *  ring scan from a random start, one by softmax over the distance, a trunk that fewer than two animals hold. {@link #trunkNear}
     *  is the first-nearest search (kept for yes/no questions such as a spawn rule, where only whether there is a tree matters): used
     *  to send, it put every climber of a wood up the same tree. Null when none is in reach (or all are held). */
    public static @Nullable BlockPos trunkSpot(net.minecraft.world.entity.Mob mob,int radius,int band) {
        var level=mob.level();
        return LooseSpots.trunk(new Spots.LevelEnv(level),c->bark(level.getBlockState(c)),Spots.Claims.of(level),mob.getUUID(),
                mob.blockPosition(),radius,band,mob.getRandom(),level.getGameTime());
    }

    /** How far up the trunk at this block goes: the highest log in the column, stopping at the first gap. This is
     *  where a climbing animal is heading and where a glide starts from. */
    public static BlockPos topOfTrunk(BlockGetter level,BlockPos onTrunk,int most) {
        var cursor=onTrunk.mutable();
        for(int i=0;i<most;i++) {
            cursor.move(0,1,0);
            if(!bark(level.getBlockState(cursor))) {cursor.move(0,-1,0);break;}
        }
        return cursor.immutable();
    }

    /** A TRUNK TO GLIDE TO: a tree out there, far enough to be worth the launch and low enough to reach.
     *
     *  The candidates are sampled rather than swept -- a dozen random columns in the ring between {@code least} and
     *  {@code most} -- because a glider does not need the best tree in the wood, it needs A tree, and sweeping a
     *  40-block annulus for the best one is the kind of search that shows up in a profile. Each candidate is dropped
     *  from the sky onto the first bark under it, which is what "the trunk of that tree over there" means. */
    public static @Nullable BlockPos glideTarget(Level level,BlockPos from,RandomSource random,int least,int most,
            int tries,int fallBelow) {
        var cursor=new BlockPos.MutableBlockPos();
        for(int i=0;i<tries;i++) {
            double angle=random.nextDouble()*Math.PI*2;
            double out=least+random.nextDouble()*(most-least);
            int x=from.getX()+(int)Math.round(Math.cos(angle)*out),z=from.getZ()+(int)Math.round(Math.sin(angle)*out);
            // Only a column the world actually has loaded: a glide into an unloaded chunk is a glide into nothing.
            if(!level.hasChunkAt(new BlockPos(x,from.getY(),z))) continue;
            for(int y=from.getY()-1;y>=from.getY()-fallBelow;y--) {
                cursor.set(x,y,z);
                if(bark(level.getBlockState(cursor))) return cursor.immutable();
            }
        }
        return null;
    }
}
