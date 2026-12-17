package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntBinaryOperator;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;

/** BIRDS-NESTS 2.7 (BN-6). THE LOOSE FINDERS OF THE EXISTING MOBS, part 2: haul-outs, summits, flight lines, refuges, licks,
 *  perches, trunks, beds and prey. Each was a fixed-order scan or an argmax that returned the SAME cell to every animal that asked
 *  in the same tick ("they all go to the same block"); each is now a scan that starts at a random place, keeps several
 *  candidates, picks one by softmax and (where the spot is a place to be) claims it with a capacity. Everything here is pure
 *  over {@link Spots.Env} and plain predicates, so {@code MobSpotsTests} runs it on a fake world beside a copy of what it
 *  replaced.
 *
 *  <p>The goals own the world reads; this class owns the choosing. A goal passes the live level through {@link Spots.LevelEnv}
 *  and a predicate, gets a cell (or a point) back, and arrives at a {@link Spots#jitter jittered} point of it with
 *  {@link Spots#approach}. */
public final class LooseSpots {
    private LooseSpots() {}

    /** Claim kinds of this class (BN-4 uses 10 and 11 in {@link MobBehaviour}). */
    public static final byte HAUL_OUT=20,SUMMIT=21,ESCAPE=22,REFUGE=23,LICK=24,PERCH=25,BANK=26,TRUNK=27,BED=28,HIDE=29,PREY=30,CAVE=31;
    /** How many animals may hold one cell of each kind at once: a beach takes a few, a lick face, a bed or a perch one. */
    public static final int HAUL_CAPACITY=3,SUMMIT_CAPACITY=2,ESCAPE_CAPACITY=3,REFUGE_CAPACITY=3,LICK_CAPACITY=1,PERCH_CAPACITY=1,
            BANK_CAPACITY=2,TRUNK_CAPACITY=2,BED_CAPACITY=1,HIDE_CAPACITY=2,PREY_CAPACITY=1,CAVE_CAPACITY=1;

    public static final byte ROOT=32,GRAZE=33,LIP=34,BURROW=35,POST=36,RUB=37,CARCASS=38,PATROL=39,STATION=40,LURK=43,HOLD=44,HOVER=45,STEP=46;
    public static final int ROOT_CAPACITY=1,GRAZE_CAPACITY=1,LIP_CAPACITY=1,BURROW_CAPACITY=2,POST_CAPACITY=1,RUB_CAPACITY=2,
            CARCASS_CAPACITY=2,PATROL_CAPACITY=2,STATION_CAPACITY=1,LURK_CAPACITY=1,HOLD_CAPACITY=2,HOVER_CAPACITY=2,STEP_CAPACITY=3;

    public static final byte MOUND=47;
    public static final int MOUND_CAPACITY=1;
    /** Softmax temperatures, in the score units of each finder (blocks): a cell this much worse is about .37 as likely. */
    public static final double NEAR_TEMP=2.5,HEIGHT_TEMP=1.5;
    /** How far from a cell's centre an arrival point may be (a cell is a place, not a point). */
    public static final double POINT_R=.35;

    /** Scan, pick by softmax and claim over candidates the caller already collected. {@code claims} null picks without
     *  claiming. A cell that other animals already hold loses {@link Spots#CROWD_PENALTY} score each. */
    public static BlockPos pickClaimed(RandomSource random,List<BlockPos> cells,Spots.Claims claims,byte kind,int capacity,UUID who,
                                       ToDoubleFunction<BlockPos> score,double temp,long now) {
        var left=new ArrayList<>(cells);
        for(int attempt=0;attempt<3&&!left.isEmpty();attempt++) {
            BlockPos got;
            if(claims==null) got=Spots.pick(random,left,score,temp);
            else got=Spots.pick(random,left,c->score.applyAsDouble(c)-Spots.CROWD_PENALTY*Math.max(1,temp)*claims.holders(c,kind,who,now),
                    temp,c->claims.free(c,kind,who,capacity,now));
            if(got==null||claims==null||claims.claim(got,kind,who,capacity,now)) return got;
            left.remove(got);
        }
        return null;
    }

    /** A point near the centre of a column cell, at the given height: the arrival point of a flight line or a refuge. */
    public static Vec3 point(BlockPos cell,double y,RandomSource random,double r) {
        return new Vec3(cell.getX()+.5+(random.nextDouble()*2-1)*r,y,cell.getZ()+.5+(random.nextDouble()*2-1)*r);
    }

    // ---------------------------------------------------------------- haul-outs

    /** A haul-out for an animal in the water at {@code from}: up to {@link Spots#K_DEFAULT} shore cells found by a ring scan from
     *  a random start, one picked by softmax over the distance, a beach cell that fewer than {@link #HAUL_CAPACITY} animals hold.
     *  Was the first hit of a fixed ring scan. Null when none is in reach (or all are held). */
    public static BlockPos haulOut(Spots.Env env,Predicate<BlockPos> isHaulOut,Spots.Claims claims,UUID who,BlockPos from,int reach,
                                   RandomSource random,long now) {
        var at=from.above();
        Predicate<BlockPos> shore=c->c.getY()>=from.getY()&&c.getY()<=from.getY()+2&&isHaulOut.test(c);
        var cells=Spots.scan(env,at,reach,1,random,shore,Spots.K_DEFAULT);
        return pickClaimed(random,cells,claims,HAUL_OUT,HAUL_CAPACITY,who,c->-Math.sqrt(c.distSqr(from)),NEAR_TEMP,now);
    }

    /** A kept place is an AREA: one of the haul-out cells within {@code radius} of it, claimed. Null when there is none free. */
    public static BlockPos inArea(Spots.Claims claims,byte kind,int capacity,UUID who,BlockPos kept,double radius,RandomSource random,
                                  Predicate<BlockPos> valid,long now) {
        var area=new Spots.Area(Vec3.atCenterOf(kept),radius);
        if(claims==null) {
            var cells=area.sample(random,1,Spots.PICK_BEST*2,valid);
            return Spots.pick(random,cells,c->0,1);
        }
        return area.choose(claims,kind,capacity,who,random,1,valid,now);
    }

    // ---------------------------------------------------------------- summits

    /** The summit cells in reach: on four rings of twelve spokes whose phase and radius are RANDOM per call, the highest standable
     *  cell of each column that is at least {@code gain} above {@code from}. The fixed ring made every animal on a crag see the same
     *  forty-eight columns and take the highest. */
    public static List<BlockPos> summitCells(BlockPos from,int look,int spokes,int up,int down,int gain,RandomSource random,Predicate<BlockPos> standable) {
        var out=new ArrayList<BlockPos>();
        double phase=random.nextDouble()*Math.PI*2;
        int floor=from.getY()+gain-1;
        var cursor=new BlockPos.MutableBlockPos();
        for(int ring=look/4;ring<=look;ring+=look/4) for(int k=0;k<spokes;k++) {
            double angle=phase+k*Math.PI*2/spokes+ring*.3;
            double radius=ring+(random.nextDouble()*2-1)*1.2;
            int x=from.getX()+(int)Math.round(Math.cos(angle)*radius),z=from.getZ()+(int)Math.round(Math.sin(angle)*radius);
            for(int y=from.getY()+up;y>=from.getY()-down;y--) {
                if(y<=floor) break;
                cursor.set(x,y,z);
                if(!standable.test(cursor)) continue;
                out.add(cursor.immutable());
                break;
            }
        }
        return out;
    }

    /** A summit: the weighted-random choice among {@link #summitCells} by height (a taller one more likely), a top that fewer than
     *  {@link #SUMMIT_CAPACITY} animals hold. Was the argmax of height. */
    public static BlockPos summit(BlockPos from,int look,int spokes,int up,int down,int gain,RandomSource random,Predicate<BlockPos> standable,
                                  Spots.Claims claims,UUID who,long now) {
        var cells=summitCells(from,look,spokes,up,down,gain,random,standable);
        return pickClaimed(random,cells,claims,SUMMIT,SUMMIT_CAPACITY,who,c->c.getY(),HEIGHT_TEMP,now);
    }

    // ---------------------------------------------------------------- flight lines (Minds)

    /** A water cell on the far side of the threat: candidates along seven JITTERED bearings at several distances (the old search
     *  took the first on the central heading, so every otter of a family dived into the same block), picked by softmax over the
     *  distance, with the cell claimed. The point returned is inside the cell. */
    public static Vec3 escapeToWater(Vec3 mob,Vec3 threat,Predicate<BlockPos> waterTop,Spots.Claims claims,UUID who,RandomSource random,long now) {
        double ax=mob.x-threat.x,az=mob.z-threat.z;
        if(ax*ax+az*az<1e-4) {ax=1;az=0;}
        double base=Math.atan2(az,ax);
        var cells=new ArrayList<BlockPos>();
        var cursor=new BlockPos.MutableBlockPos();
        for(int r=2;r<=14;r+=2)
            for(int k=0;k<7;k++) {
                double a=base+(k%2==0?1:-1)*((k+1)/2)*.35+(random.nextDouble()*2-1)*.12;
                double rr=r+(random.nextDouble()*2-1)*.9;
                int x=(int)Math.floor(mob.x+Math.cos(a)*rr),z=(int)Math.floor(mob.z+Math.sin(a)*rr);
                int top=(int)Math.floor(mob.y);
                for(int dy=2;dy>=-4;dy--) {
                    cursor.set(x,top+dy,z);
                    if(waterTop.test(cursor)) {cells.add(cursor.immutable());break;}
                }
                if(cells.size()>=Spots.K_DEFAULT*2) break;
            }
        var got=pickClaimed(random,cells,claims,ESCAPE,ESCAPE_CAPACITY,who,c->-Math.hypot(c.getX()+.5-mob.x,c.getZ()+.5-mob.z),NEAR_TEMP,now);
        return got==null?null:point(got,got.getY(),random,POINT_R);
    }

    /** Up, for a climber: ground higher than {@code mob.y + 1.5} on the side away from the threat, over seven jittered bearings
     *  at three distances, picked by softmax over the height and claimed. {@code height(x, z)} is the free height of a column. */
    public static Vec3 uphill(Vec3 mob,Vec3 threat,IntBinaryOperator height,Predicate<BlockPos> wet,Spots.Claims claims,UUID who,
                              RandomSource random,long now) {
        double ax=mob.x-threat.x,az=mob.z-threat.z;
        if(ax*ax+az*az<1e-4) {ax=1;az=0;}
        double base=Math.atan2(az,ax);
        var cells=new ArrayList<BlockPos>();
        for(int i=-3;i<=3;i++) {
            double a=base+i*.35+(random.nextDouble()*2-1)*.12;
            for(int r=6;r<=14;r+=4) {
                double rr=r+(random.nextDouble()*2-1)*1.5;
                int x=(int)Math.floor(mob.x+Math.cos(a)*rr),z=(int)Math.floor(mob.z+Math.sin(a)*rr);
                int y=height.applyAsInt(x,z);
                if(y>mob.y+1.5&&!wet.test(new BlockPos(x,y-1,z))) cells.add(new BlockPos(x,y,z));
            }
        }
        var got=pickClaimed(random,cells,claims,ESCAPE,ESCAPE_CAPACITY,who,c->c.getY(),HEIGHT_TEMP,now);
        return got==null?null:point(got,got.getY(),random,POINT_R);
    }

    // ---------------------------------------------------------------- refuges

    /** How a column cell counts as a refuge for {@link #refuge}: not one, a refuge, or a deep one (worth more). */
    public static final int NO=0,OK=1,DEEP=2;

    /** The refuge cell of a fleeing herd animal: every {@code step}-th column of the square {@code range} round {@code from} on a grid
     *  whose PHASE is random per call (the fixed grid gave every animal the same candidates), the first cell of each column that
     *  {@code classify} accepts, softmax over how much farther from the threat than from itself it is ({@code +4} if deep), claimed. */
    public static BlockPos refuge(BlockPos from,int range,int step,int up,int down,RandomSource random,ToIntFunction<BlockPos> classify,
                                  Vec3 threat,Vec3 me,Spots.Claims claims,UUID who,long now) {
        int ox=random.nextInt(step),oz=random.nextInt(step);
        var cells=new ArrayList<BlockPos>();
        var deep=new java.util.HashSet<BlockPos>();
        var cursor=new BlockPos.MutableBlockPos();
        for(int dx=-range+ox;dx<=range;dx+=step) for(int dz=-range+oz;dz<=range;dz+=step) {
            for(int dy=up;dy>=-down;dy--) {
                cursor.set(from.getX()+dx,from.getY()+dy,from.getZ()+dz);
                int c=classify.applyAsInt(cursor);
                if(c==NO) continue;
                var cell=cursor.immutable();
                cells.add(cell);
                if(c==DEEP) deep.add(cell);
                break;
            }
        }
        return pickClaimed(random,cells,claims,REFUGE,REFUGE_CAPACITY,who,c->{
            var at=Vec3.atBottomCenterOf(c);
            return at.distanceTo(threat)-at.distanceTo(me)*.6+(deep.contains(c)?4:0);
        },3.0,now);
    }

    /** The shallow-water refuge of a raft (RefugeGoal): ring by ring out to {@code reach} (step 2), the columns that are not toward the
     *  threat, stopping once {@link Spots#K_DEFAULT} are found at the nearest rings; softmax over {@code ring - away*3}; claimed. */
    public static BlockPos shallowRefuge(BlockPos at,int reach,double ax,double az,RandomSource random,Predicate<BlockPos> shallowOrShore,
                                         Spots.Claims claims,UUID who,long now) {
        var cells=new ArrayList<BlockPos>();
        var away=new java.util.HashMap<BlockPos,Double>();
        for(int r=2;r<=reach&&cells.size()<Spots.K_DEFAULT;r+=2) {
            int count=8*r,start=random.nextInt(count);
            for(int n=0;n<count;n++) {
                int idx=(start+n)%count,side=idx/(2*r),t=idx%(2*r),dx,dz;
                switch(side) {
                    case 0->{dx=-r+t;dz=-r;}
                    case 1->{dx=r;dz=-r+t;}
                    case 2->{dx=r-t;dz=r;}
                    default->{dx=-r;dz=r-t;}
                }
                double dir=(dx*ax+dz*az)/r;
                if(dir<-.2) continue;
                var cell=new BlockPos(at.getX()+dx,at.getY(),at.getZ()+dz);
                if(!shallowOrShore.test(cell)) continue;
                cells.add(cell);away.put(cell,dir*3-r);
                if(cells.size()>=Spots.K_DEFAULT*2) break;
            }
        }
        return pickClaimed(random,cells,claims,REFUGE,REFUGE_CAPACITY,who,away::get,NEAR_TEMP,now);
    }

    // ---------------------------------------------------------------- generic: a face or a perch with a capacity

    /** One of up to {@link Spots#K_DEFAULT} cells in reach that {@code valid} accepts, softmax over the distance, claimed with
     *  {@code capacity}. The licks, the perches and banks, the crayfish refuges and the dens use it. Null when none is free. */
    public static BlockPos nearby(Spots.Env env,Spots.Claims claims,byte kind,int capacity,UUID who,BlockPos from,int r,int dy,
                                  RandomSource random,Predicate<BlockPos> valid,long now) {
        if(claims==null) {
            var cells=Spots.scan(env,from,r,dy,random,valid,Spots.K_DEFAULT);
            return Spots.pick(random,cells,c->-Math.sqrt(c.distSqr(from)),NEAR_TEMP);
        }
        return Spots.choose(env,claims,kind,capacity,who,from,r,dy,random,valid,c->-Math.sqrt(c.distSqr(from)),NEAR_TEMP,now);
    }

    /** Where an animal stands to work a lick face: one of the open cells over and beside it, a point inside it. Null if none is open. */
    public static Vec3 standAt(Spots.Env env,BlockPos face,RandomSource random) {
        var ring=new ArrayList<BlockPos>(5);
        ring.add(face.above());
        for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var c=face.relative(side).above();
            if(env.openAt(c.getX()+.5,env.topY(c),c.getZ()+.5)) ring.add(c);
        }
        var cell=ring.get(random.nextInt(ring.size()));
        return Spots.jitter(env,cell,random,.3);
    }

    // ---------------------------------------------------------------- trunks

    /** One of the trunks nearest {@code from}: a ring scan from a random start that keeps {@link Spots#K_DEFAULT} bark columns
     *  within {@code band} of the height (the old search took the first, so every climber in a wood went up the same tree), picked
     *  by softmax over the distance and claimed ({@link #TRUNK_CAPACITY}). */
    public static BlockPos trunk(Spots.Env env,Predicate<BlockPos> bark,Spots.Claims claims,UUID who,BlockPos from,int radius,int band,
                                 RandomSource random,long now) {
        // One candidate per COLUMN, at the animal's own height (so a claim is on the trunk, not on one of its logs): a column counts
        // when it has bark within the band, and the cell returned is the top log of that band (as the old search returned).
        var cursor=new BlockPos.MutableBlockPos();
        var column=nearby(env,claims,TRUNK,TRUNK_CAPACITY,who,from,radius,0,random,c->{
            for(int dy=band;dy>=-band;dy--) if(bark.test(cursor.set(c.getX(),from.getY()+dy,c.getZ()))) return true;
            return false;
        },now);
        if(column==null) return null;
        for(int dy=band;dy>=-band;dy--) {
            var log=new BlockPos(column.getX(),from.getY()+dy,column.getZ());
            if(bark.test(log)) return log;
        }
        return null;
    }

    // ---------------------------------------------------------------- beds

    /** A bed: columns on a square grid of step 2 whose phase is random, the ground cell of each that {@code bed} accepts, softmax
     *  over the distance, claimed ({@link #BED_CAPACITY}). The old bed was the nearest covered column to the animal, so two bears
     *  lay in the same one. */
    public static BlockPos bed(BlockPos here,int look,RandomSource random,java.util.function.Function<BlockPos,BlockPos> groundBed,
                               Spots.Claims claims,UUID who,long now) {
        int ox=random.nextInt(2),oz=random.nextInt(2);
        var cells=new ArrayList<BlockPos>();
        for(int dx=-look+ox;dx<=look;dx+=2) for(int dz=-look+oz;dz<=look;dz+=2) {
            var cell=groundBed.apply(new BlockPos(here.getX()+dx,here.getY(),here.getZ()+dz));
            if(cell!=null) cells.add(cell);
        }
        return pickClaimed(random,cells,claims,BED,BED_CAPACITY,who,c->-Math.sqrt(c.distSqr(here)),NEAR_TEMP*1.5,now);
    }

    // ---------------------------------------------------------------- prey

    /** The prey a bird goes to: of those in {@code range}, softmax over the distance, one that nobody else has claimed. */
    public static <P> P prey(RandomSource random,List<? extends P> found,java.util.function.ToDoubleFunction<P> distSq,double range,
                             Predicate<P> free) {
        var kept=new ArrayList<P>();
        for(P p:found) if(p!=null&&distSq.applyAsDouble(p)<=range*range&&free.test(p)) kept.add(p);
        if(kept.isEmpty()) return null;
        kept.sort(java.util.Comparator.comparingDouble(distSq));
        int n=Math.min(Spots.PICK_BEST,kept.size());
        double best=-Math.sqrt(distSq.applyAsDouble(kept.get(0))),total=0;
        double[] w=new double[n];
        for(int i=0;i<n;i++) {w[i]=Math.exp((-Math.sqrt(distSq.applyAsDouble(kept.get(i)))-best)/NEAR_TEMP);total+=w[i];}
        double roll=random.nextDouble()*total;
        for(int i=0;i<n;i++) {roll-=w[i];if(roll<=0) return kept.get(i);}
        return kept.get(n-1);
    }
}
