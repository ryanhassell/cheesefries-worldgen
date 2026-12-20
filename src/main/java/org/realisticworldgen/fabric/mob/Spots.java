package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

public final class Spots {
    private Spots() {}

    public static final int K_DEFAULT=8,PICK_BEST=8,CLAIM_TTL=200,CLAIM_CAP=2048,JITTER_TRIES=6,GIVE_UP_NEAR=60,GIVE_UP_FAR=600,REPATH_EVERY=10;
    /** A mob closer than this to its jittered point stops pathing and steers to the exact point. */
    public static final double NEAR=1.5,ARRIVED=.25;
    /** Score units a cell loses for each animal that already holds it, so a held cell is less attractive before it is full. */
    static final double CROWD_PENALTY=2.0;

    // ---------------------------------------------------------------- the world as the rules see it

    /** What the rules need to know about the world. */
    public interface Env {
        /** Height of the top face of the cell (its y plus the collision height), where an animal stands. */
        double topY(BlockPos pos);
        /** A mob-sized point can be at x,y,z (no solid block in the way). */
        boolean openAt(double x,double y,double z);
        /** The cell is readable (loaded). Unloaded cells are never scanned. */
        default boolean loaded(BlockPos pos) {return true;}
    }

    /** Chunk availability during one synchronous search. A sixteen-block reach
     *  touches at most the origin chunk and its eight neighbours. Never retain
     *  these answers across ticks or share them between generation passes. */
    public static final class LoadedColumns {
        private final LevelReader level;
        private final int cx,cz;
        private final byte[] known=new byte[9];

        public LoadedColumns(LevelReader level,int x,int z) {
            this.level=level;
            cx=x>>4;
            cz=z>>4;
        }
        public boolean loaded(int x,int z) {
            int tx=x>>4,tz=z>>4,dx=tx-cx,dz=tz-cz;
            if(dx< -1||dx>1||dz< -1||dz>1) return level.hasChunk(tx,tz);
            int i=(dz+1)*3+dx+1;
            if(known[i]==0) known[i]=(byte)(level.hasChunk(tx,tz)?1:-1);
            return known[i]>0;
        }
    }

    /** The live level read through {@link Env}. */
    public record LevelEnv(LevelReader level) implements Env {
        @Override public double topY(BlockPos pos) {
            BlockState state=level.getBlockState(pos);
            var shape=state.getCollisionShape(level,pos);
            return pos.getY()+(shape.isEmpty()?0:shape.max(Direction.Axis.Y));
        }
        @Override public boolean openAt(double x,double y,double z) {
            var pos=BlockPos.containing(x,y+.05,z);
            return level.getBlockState(pos).getCollisionShape(level,pos).isEmpty();
        }
        @Override public boolean loaded(BlockPos pos) {return level.hasChunkAt(pos);}
    }

    // ---------------------------------------------------------------- scan and pick

    /** Up to {@code k} cells within {@code r} (horizontally) and {@code dy} (vertically) of {@code from} that
     *  {@code valid} accepts, found by rings outward with a random start angle, a random direction and a random vertical
     *  order, so two callers on the same cell in the same tick do not see the same list in the same order. One hit per
     *  column. At most {@code 4 r^2} columns are tested. Never returns the first hit alone while more are in reach. */
    public static List<BlockPos> scan(Env env,BlockPos from,int r,int dy,RandomSource random,Predicate<BlockPos> valid,int k) {
        return scan(env,from,r,dy,random,valid,k,Math.max(4,4*r*r));
    }

    /** {@link #scan(Env,BlockPos,int,int,RandomSource,Predicate,int)} with an explicit column budget (BN-9: a nest site
     *  finder tests at most 40 columns in all, however far it reaches). */
    public static List<BlockPos> scan(Env env,BlockPos from,int r,int dy,RandomSource random,Predicate<BlockPos> valid,int k,int columns) {
        var hits=new ArrayList<BlockPos>(Math.max(1,k));
        if(k<=0) return hits;
        int[] order=new int[2*dy+1];
        for(int i=0;i<order.length;i++) order[i]=i-dy;
        for(int i=order.length-1;i>0;i--) {int j=random.nextInt(i+1);int t=order[i];order[i]=order[j];order[j]=t;}
        int budget=Math.max(1,columns);
        var cell=new BlockPos.MutableBlockPos();
        for(int ring=0;ring<=r&&budget>0;ring++) {
            int count=ring==0?1:8*ring;
            int start=random.nextInt(count);
            int step=random.nextBoolean()?1:-1;
            for(int n=0;n<count&&budget>0;n++) {
                int idx=Math.floorMod(start+n*step,count);
                int dx,dz;
                if(ring==0) {dx=0;dz=0;}
                else {
                    int side=idx/(2*ring),t=idx%(2*ring);
                    switch(side) {
                        case 0->{dx=-ring+t;dz=-ring;}
                        case 1->{dx=ring;dz=-ring+t;}
                        case 2->{dx=ring-t;dz=ring;}
                        default->{dx=-ring;dz=ring-t;}
                    }
                }
                budget--;
                for(int o:order) {
                    cell.set(from.getX()+dx,from.getY()+o,from.getZ()+dz);
                    if(!env.loaded(cell)||!valid.test(cell)) continue;
                    hits.add(cell.immutable());
                    break;
                }
                if(hits.size()>=k) return hits;
            }
        }
        return hits;
    }

    /** Softmax over the best {@link #PICK_BEST} free candidates by score (higher is better): the weight of a candidate is
     *  {@code exp((score-best)/temp)}, so {@code temp} is in score units; {@code temp} 0 or less is the argmax (tests
     *  only). Null when no candidate is free. */
    public static BlockPos pick(RandomSource random,List<BlockPos> candidates,ToDoubleFunction<BlockPos> score,double temp,Predicate<BlockPos> free) {
        var scored=new ArrayList<Map.Entry<BlockPos,Double>>(candidates.size());
        for(var c:candidates) if(free==null||free.test(c)) scored.add(Map.entry(c,score.applyAsDouble(c)));
        if(scored.isEmpty()) return null;
        scored.sort(Comparator.comparingDouble((Map.Entry<BlockPos,Double> e)->e.getValue()).reversed());
        int n=Math.min(PICK_BEST,scored.size());
        if(temp<=0||n==1) return scored.get(0).getKey();
        double best=scored.get(0).getValue(),total=0;
        double[] w=new double[n];
        for(int i=0;i<n;i++) {w[i]=Math.exp((scored.get(i).getValue()-best)/temp);total+=w[i];}
        double roll=random.nextDouble()*total;
        for(int i=0;i<n;i++) {roll-=w[i];if(roll<=0) return scored.get(i).getKey();}
        return scored.get(n-1).getKey();
    }

    public static BlockPos pick(RandomSource random,List<BlockPos> candidates,ToDoubleFunction<BlockPos> score,double temp) {
        return pick(random,candidates,score,temp,null);
    }

    /** Scan, pick and claim: a cell for {@code who} that nobody else has filled to {@code capacity}, held for
     *  {@link #CLAIM_TTL} ticks (refresh it while the goal runs, release it on stop). Cells that other animals already
     *  hold lose {@link #CROWD_PENALTY} score each, so a crowd thins out before it is full. Null when nothing is free. */
    public static BlockPos choose(Env env,Claims claims,byte kind,int capacity,UUID who,BlockPos from,int r,int dy,RandomSource random,
                                  Predicate<BlockPos> valid,ToDoubleFunction<BlockPos> score,double temp,long now) {
        var cells=scan(env,from,r,dy,random,valid,K_DEFAULT);
        for(int attempt=0;attempt<3&&!cells.isEmpty();attempt++) {
            var got=pick(random,cells,c->score.applyAsDouble(c)-CROWD_PENALTY*Math.max(1,temp)*claims.holders(c,kind,who,now),
                    temp,c->claims.free(c,kind,who,capacity,now));
            if(got==null) return null;
            if(claims.claim(got,kind,who,capacity,now)) return got;
            cells=new ArrayList<>(cells);cells.remove(got);
        }
        return null;
    }

    // ---------------------------------------------------------------- claims

    /** Who holds which cell on one level, bounded and self-cleaning. A cell has a capacity (1 for a perch, a bed or a
     *  lick face; N for a colony den or a beach); a holder not refreshed for {@link #CLAIM_TTL} ticks is gone, so an
     *  animal that dies, is discarded or unloaded never holds a spot. At most {@link #CLAIM_CAP} cells, oldest first out. */
    public static final class Claims {
        public record Key(long pos,byte kind) {}
        private final LinkedHashMap<Key,Map<UUID,Long>> map=new LinkedHashMap<>();
        private static final Map<Level,Claims> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());
        /** Ticks a holder lasts without a refresh: {@link #CLAIM_TTL} for a perch or a bed, longer for a nest (BN-9). */
        private final int ttl;

        public Claims() {this(CLAIM_TTL);}
        public Claims(int ttl) {this.ttl=ttl;}

        public static Claims of(Level level) {return LEVELS.computeIfAbsent(level,l->new Claims());}

        private void expire(Map<UUID,Long> holders,long now) {
            for(Iterator<Long> it=holders.values().iterator();it.hasNext();) if(now-it.next()>ttl) it.remove();
        }
        private void purge(long now) {
            for(Iterator<Map<UUID,Long>> it=map.values().iterator();it.hasNext();) {
                var holders=it.next();
                expire(holders,now);
                if(holders.isEmpty()) it.remove();
            }
        }
        /** Live holders of the cell other than {@code who}. */
        public synchronized int holders(BlockPos pos,byte kind,UUID who,long now) {
            var holders=map.get(new Key(pos.asLong(),kind));
            if(holders==null) return 0;
            expire(holders,now);
            int n=holders.size();
            return who!=null&&holders.containsKey(who)?n-1:n;
        }
        public synchronized boolean free(BlockPos pos,byte kind,UUID who,int capacity,long now) {
            var holders=map.get(new Key(pos.asLong(),kind));
            if(holders==null) return true;
            expire(holders,now);
            return holders.containsKey(who)||holders.size()<capacity;
        }
        /** Takes (or keeps) the cell, or false when it already holds {@code capacity} others. */
        public synchronized boolean claim(BlockPos pos,byte kind,UUID who,int capacity,long now) {
            var key=new Key(pos.asLong(),kind);
            var holders=map.remove(key);
            if(holders==null) holders=new HashMap<>(2);
            expire(holders,now);
            boolean ok=holders.containsKey(who)||holders.size()<capacity;
            if(ok) holders.put(who,now);
            if(!holders.isEmpty()) map.put(key,holders);
            if(map.size()>CLAIM_CAP) purge(now);
            while(map.size()>CLAIM_CAP) {var it=map.keySet().iterator();it.next();it.remove();}
            return ok;
        }
        /** Keeps a held cell from expiring; false when it is no longer this animal's. */
        public synchronized boolean refresh(BlockPos pos,byte kind,UUID who,long now) {
            var holders=map.get(new Key(pos.asLong(),kind));
            if(holders==null||!holders.containsKey(who)||now-holders.get(who)>ttl) return false;
            holders.put(who,now);
            return true;
        }
        public synchronized void release(BlockPos pos,byte kind,UUID who) {
            var key=new Key(pos.asLong(),kind);
            var holders=map.get(key);
            if(holders==null) return;
            holders.remove(who);
            if(holders.isEmpty()) map.remove(key);
        }
        /** Every cell {@code who} holds (an animal that died or was discarded). */
        public synchronized void releaseAll(UUID who) {
            for(Iterator<Map<UUID,Long>> it=map.values().iterator();it.hasNext();) {
                var holders=it.next();
                holders.remove(who);
                if(holders.isEmpty()) it.remove();
            }
        }
        public synchronized int size() {return map.size();}
        /** Every live cell of one kind (BN-9: the nests the claimants have chosen), oldest first. */
        public synchronized List<BlockPos> cells(byte kind,long now) {
            var out=new ArrayList<BlockPos>();
            for(var e:map.entrySet()) {
                if(e.getKey().kind()!=kind) continue;
                expire(e.getValue(),now);
                if(!e.getValue().isEmpty()) out.add(BlockPos.of(e.getKey().pos()));
            }
            return out;
        }
        /** Whether anybody holds the cell. */
        public synchronized boolean held(BlockPos pos,byte kind,long now) {
            var holders=map.get(new Key(pos.asLong(),kind));
            if(holders==null) return false;
            expire(holders,now);
            return !holders.isEmpty();
        }
    }

    // ---------------------------------------------------------------- the point inside the cell

    /** A point within {@code r} of the top-face centre of {@code spot} that {@code valid} accepts (6 tries), else the
     *  top-face centre plus or minus .3. The height is the spot's top face. */
    public static Vec3 jitter(Env env,BlockPos spot,RandomSource random,double r,Predicate<Vec3> valid) {
        double cx=spot.getX()+.5,cz=spot.getZ()+.5,y=env.topY(spot);
        for(int i=0;i<JITTER_TRIES;i++) {
            var p=new Vec3(cx+(random.nextDouble()*2-1)*r,y,cz+(random.nextDouble()*2-1)*r);
            if(valid==null||valid.test(p)) return p;
        }
        return new Vec3(cx+(random.nextDouble()*.6-.3),y,cz+(random.nextDouble()*.6-.3));
    }

    /** {@link #jitter(Env,BlockPos,RandomSource,double,Predicate)} with open air at the point as the test. */
    public static Vec3 jitter(Env env,BlockPos spot,RandomSource random,double r) {
        return jitter(env,spot,random,r,p->env.openAt(p.x,p.y,p.z));
    }

    /** The mob is within {@code within} of the point on the ground plane and within one block of its height. Replaces
     *  block equality and {@code d <= 1.9} checks. */
    public static boolean arrived(Vec3 position,Vec3 target,double within) {
        double dx=position.x-target.x,dz=position.z-target.z;
        return dx*dx+dz*dz<=within*within&&Math.abs(position.y-target.y)<=1.0;
    }

    public static boolean arrived(Mob mob,Vec3 target,double within) {return arrived(mob.position(),target,within);}

    // ---------------------------------------------------------------- arriving at a point

    /** What {@link Approach} needs of a mob, so the rule is tested on a fake. */
    public interface Mover {
        Vec3 position();
        boolean navigationDone();
        /** {@code PathNavigation.moveTo(BlockPos)}-style: path to the block. */
        void pathTo(BlockPos block,double speed);
        void stopPath();
        /** {@code MoveControl.setWantedPosition}: steer straight to the exact point. */
        void steerTo(Vec3 point,double speed);

        static Mover of(Mob mob) {
            return new Mover() {
                @Override public Vec3 position() {return mob.position();}
                @Override public boolean navigationDone() {return mob.getNavigation().isDone();}
                @Override public void pathTo(BlockPos block,double speed) {mob.getNavigation().moveTo(block.getX()+.5,block.getY(),block.getZ()+.5,speed);}
                @Override public void stopPath() {mob.getNavigation().stop();}
                @Override public void steerTo(Vec3 point,double speed) {mob.getMoveControl().setWantedPosition(point.x,point.y,point.z,speed);}
            };
        }
    }

    public enum State {MOVING,ARRIVED,GAVE_UP}

    /** One walk or swim to a jittered point; call {@link #tick} each goal tick. Farther than {@link #NEAR}: path to the
     *  block (re-pathing when the path is done, at most every {@link #REPATH_EVERY} ticks). Within {@link #NEAR}: stop
     *  the navigation and steer to the exact point until {@link #arrived} (.25) or {@link #GIVE_UP_NEAR} ticks. The
     *  deliberate {@code +.5} here is the block-path leg only; the point itself is never snapped. */
    public static final class Approach {
        private final Mover mover;
        private final Vec3 target;
        private final double speed;
        private int far,near,sincePath=REPATH_EVERY;
        private boolean pathed;
        private State state=State.MOVING;

        public Approach(Mover mover,Vec3 target,double speed) {this.mover=mover;this.target=target;this.speed=speed;}

        public Vec3 target() {return target;}
        public State state() {return state;}

        public State tick() {
            if(state!=State.MOVING) return state;
            var pos=mover.position();
            if(arrived(pos,target,ARRIVED)) {mover.stopPath();return state=State.ARRIVED;}
            double dx=pos.x-target.x,dz=pos.z-target.z;
            if(dx*dx+dz*dz<=NEAR*NEAR) {
                if(pathed||near==0) {mover.stopPath();pathed=false;}
                mover.steerTo(target,speed);
                if(++near>GIVE_UP_NEAR) {mover.stopPath();return state=State.GAVE_UP;}
                return state;
            }
            if(++far>GIVE_UP_FAR) {mover.stopPath();return state=State.GAVE_UP;}
            sincePath++;
            if(!pathed||(mover.navigationDone()&&sincePath>=REPATH_EVERY)) {
                mover.pathTo(BlockPos.containing(target.x,target.y,target.z),speed);
                pathed=true;sincePath=0;
            }
            return state;
        }
    }

    public static Approach approach(Mob mob,Vec3 target,double speed) {return new Approach(Mover.of(mob),target,speed);}
    public static Approach approach(Mover mover,Vec3 target,double speed) {return new Approach(mover,target,speed);}

    // ---------------------------------------------------------------- groups

    /** A kin member as {@link #slot} sees it: its id and where it stands. */
    public record Kin(UUID id,Vec3 position) {}

    /** The group point for {@code self} round {@code centre}: a golden-angle (Vogel) spiral slot by self's rank among the
     *  kin in UUID order, spaced about {@code spacing} apart, plus a push away from any kin standing closer than
     *  {@code spacing/2} to that point. {@code kin} excludes self. */
    public static Vec3 slot(UUID self,Vec3 centre,List<Kin> kin,double spacing) {
        int rank=0;
        for(var k:kin) if(k.id().compareTo(self)<0) rank++;
        double c=spacing/1.6;
        double angle=rank*2.399963229728653,radius=c*Math.sqrt(rank+.5);
        double x=centre.x+Math.cos(angle)*radius,z=centre.z+Math.sin(angle)*radius;
        double px=0,pz=0,near=spacing*.5;
        for(var k:kin) {
            double dx=x-k.position().x,dz=z-k.position().z,d=Math.sqrt(dx*dx+dz*dz);
            if(d>=near) continue;
            if(d<1e-6) {dx=Math.cos(angle);dz=Math.sin(angle);d=1;}
            double push=(near-d)*.5;
            px+=dx/d*push;pz+=dz/d*push;
        }
        double len=Math.sqrt(px*px+pz*pz),cap=spacing*.5;
        if(len>cap) {px*=cap/len;pz*=cap/len;}
        return new Vec3(x+px,centre.y,z+pz);
    }

    /** Where a follower aims: behind the leader (against {@code heading}) by {@code back} and to one side by up to
     *  {@code side}, both varied per animal from its UUID, never at the leader itself. */
    public static Vec3 behind(UUID self,Vec3 leader,Vec3 heading,double back,double side) {
        double hx=heading.x,hz=heading.z,len=Math.sqrt(hx*hx+hz*hz);
        if(len<1e-6) {hx=1;hz=0;len=1;}
        hx/=len;hz/=len;
        long h=self.getMostSignificantBits()*31+self.getLeastSignificantBits();
        h^=h>>>29;h*=0xBF58476D1CE4E5B9L;h^=h>>>32;
        double u=((h&0xFFFF)/65535.0),v=(((h>>>16)&0xFFFF)/65535.0);
        double b=back*(.7+.6*u);
        double s=side*(.3+.7*v)*(((h>>>32)&1)==0?1:-1);
        return new Vec3(leader.x-hx*b-hz*s,leader.y,leader.z-hz*b+hx*s);
    }

    // ---------------------------------------------------------------- memories

    /** What a memory keeps: a centre and a radius, not a block. Each visit re-picks a cell inside it. */
    public record Area(Vec3 centre,double radius) {
        public boolean contains(Vec3 p) {
            double dx=p.x-centre.x,dz=p.z-centre.z;
            return dx*dx+dz*dz<=radius*radius;
        }
        /** Up to {@code samples} random columns inside the area (not a scan), at the centre's height plus or minus
         *  {@code dy}, that {@code valid} accepts. */
        public List<BlockPos> sample(RandomSource random,int dy,int samples,Predicate<BlockPos> valid) {
            var out=new ArrayList<BlockPos>();
            for(int i=0;i<samples;i++) {
                double a=random.nextDouble()*Math.PI*2,d=Math.sqrt(random.nextDouble())*radius;
                var cell=BlockPos.containing(centre.x+Math.cos(a)*d,centre.y+(dy==0?0:random.nextInt(2*dy+1)-dy),centre.z+Math.sin(a)*d);
                if(valid.test(cell)&&!out.contains(cell)) out.add(cell);
            }
            return out;
        }
        /** A claimed cell inside the area, or null. */
        public BlockPos choose(Claims claims,byte kind,int capacity,UUID who,RandomSource random,int dy,Predicate<BlockPos> valid,long now) {
            var cells=sample(random,dy,PICK_BEST*2,valid);
            var got=pick(random,cells,c->0,1,c->claims.free(c,kind,who,capacity,now));
            return got!=null&&claims.claim(got,kind,who,capacity,now)?got:null;
        }
    }
}
