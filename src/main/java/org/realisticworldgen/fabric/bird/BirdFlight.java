package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.fabric.Heights;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.mob.Spots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.PriorityQueue;

/** R336, R366, R434. Real flight: a bird TAKES OFF, FLIES and LANDS -- round things, under them, and never through them.
 *
 *  Reported from play (R434): "all bird pathfinding ai needs to be fixed, they try and pathfind through leaves and just
 *  descend upon a block instead of flying under and around to it". The flight before this was pure velocity: straight
 *  up, a straight line at a height above the two ends, and straight down onto the target from nine blocks out. Nothing
 *  in it knew a tree was there. A roost under a canopy was reached by flying into the leaves and grinding along them, a
 *  bird taking off under a canopy climbed into its own tree, and every landing was a stoop onto the block from above.
 *
 *  Now a flight is PLANNED when it starts, in three dimensions, with leaves, logs and every block that has a collision
 *  shape as an obstacle, and then flown along the plan:
 *  <ol>
 *  <li>OUT. A bird under cover first flies out LEVEL, under the canopy, to the nearest open sky -- a short search over
 *      the air cells round it ({@link #toSky}) -- and only then climbs.</li>
 *  <li>UP AND ACROSS. It climbs in open air to a cruise over everything on its line (the tallest thing under the line,
 *      read from the world's own height of what blocks motion, which counts leaves, plus a margin), and flies the line.</li>
 *  <li>DOWN, AWAY FROM THE TARGET. It comes down in open air to the START of its final approach, not onto the target:
 *      for a target in the open, a point five to seven blocks out on the side it is coming from with open sky over it;
 *      for a target under a canopy, the open-sky end of the same air search run back from the target, so the approach
 *      finds the gap between the trunks and goes in under the leaves.</li>
 *  <li>IN, LOW AND LEVEL. The final approach is flown level or on a shallow glide, and the last block and a half is the
 *      FLARE -- slowing hard with the legs coming forward -- and the landing.</li>
 *  </ol>
 *  Every leg of the plan is checked by sweeping the bird's own box along it, and a leg found blocked in flight (a door
 *  shut, a tree grown) replans from where the bird is. Cheap: the planning is bounded searches run once, when a flight
 *  starts; flying is a handful of adds a tick. The plan never reads an unloaded chunk.
 *
 *  A bird holds one of these and ticks it. {@link #flyTo} starts a flight; {@link #flying()} is what the model reads to
 *  beat its wings; {@link #arrived()} is true for the one tick the flight ends on. */
public final class BirdFlight {
    /** What part of the flight it is in. GROUNDED is also "not flying", which is most of the time. */
    public enum Phase {GROUNDED,CLIMB,CRUISE,DESCEND}

    /** How far the air searches look, and how many cells they may open, for the way out and the way in. */
    static final int SEARCH_RADIUS=14,SEARCH_NODES=900;
    /** How far out a final approach to a target in the open starts, and how much higher than the target. */
    static final double APPROACH_NEAR=5,APPROACH_FAR=7,APPROACH_RISE=1.2;
    /** How far over the tallest thing on its line a bird cruises, at the least. */
    static final double CLEARANCE=2.5;
    /** The flare: the last this many blocks of the approach, in which it brakes to a landing. */
    static final double FLARE=1.6;

    private final PathfinderMob bird;
    /** How far above the higher of the two ends it cruises, how fast it adds speed, and how hard it climbs. */
    private final double height,speed,lift;
    private Phase phase=Phase.GROUNDED;
    private BlockPos to;
    /** The exact landing point inside {@link #to}, or null for the cell's bottom centre. */
    private Vec3 aim;
    private final List<Vec3> route=new ArrayList<>();
    /** Where on the route the final approach begins: the legs from here are flown low and level. */
    private int next,approach;
    private int timer,replans,blocked,stall;
    private double best=Double.MAX_VALUE;
    private boolean arrived;
    // What the last flight did, for the world smoke to read (R434).
    private int bumps,lastBumps,lastTicks;
    private boolean levelLanding,planned;
    private final ArrayDeque<Vec3> recent=new ArrayDeque<>();

    /** @param height blocks above the higher end of the flight that it cruises at, at the least.
     *  @param speed blocks a tick it adds towards the target while cruising.
     *  @param lift blocks a tick it adds upward while climbing. */
    public BirdFlight(PathfinderMob bird,double height,double speed,double lift) {
        this.bird=bird;this.height=height;this.speed=speed;this.lift=lift;
    }

    /** Set off for a place. A bird already flying somewhere simply changes its mind, which is what a bird does. */
    public void flyTo(BlockPos target) {flyTo(target,null);}

    /** BN-11 (BIRDS-NESTS 2.6). A landing at a POINT inside the target cell, not its centre: {@code point} comes from
     *  {@link #landing} (a {@link Spots#jitter} of the perch's top face) so two birds sent to one perch do not stack on one
     *  spot. A null point lands on the cell's bottom centre as before. */
    public void flyTo(BlockPos target,Vec3 point) {
        aim=point;
        to=target;arrived=false;timer=0;replans=0;blocked=0;stall=0;best=Double.MAX_VALUE;bumps=0;recent.clear();
        plan();
        phase=Phase.CLIMB;
    }

    /** BN-11. A landing point for {@code who} on {@code perch}: the perch cell is CLAIMED (capacity 1 for a branch block or a
     *  fence post, 2 or 3 for a long log top) and the point is a {@link Spots#jitter} of its top face. Null when the perch is
     *  full. Pure over the claims table and an {@link Spots.Env}, so it is tested without a world. */
    public static Vec3 landing(Spots.Env env,Spots.Claims claims,UUID who,BlockPos perch,int capacity,net.minecraft.util.RandomSource random,long now) {
        if(!claims.claim(perch,PERCH,who,capacity,now)) return null;
        return Spots.jitter(env,perch,random,.35);
    }
    /** Perch claims share the routine's kind byte. */
    public static final byte PERCH=BirdRoutine.RoutineGoal.PERCH;
    /** Give up and come down wherever it is. */
    public void stop() {finish(false);to=null;}
    public Phase phase() {return phase;}
    /** R430. The phase as one byte, for a bird's synced data. This object is only ever TICKED on the server, so on the
     *  client {@link #phase()} is GROUNDED for ever -- a bird sends this and its model reads {@link #phase(byte)}. */
    public byte code() {return (byte)phase.ordinal();}
    /** The phase a synced byte names. */
    public static Phase phase(byte code) {return Phase.values()[Math.clamp(code,0,Phase.values().length-1)];}
    public boolean flying() {return phase!=Phase.GROUNDED;}
    /** True for the one tick the flight finished on. */
    public boolean arrived() {return arrived;}
    public BlockPos target() {return to;}
    /** How far into the flight it is, which is what a model uses to fold the legs up and put them down again. */
    public float settling() {return phase==Phase.DESCEND?1:0;}
    /** Where a bird should be drawn relative to the ground while it flies, for a model that folds its legs. */
    public Vec3 velocity() {return bird.getDeltaMovement();}
    /** R434, for the world smoke: ticks of the last finished flight spent pressing into a block, how long it took,
     *  whether it came in level, and whether a clear plan was found for it. */
    public int lastBumps() {return lastBumps;}
    public int lastTicks() {return lastTicks;}
    public boolean levelLanding() {return levelLanding;}
    public boolean planned() {return planned;}
    public List<Vec3> route() {return List.copyOf(route);}

    // ---------------------------------------------------------------- the plan

    /** How long planning has taken, over every flight on this server, for the world smoke to report (R434). */
    public static final java.util.concurrent.atomic.AtomicLong PLAN_NANOS=new java.util.concurrent.atomic.AtomicLong(),
            PLANS=new java.util.concurrent.atomic.AtomicLong(),PLAN_WORST=new java.util.concurrent.atomic.AtomicLong();
    private void plan() {
        long t0=System.nanoTime();
        planOnce();
        long took=System.nanoTime()-t0;
        PLAN_NANOS.addAndGet(took);PLANS.incrementAndGet();PLAN_WORST.accumulateAndGet(took,Math::max);
        if(TRACE&&took>20_000_000L) org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.info("[flight] slow plan {} ms: {} from {} to {}, route {}, air cells asked {}",
                took/1_000_000,net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(bird.getType()).getPath(),
                bird.blockPosition().toShortString(),to.toShortString(),route.size(),asked);
    }
    static final boolean TRACE=System.getProperty("realistic_worldgen.smoke.trace","").contains("flight");
    private int asked;
    /** The most a plan may take, in nanoseconds: a search still running at this is cut short and the flight goes by
     *  what it has, so no bird ever costs the server a noticeable tick. */
    static final long BUDGET=4_000_000L;
    private long deadline;
    private void planOnce() {
        route.clear();next=0;approach=0;planned=true;fits.clear();asked=0;
        deadline=System.nanoTime()+BUDGET;
        var level=bird.level();
        Vec3 start=bird.position();
        Vec3 goal=aim!=null?aim:Vec3.atBottomCenterOf(to);
        // OUT: from under cover, level to the nearest open sky.
        List<Vec3> out=open(start)?List.of():toSky(start,false);
        Vec3 exit=out.isEmpty()?start:out.getLast();
        // IN: the start of the final approach, and the way from it to the target.
        List<Vec3> in;
        if(open(goal)) in=approachInOpen(goal,exit);
        else {
            var found=toSky(goal,true);
            in=new ArrayList<>(found.reversed());
            in.add(goal);
            if(found.isEmpty()) {planned=false;in=List.of(goal.add(0,height,0),goal);}
            else {
                // IN FROM THE OPEN, LOW: the approach is drawn back out past the canopy's edge on the line the air
                // search came in by, so the bird comes down in open air well short of the trees and flies in level,
                // rather than dropping through the gap at the edge.
                var edge=in.get(0);var inside=in.size()>1?in.get(1):goal;
                var away=new Vec3(edge.x-inside.x,0,edge.z-inside.z);
                if(away.lengthSqr()<1e-4) away=new Vec3(edge.x-goal.x,0,edge.z-goal.z);
                if(away.lengthSqr()>1e-4) {
                    away=away.normalize();
                    Vec3 low=null;
                    for(double r:new double[]{7,5,3.5,2}) {
                        for(double up:new double[]{.8,1.8}) {
                            var p=edge.add(away.scale(r)).add(0,up,0);
                            if(open(p)&&free(p)&&clear(p,edge)) {low=p;break;}
                        }
                        if(low!=null) break;
                    }
                    if(low!=null) {
                        in.addFirst(low);
                        // And a glide down to that from further out, so the whole of the way in is shallow.
                        var glide=low.add(away.scale(8)).add(0,3,0);
                        if(open(glide)&&free(glide)&&clear(glide,low)) in.addFirst(glide);
                    }
                }
            }
        }
        Vec3 entry=in.getFirst();
        // OFF THE GROUND first: a bird standing springs up before it goes anywhere, so nothing is skimmed.
        if(bird.onGround()&&free(start.add(0,1.1,0))) route.add(start.add(0,1.1,0));
        route.addAll(lifted(out));
        // A short hop in clear air is flown straight: no climb to a cruise for a flight across a clearing.
        if(exit.distanceTo(entry)<12&&clear(exit,entry)) {
            route.add(entry);
        } else {
            double cruise=cruiseOver(exit,entry);
            route.add(new Vec3(exit.x,cruise,exit.z));
            // Down to the approach on a glide, not a drop: the descent starts a way back along the line in.
            Vec3 flat=new Vec3(entry.x-exit.x,0,entry.z-exit.z);
            double run=Math.min(flat.length()*.6,(cruise-entry.y)*1.4);
            Vec3 top=flat.lengthSqr()>1e-4?new Vec3(entry.x,cruise,entry.z).subtract(flat.normalize().scale(run)):new Vec3(entry.x,cruise,entry.z);
            if(!clear(top,entry)) top=new Vec3(entry.x,cruise,entry.z);
            route.add(top);
            route.add(entry);
        }
        approach=route.size()-1;
        var inner=lifted(in.subList(1,Math.max(1,in.size()-1)));
        route.addAll(inner);
        if(in.size()>1) route.add(in.getLast());
        smooth();
        fits.clear();
    }
    /** The air cells of a search flown a little over their floors where there is room, so a bird going out under a
     *  canopy does not skim the ground. */
    private List<Vec3> lifted(List<Vec3> cells) {
        var out=new ArrayList<Vec3>(cells.size());
        for(var c:cells) out.add(free(c.add(0,.45,0))?c.add(0,.45,0):c);
        return out;
    }
    /** Whether a point is under open sky: at or over the top of everything that blocks motion in its column, leaves
     *  counted. A column not loaded is taken as open, so the plan never loads one. */
    private boolean open(Vec3 at) {
        var level=bird.level();
        // Every column the bird's box stands over, not only the one under its middle: a hole in a canopy the bird's
        // middle fits and its wings do not is not open sky.
        double hw=bird.getBoundingBox().getXsize()/2;
        for(double ox:new double[]{-hw,hw}) for(double oz:new double[]{-hw,hw}) {
            int x=Mth.floor(at.x+ox),z=Mth.floor(at.z+oz);
            if(!level.hasChunk(x>>4,z>>4)) continue;
            if(at.y<Heights.free(level,Heightmap.Types.MOTION_BLOCKING,x,z)-.01) return false;
        }
        return true;
    }
    private double top(double x,double z) {
        var level=bird.level();
        int bx=Mth.floor(x),bz=Mth.floor(z);
        if(!level.hasChunk(bx>>4,bz>>4)) return bird.getY();
        return Heights.free(level,Heightmap.Types.MOTION_BLOCKING,bx,bz);
    }
    /** A cruise over the tallest thing under the line from a to b, and never under the bird's own cruise height over
     *  the higher end. */
    private double cruiseOver(Vec3 a,Vec3 b) {
        double high=Math.max(a.y,b.y);
        double d=Math.hypot(b.x-a.x,b.z-a.z);
        int steps=Math.max(1,(int)Math.ceil(d/3));
        for(int i=0;i<=steps;i++) {
            double t=i/(double)steps;
            double x=a.x+(b.x-a.x)*t,z=a.z+(b.z-a.z)*t;
            for(int ox=-1;ox<=1;ox++) for(int oz=-1;oz<=1;oz++) high=Math.max(high,top(x+ox,z+oz)+CLEARANCE);
        }
        return Math.max(high,Math.max(a.y,b.y)+Math.min(height,4));
    }
    /** THE FINAL APPROACH TO A TARGET IN THE OPEN: a point five to seven blocks out and a little higher, with open sky
     *  over it and a clear line in, preferring the side the bird is coming from. */
    private List<Vec3> approachInOpen(Vec3 goal,Vec3 from) {
        double base=Math.atan2(from.z-goal.z,from.x-goal.x);
        for(double r:new double[]{APPROACH_FAR,APPROACH_NEAR,3.5}) {
            for(int k=0;k<16;k++) {
                double a=base+(k%2==0?1:-1)*((k+1)/2)*Math.PI/8;
                Vec3 at=new Vec3(goal.x+Math.cos(a)*r,goal.y+APPROACH_RISE*r/APPROACH_FAR,goal.z+Math.sin(a)*r);
                if(!open(at)||!free(at)) continue;
                if(clear(at,goal.add(0,.1,0))) return List.of(at,goal);
            }
        }
        // Nowhere clear to come in level from: in from straight over it, which is at least clear air.
        return List.of(goal.add(0,Math.max(2,height*.5),0),goal);
    }

    /** THE AIR SEARCH: from a point under cover, over the air cells the bird fits in, to the nearest cell under open
     *  sky, level moves cheaper than rising or falling -- and when {@code in} is true (the way to a target, searched
     *  backwards from it) a rise or fall near the target costs more still, so the last blocks of an approach are level.
     *  Returns the cells from the first step out to the open-sky end, or nothing when there is no way within the
     *  search's reach. */
    private List<Vec3> toSky(Vec3 from,boolean in) {
        var level=bird.level();
        BlockPos origin=BlockPos.containing(from);
        record Node(BlockPos at,double cost) {}
        var open=new PriorityQueue<Node>((p,q)->Double.compare(p.cost(),q.cost()));
        var cost=new HashMap<Long,Double>();var came=new HashMap<Long,Long>();
        open.add(new Node(origin,0));cost.put(origin.asLong(),0.0);
        int opened=0;BlockPos found=null,fallback=null;
        int[][] steps={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{1,0,1},{1,0,-1},{-1,0,1},{-1,0,-1},{0,1,0},{0,-1,0}};
        while(!open.isEmpty()&&opened<SEARCH_NODES&&((opened&31)!=0||System.nanoTime()<deadline)) {
            var node=open.poll();
            var at=node.at();
            if(node.cost()>cost.getOrDefault(at.asLong(),Double.MAX_VALUE)) continue;
            opened++;
            if(!at.equals(origin)&&open(Vec3.atBottomCenterOf(at))) {
                // THE WAY IN COMES FROM THE SIDE: a cell of open sky reached sideways, with open air three blocks further
                // on the same way, is the canopy's EDGE; one reached straight up is a hole in it. The edge is taken; a
                // hole only when no edge is within reach.
                var parent=came.get(at.asLong());
                if(!in||parent==null) {found=at;break;}
                var prev=BlockPos.of(parent);
                int dx=at.getX()-prev.getX(),dz=at.getZ()-prev.getZ();
                var beyond=Vec3.atBottomCenterOf(at.offset(dx*3,0,dz*3));
                if((dx!=0||dz!=0)&&open(beyond)&&free(beyond)) {found=at;break;}
                if(fallback==null) fallback=at;
                continue;
            }
            for(int[] s:steps) {
                var n=at.offset(s[0],s[1],s[2]);
                if(Math.abs(n.getX()-origin.getX())>SEARCH_RADIUS||Math.abs(n.getZ()-origin.getZ())>SEARCH_RADIUS
                        ||Math.abs(n.getY()-origin.getY())>SEARCH_RADIUS) continue;
                if(!level.hasChunk(n.getX()>>4,n.getZ()>>4)||!freeCell(n)) continue;
                // A diagonal must not cut a corner it would clip.
                if(s[0]!=0&&s[2]!=0&&(!freeCell(at.offset(s[0],0,0))||!freeCell(at.offset(0,0,s[2])))) continue;
                double step=s[1]!=0?(in?3.0:1.4):(s[0]!=0&&s[2]!=0?1.414:1);
                if(in&&s[1]!=0&&n.distManhattan(origin)<6) step+=3.0;
                double c=node.cost()+step;
                if(c<cost.getOrDefault(n.asLong(),Double.MAX_VALUE)) {cost.put(n.asLong(),c);came.put(n.asLong(),at.asLong());open.add(new Node(n,c));}
            }
        }
        if(found==null) found=fallback;
        if(found==null) return List.of();
        var cells=new ArrayList<Vec3>();
        for(long k=found.asLong();k!=origin.asLong();k=came.get(k)) cells.add(Vec3.atBottomCenterOf(BlockPos.of(k)));
        return cells.reversed();
    }
    /** The cells the air search has already asked about this plan: each is asked once, not once a neighbour. */
    private final HashMap<Long,Boolean> fits=new HashMap<>();
    private boolean freeCell(BlockPos cell) {
        return fits.computeIfAbsent(cell.asLong(),k->free(Vec3.atBottomCenterOf(cell)));
    }
    /** Whether the bird's box fits at a point, its feet there. */
    private boolean free(Vec3 feet) {
        asked++;
        var box=bird.getBoundingBox();
        double hw=box.getXsize()/2,h=box.getYsize();
        return bird.level().noCollision(bird,new AABB(feet.x-hw,feet.y+.02,feet.z-hw,feet.x+hw,feet.y+h,feet.z+hw));
    }
    /** Whether one tick's move is clean the way the game makes it: up or down first, then along each flat axis in
     *  turn -- a step whose ends are both clear can still clip a corner on the way, and that clip is a collision. */
    private boolean sweeps(Vec3 at,Vec3 v) {
        return exact(at.add(0,v.y,0))&&exact(at.add(v.x,v.y,0))&&exact(at.add(0,v.y,v.z))&&exact(at.add(v));
    }
    /** The box exactly as the game will move it -- not lifted off its floor as the planner's is -- so a move that would
     *  skim the edge of a step it is flying level with is caught. The ground under a landing bird is not an obstacle. */
    private boolean exact(Vec3 feet) {
        var box=bird.getBoundingBox();
        double hw=box.getXsize()/2,h=box.getYsize();
        return bird.level().noCollision(bird,new AABB(feet.x-hw,feet.y+1e-4,feet.z-hw,feet.x+hw,feet.y+h,feet.z+hw));
    }
    /** Whether the bird's box can be swept from one point to the other without touching a block. */
    private boolean clear(Vec3 a,Vec3 b) {
        double d=a.distanceTo(b);
        int steps=Math.max(1,(int)Math.ceil(d/.5));
        for(int i=1;i<=steps;i++) {
            var p=a.lerp(b,i/(double)steps);
            if(!bird.level().hasChunk(Mth.floor(p.x)>>4,Mth.floor(p.z)>>4)) continue;
            if(!free(p)) return false;
        }
        return true;
    }
    /** Pulls the route taut: a waypoint that can be skipped because the one after it is in clear sight is skipped, so
     *  a bird flies lines and not a staircase of cells. The start of the final approach is kept. */
    private void smooth() {
        var out=new ArrayList<Vec3>();
        Vec3 from=bird.position();
        int newApproach=0;
        // Two stretches, pulled taut separately: everything up to the start of the approach, and the approach itself.
        for(int stretch=0;stretch<2;stretch++) {
            int lo=stretch==0?0:approach+1,hi=stretch==0?approach:route.size()-1;
            int i=lo;
            while(i<=hi) {
                int far=i;
                // Ten waypoints ahead at most, and none past the budget: pulling a long stretch of cells taut is the
                // dearest thing in a plan, and a route of cells is already a clear one.
                if(System.nanoTime()<deadline)
                    for(int j=Math.min(hi,i+10);j>i;j--) if(clear(from,route.get(j))) {far=j;break;}
                out.add(route.get(far));
                from=route.get(far);
                i=far+1;
            }
            if(stretch==0) newApproach=Math.max(0,out.size()-1);
        }
        route.clear();route.addAll(out);approach=Math.min(newApproach,Math.max(0,route.size()-1));
    }

    // ---------------------------------------------------------------- flying it

    public void tick() {
        arrived=false;
        if(phase==Phase.GROUNDED) return;
        if(to==null||route.isEmpty()) {stop();return;}
        // A flight that has gone on far too long has failed at something; it comes down rather than circling for ever.
        if(++timer>900) {finish(false);return;}
        var at=bird.position();
        var aim=route.get(next);
        var toward=aim.subtract(at);
        double d=toward.length(),flat=Math.hypot(toward.x,toward.z);
        boolean last=next==route.size()-1;
        boolean final_=next>=approach;
        double top=speed*11.5;
        double want;
        if(last&&d<FLARE) want=Math.max(.06,top*.45*d/FLARE);
        else if(final_) want=top*.45;
        else want=top;
        // A sharp turn at the next waypoint is taken slowly: momentum round a trunk is what puts a bird into it.
        if(!last&&d<3) {
            var after=route.get(next+1).subtract(aim);
            if(after.lengthSqr()>1e-4&&toward.lengthSqr()>1e-4&&after.normalize().dot(toward.normalize())<.7) want*=.5;
        }
        // Climbing is slower work than cruising.
        if(toward.y>flat) want=Math.min(want,lift*9);
        var desired=d<1e-4?Vec3.ZERO:toward.scale(want/d);
        var v=bird.getDeltaMovement();
        // Turned toward what it wants by a share a tick: a bird banks round a waypoint, it does not snap.
        double steer=final_?.22:.14;
        var nv=v.add(desired.subtract(v).scale(steer));
        // LOOK BEFORE IT MOVES: a step that would put the box into a block is taken straight at the waypoint instead,
        // which the plan says is clear, and if even that is not, it holds where it is and replans.
        if(!sweeps(at,nv)) {
            nv=d<1e-4?Vec3.ZERO:toward.scale(Math.min(want,d)/d);
            if(!sweeps(at,nv)) {
                // Onto the waypoint's own line, level, if it has drifted off it; else over what it has come on, if
                // there is air over it; else it holds.
                var side=new Vec3(toward.x,0,toward.z);
                side=side.length()>.05?side.scale(Math.min(.12,side.length())/side.length()):Vec3.ZERO;
                if(side.lengthSqr()>0&&sweeps(at,side)) nv=side;
                else nv=free(at.add(0,.15,0))?new Vec3(0,.15,0):Vec3.ZERO;
                blocked+=3;
            }
        }
        bird.setDeltaMovement(nv);
        bird.move(MoverType.SELF,nv);
        if(bird.horizontalCollision||bird.verticalCollision&&!bird.onGround()) {bumps++;blocked++;} else blocked=0;
        recent.addLast(bird.position());
        if(recent.size()>14) recent.removeFirst();
        phase=final_?Phase.DESCEND:toward.y>flat*.6?Phase.CLIMB:Phase.CRUISE;
        face(nv);
        // A leg found blocked in flight is replanned from here, twice at most; a flight that is still blocked after
        // that, or has made no ground on its waypoint for three seconds, is given up and the bird comes down.
        double gap=bird.position().distanceTo(aim);
        if(gap<best-.3) {best=gap;stall=0;} else stall++;
        if(blocked>=6||stall>=60) {
            if(replans<2) {replans++;blocked=0;stall=0;best=Double.MAX_VALUE;plan();return;}
            finish(false);return;
        }
        double reach=last?.55:final_?1.0:1.6;
        if(bird.position().distanceTo(aim)<reach||!last&&passed(aim)) {
            if(last) {finish(true);return;}
            next++;best=Double.MAX_VALUE;stall=0;
        }
        if(last&&(bird.onGround()||bird.isInWater())&&flat<1.4&&Math.abs(toward.y)<1.2) finish(true);
    }
    /** Past a waypoint: it has gone by it and the next is nearer than this one was. */
    private boolean passed(Vec3 aim) {
        if(next+1>=route.size()) return false;
        var after=route.get(next+1);
        return bird.position().distanceTo(after)<aim.distanceTo(after);
    }
    private void finish(boolean landed) {
        if(landed) {
            arrived=true;
            // LEVEL: over its last few ticks in, it fell less than it travelled -- a glide, not a drop.
            if(recent.size()>=4) {
                var a=recent.getFirst();var b=recent.getLast();
                double fall=a.y-b.y,run=Math.hypot(b.x-a.x,b.z-a.z);
                levelLanding=fall<Math.max(.25,run*.58);
            } else levelLanding=true;
            var v=bird.getDeltaMovement();
            bird.setDeltaMovement(v.x*.2,Math.min(0,v.y),v.z*.2);
        }
        lastBumps=bumps;lastTicks=timer;
        phase=Phase.GROUNDED;route.clear();to=null;
    }
    /** A flying bird faces where it is going: it does not fly sideways and it does not look about. */
    private void face(Vec3 v) {
        double flat=Math.hypot(v.x,v.z);
        if(flat<.01) return;
        float yaw=(float)(Mth.atan2(v.z,v.x)*Mth.RAD_TO_DEG)-90;
        bird.setYRot(yaw);bird.yBodyRot=yaw;bird.yHeadRot=yaw;
        bird.setXRot((float)Math.clamp(-v.y*90,-35,35));
    }
}
