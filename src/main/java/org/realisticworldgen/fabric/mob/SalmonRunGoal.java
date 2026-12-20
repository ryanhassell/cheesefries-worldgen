package org.realisticworldgen.fabric.mob;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.AbstractSchoolingFish;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.RiverLee;
import org.realisticworldgen.fabric.SalmonRun;
import org.realisticworldgen.fabric.SalmonRunHotspots;
import org.realisticworldgen.mixin.SchoolingFishLeaderAccessor;

import java.util.EnumSet;

/** R310, R335. The run, from the fish's side: hold, push, leap, fail, leap again, reach the gravel, spawn, die.
 *
 *  This is ONE goal rather than six, and that is deliberate. R310 describes a single journey with stages, not six
 *  independent urges competing for an AI slot; six goals would each have to re-derive where the fish is in the journey,
 *  and the one thing that must never happen is two of them disagreeing and a fish oscillating at the foot of a fall.
 *
 *  <h2>The stages</h2>
 *  <ul>
 *  <li>HOLD -- in a pool. The fish rests, faces into the current and recovers {@link #vigour}. This is most of a run,
 *      and it is the part that makes a pool below a fall look the way R310 wants it to look: full of fish, waiting.
 *      R310 was revised from play to run ALL YEAR rather than once in autumn, which changes nothing in this class --
 *      what a fish does on a river it is running is the same thing whatever the date -- and changes how many are in
 *      the river at a time, which is {@link org.realisticworldgen.fabric.SalmonRun#density}.</li>
 *  <li>PUSH -- up the channel, toward the water the model says is higher. Costs vigour steadily. A fish out of vigour
 *      drops back to HOLD, which is why a run is a series of pushes and not a swim.</li>
 *  <li>LEAP -- at a fall. The fish throws itself up and forward with a real impulse, and MOSTLY FAILS: see
 *      {@link #leapOdds}. A failure costs vigour and the fish washes back into the pool; a success puts it in the water
 *      above the lip and it pushes on. A player watching a fall sees this over and over, which is the picture R310 is
 *      actually asking for.</li>
 *  <li>GRAVEL -- at the headwaters. It works the bed until it CUTS A NEST in it (R397,
 *      {@link org.realisticworldgen.fabric.Redds#cut}), and it is done travelling.</li>
 *  <li>GUARD -- over the finished redd. It holds station on the mound and shoves any other adult off it, and while it
 *      is alive nothing robs the nest. R397's "the fish that dug it defends it", as a timer rather than a promise.</li>
 *  <li>SPENT -- it dies where it spawned, and {@link SalmonRun#litter} puts the body on the bank.</li>
 *  </ul>
 *
 *  <h2>What makes it cheap, and what makes it vanilla elsewhere</h2>
 *  {@link #canUse} asks, in this order: is it a server, is the run season open (one modulo on the day clock), and only
 *  then -- at most once every {@link #RECHECK} ticks -- whether this fish is on a river the model runs. Nothing else is
 *  asked at all. A salmon in the sea, in a vanilla dimension, in a superflat, in a player's fish tank, or in any of the
 *  other twenty-four days of the year fails at the first or second question and this class does nothing whatever.
 *
 *  The goal takes {@link Goal.Flag#MOVE} and {@link Goal.Flag#LOOK} while it runs, so vanilla's own swimming and
 *  schooling goals yield to it exactly as they yield to vanilla's panic goal, and get them straight back when the fish
 *  is off the run. Nothing is removed from the salmon: not a drop, not the bucket, not breeding, not the spawn egg. */
public final class SalmonRunGoal extends Goal {
    /** How often the expensive question -- is this river a run river -- may be asked again, in ticks. Five seconds:
     *  a fish does not leave a river between one and the next. */
    public static final int RECHECK=100;
    /** How far ahead the fish looks for the water it is trying to get to. Small: a fish steers by the current in front
     *  of its nose, not by a map. */
    public static final int LOOK=9;
    /** How tall a wall of falling water counts as a fall to leap at, and how far in front it will look for one. */
    public static final int FALL_HEIGHT=8,FALL_LOOK=4;
    /** The whole store of effort a fish has, and what things cost it. A run is an exhaustion, and the numbers are what
     *  make the run take days rather than minutes: a push drains it slowly, a leap costs a big slice of it, and a rest
     *  in a pool puts it back at about a third of the rate it went. */
    public static final float VIGOUR=1F,PUSH_COST=.0016F,LEAP_COST=.11F,REST_GAIN=.0026F;
    /** How long it holds in a pool before it tries again, at least and at most. */
    public static final int HOLD_MIN=120,HOLD_MAX=420;
    /** How long a leap is airborne before the fish is judged to have made it or not. */
    public static final int LEAP_TICKS=14;
    /** Ticks working the bed before the nest is cut. Long enough that a player who walks up to the headwaters finds
     *  fish on the gravel rather than only the mark they left. */
    public static final int GRAVEL_TICKS=1200;
    /** R397. Ticks standing over the finished nest before the fish is spent, how often it tries to cut while it is on
     *  the gravel, and how far it will drive another fish off its own redd.
     *
     *  The guard is not decoration: {@link org.realisticworldgen.fabric.Redds#rob} refuses a nest that has its hen
     *  over it, so this timer is exactly how long a redd is safe from the bears and the herons working the same
     *  river. When it runs out the fish dies, the body goes on the bank, and the nest is on its own. */
    public static final int GUARD_TICKS=1800,CUT_EVERY=40;
    public static final double SHOVE=2.2;
    /** The share of leaps that succeed at full vigour, and at none. R310: "again and again, most of them failing and
     *  falling back". A fresh fish gets up about one try in five; a tired one almost never does. */
    public static final float LEAP_BEST=.20F,LEAP_WORST=.02F;
    /** RL-20. A holding fish porpoises with probability 1 / this per tick; step and rock leaps are looked for every
     *  {@code LEAP_CHECK} ticks; a follower further than {@code POD_LOSE} blocks from its leader leaves the pod. */
    public static final int PORPOISE_ODDS=2400,LEAP_CHECK=10;
    public static final double POD_LOSE=12;

    public enum Stage {HOLD,PUSH,LEAP,GRAVEL,GUARD,SPENT}

    /** RL-20. The goals of live fish and the fish whose goal is running, so a pod follower can read its leader's stage and
     *  the run-salmon coupling provider (RiverLifeContent) can ask. Weak keys; server thread only. The value is a
     *  WeakReference because the goal holds its fish strongly: a strong value would pin every salmon for the JVM's life. */
    private static final java.util.Map<AbstractFish,java.lang.ref.WeakReference<SalmonRunGoal>> GOALS=
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Set<AbstractFish> RUNNING=
            java.util.Collections.newSetFromMap(java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>()));
    /** True while this fish's run goal is active: a run fish feels the whole river (coupling k = 1, C15). */
    public static boolean running(net.minecraft.world.entity.Entity entity) {
        return entity instanceof AbstractFish fish&&RUNNING.contains(fish);
    }

    /** R397. Which nest each fish is standing over, so anything that wants to know whether a redd is guarded can ask
     *  without reaching into an AI list. Weak keys: a fish that dies or unloads takes its entry with it, and nothing
     *  here keeps one alive. Written and read on the server thread only. */
    private static final java.util.Map<AbstractFish,BlockPos> GUARDS=
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static boolean guarding(AbstractFish fish,BlockPos redd) {
        var at=GUARDS.get(fish);
        return at!=null&&at.closerThan(redd,org.realisticworldgen.fabric.Redds.GUARD_REACH);
    }

    private final AbstractFish fish;
    private Stage stage=Stage.HOLD;
    /** RL-20: the policy and the vigour (the single store of effort; {@link #vigour()} reads it). */
    private final SalmonSwim.Brain brain=new SalmonSwim.Brain();
    private int timer,recheck,leaps,onGravel,guard;
    /** RL-20: the river as the fish feels it, read every 4 ticks: the free stream, the unit UPSTREAM direction, the lee. */
    private boolean flowKnown;
    private double flowSpeed,cEff,upX,upZ,lee,lastX,lastZ,lastD;
    private int flowAge,pocketAge;
    private long pocket=Long.MIN_VALUE;
    private SalmonRunHotspots.Kind leapKind=SalmonRunHotspots.Kind.FALL;
    private boolean leapWin,airborne;
    private int grounded;
    private boolean onRun;
    /** R397. The nest this fish cut, once it has cut one. */
    private BlockPos redd;
    /** Where it is heading this push, and the height of the water there, so it does not re-derive upstream every tick. */
    private BlockPos heading;
    private int headingAge;

    public SalmonRunGoal(AbstractFish fish) {
        this.fish=fish;
        setFlags(EnumSet.of(Goal.Flag.MOVE,Goal.Flag.LOOK));
        // Server only: the client builds this goal in the Salmon constructor too (PlanetSalmonMixin), where the entity id is not assigned
        // yet and Entity.hashCode() throws, which disconnected every client that was sent a salmon (found by RiverLookFixture, RL landing).
        if(!fish.level().isClientSide()) GOALS.put(fish,new java.lang.ref.WeakReference<>(this));
    }

    /** What the fish is doing, for anything that wants to know -- a bear choosing where to fish, a report, a test. */
    public Stage stage() {return stage;}
    public float vigour() {return (float)brain.vigour();}
    public int leaps() {return leaps;}

    // ---------------------------------------------------------------- the gate

    @Override public boolean canUse() {
        var level=fish.level();
        // 1. Cheapest: not a server. One field read.
        if(level.isClientSide()) return false;
        // 2. Is it even in water. A salmon in a bucket or flopping on a bank is not running.
        if(!fish.isInWater()) return false;
        // 2a. R397. A fish that came out of a redd an hour ago is a FRY, and a fry does not run a river: it hangs in
        //     the margin and then drops down it ({@link FryGoal}). One tag read.
        if(FryGoal.isFry(fish)) return false;
        // 3. Only now, and only every few seconds, the model question -- which answers false at once in any world
        //    this mod did not generate, and is what keeps a vanilla salmon vanilla everywhere else (R335).
        if(--recheck<=0) {
            recheck=RECHECK;
            onRun=SalmonRun.onRunReach(level,fish.blockPosition());
        }
        return onRun;
    }
    @Override public boolean canContinueToUse() {return stage!=Stage.SPENT&&canUse();}
    @Override public boolean requiresUpdateEveryTick() {return true;}

    @Override public void start() {
        stage=Stage.HOLD;timer=HOLD_MIN;heading=null;flowAge=0;pocket=Long.MIN_VALUE;
        lastX=fish.getX();lastZ=fish.getZ();lastD=0;
        RUNNING.add(fish);
        fish.getNavigation().stop();
    }
    @Override public void stop() {
        // Handing the fish back to vanilla's own goals exactly as it was: no residue, no lingering wanted position.
        fish.getNavigation().stop();
        fish.setXRot(0);
        heading=null;
        RUNNING.remove(fish);
        GUARDS.remove(fish);   // a fish that stops running guards nothing: no stale claim on its redd
    }

    // ---------------------------------------------------------------- the journey

    @Override public void tick() {
        var level=(ServerLevel)fish.level();
        double dx=fish.getX()-lastX,dz=fish.getZ()-lastZ;
        lastD=flowKnown?dx*upX+dz*upZ:0;
        lastX=fish.getX();lastZ=fish.getZ();
        switch(stage) {
            case HOLD->holding(level);
            case PUSH->pushing(level);
            case LEAP->leaping(level);
            case GRAVEL->onTheGravel(level);
            case GUARD->guardingTheRedd(level);
            case SPENT->{}
        }
    }

    /** Resting in a pool, nose into the current. This is where most of a run's fish are at any moment, and it is why a
     *  pool below a fall looks the way it does. RL-20: it holds STATION (swims exactly as hard as the water pushes, and
     *  brakes any drift), faces upstream (rheotaxis) and now and then porpoises. */
    private void holding(ServerLevel level) {
        brain.vigour(Math.min(VIGOUR,brain.vigour()+REST_GAIN));
        fish.setXRot(0);
        readFlow(level);
        station();
        if(flowKnown) face(upX,upZ);
        fish.setDeltaMovement(fish.getDeltaMovement().multiply(1,.7,1));
        if(fish.getRandom().nextInt(PORPOISE_ODDS)==0&&level.getFluidState(fish.blockPosition().above()).is(FluidTags.WATER)) {
            // A hold fish breaks the surface now and then: a small hop, a splash, and straight back.
            fish.setDeltaMovement(fish.getDeltaMovement().add(0,.34,0));
            level.playSound(null,fish.blockPosition(),SoundEvents.PLAYER_SPLASH,SoundSource.NEUTRAL,.2F,1.6F);
        }
        if(--timer>0) return;
        if(spawningHere(level)) {stage=Stage.GRAVEL;onGravel=0;return;}
        stage=Stage.PUSH;
        heading=null;
    }

    /** RL-20. Reads the river at the fish every 4 ticks: the free stream (the physical speed times the strength rule), the
     *  unit UPSTREAM direction from {@code -u / |u|} when the stream is over .002 (else the old probe heads it), and the lee
     *  of the block directly upstream (RiverLee, at most 6 reads); the pocket search runs every 20 ticks in hard water. */
    private void readFlow(ServerLevel level) {
        if(--flowAge>0) return;
        flowAge=4;
        var at=fish.blockPosition();
        Vec3 u=RiverFlow.velocity(level,at);
        double speed=u==null?0:Math.hypot(u.x,u.z);
        if(!(speed>.002)) {flowKnown=false;flowSpeed=0;cEff=0;lee=0;pocket=Long.MIN_VALUE;return;}
        double dirX=u.x/speed,dirZ=u.z/speed;
        flowKnown=true;upX=-dirX;upZ=-dirZ;
        flowSpeed=speed*RiverFlow.strength(level);
        lee=flowSpeed>=RiverLee.MIN_CURRENT?RiverLee.factor(level,fish.getX(),fish.getY(),fish.getZ(),dirX,dirZ):0;
        cEff=SalmonSwim.effective(flowSpeed,lee);
        if(flowSpeed>SalmonSwim.HARD) {
            pocketAge-=4;
            if(pocketAge<=0) {
                pocketAge=20;
                int ux=Math.abs(upX)>=Math.abs(upZ)?(upX>0?1:-1):0,uz=ux==0?(upZ>0?1:-1):0;
                pocket=RiverLee.pocketNear(level,at,ux,uz,-uz,ux);
            }
        } else pocket=Long.MIN_VALUE;
    }

    /** Thrust by hand, {@code S (1 - f)} along the horizontal unit (hx, hz) with a vertical share {@code vy}. */
    private void swim(double s,double hx,double hz,double vy) {
        double a=SalmonSwim.thrust(s);
        if(a<=0) return;
        var v=fish.getDeltaMovement();
        fish.setDeltaMovement(v.x+hx*a,v.y+vy*a,v.z+hz*a);
        face(hx,hz);
    }

    /** Holding station: as hard as the water pushes back, plus a brake on the drift, never more than a burst, never backwards. */
    private void station() {
        if(!flowKnown) return;
        swim(Math.max(0,Math.min(SalmonSwim.BURST,cEff-SalmonSwim.F/(1-SalmonSwim.F)*lastD)),upX,upZ,0);
    }

    /** The fish's yaw toward a horizontal direction (the same turn the old steering made). */
    private void face(double hx,double hz) {
        if(hx*hx+hz*hz<1e-6) return;
        float yaw=(float)(Mth.atan2(hz,hx)*Mth.RAD_TO_DEG)-90;
        fish.setYRot(Mth.rotLerp(.35F,fish.getYRot(),yaw));fish.yBodyRot=fish.getYRot();
    }

    /** Leaves the pod, if there is one. Vanilla's stopFollowing() dereferences the leader without a check, and vanilla's own
     *  FollowFlockLeaderGoal still holds the fish and calls it again when it stops, so this is the ONLY way this goal drops a
     *  leader: nothing happens when there is none (the guard mixin makes the second call harmless too). */
    static void leavePod(AbstractFish fish) {
        if(fish instanceof AbstractSchoolingFish s&&((SchoolingFishLeaderAccessor)s).realisticWorldgen$leader()!=null) s.stopFollowing();
    }

    /** The fish this one follows (a pod), or null. */
    private AbstractSchoolingFish leader() {
        return fish instanceof AbstractSchoolingFish s&&s.isFollower()?((SchoolingFishLeaderAccessor)s).realisticWorldgen$leader():null;
    }

    /** Whether this is where it stops travelling. R310's answer was the top of a branch and nothing else; R397 adds
     *  the other half of it -- "they cluster on the gravel a salmon would choose" -- so a fish that is already most of
     *  the way up and is standing on gravel a nest can actually be cut in stops there. The second question is behind
     *  the first two, both of which are one array read. */
    private boolean spawningHere(ServerLevel level) {
        var at=fish.blockPosition();
        if(SalmonRun.atGravel(level,at)) return true;
        // The expensive half -- how far up its run this is walks the run list, and the cut test reads blocks -- at most
        // once a second a fish, because a pushing fish asks this every tick and a river holds dozens of them.
        if((fish.tickCount+fish.getId())%MobBehaviour.SEARCH_EVERY!=0) return false;
        return SalmonRun.progress(level,at)>=org.realisticworldgen.fabric.Redds.HEAD_SHARE
                &&org.realisticworldgen.fabric.Redds.canCut(level,at.below());
    }

    /** Working up the channel. RL-20: the heading is the river's own upstream (the flow field), the speed comes from
     *  {@link SalmonSwim.Brain} (cruise, or lee to lee in hard water), the thrust is added by hand so the river's push and
     *  the fish's swimming add up exactly as {@link SalmonSwim} says, and a step or a rock in the way is a leap. Where the
     *  river model has no flow (a lake, a cube world, vanilla water) the old waypoint probe heads the fish. */
    private void pushing(ServerLevel level) {
        if(brain.vigour()<=0) {stage=Stage.HOLD;timer=HOLD_MIN+fish.getRandom().nextInt(HOLD_MAX-HOLD_MIN);return;}
        if(spawningHere(level)) {stage=Stage.GRAVEL;onGravel=0;return;}
        var fall=fallAhead(level);
        if(fall!=null) {beginLeap(level,fall);return;}
        readFlow(level);
        double hx=upX,hz=upZ,vy=0;
        double s;
        var lead=leader();
        if(lead!=null) {
            var lgRef=GOALS.get(lead);
            var lg=lgRef==null?null:lgRef.get();
            double bx=lead.getX()-fish.getX(),bz=lead.getZ()-fish.getZ();
            if(!lead.isAlive()||bx*bx+bz*bz>POD_LOSE*POD_LOSE) leavePod(fish);
            else if(lg!=null&&lg.stage==Stage.HOLD&&lg.running()&&bx*bx+bz*bz<36) {
                // A pod rests together: the leader holds, so does the follower.
                stage=Stage.HOLD;timer=HOLD_MIN+fish.getRandom().nextInt(HOLD_MAX-HOLD_MIN);return;
            }
        }
        if(flowKnown) {
            if(leapAhead(level)) return;
            s=brain.step(flowSpeed,cEff,lee,lastD);
            if(pocket!=Long.MIN_VALUE&&flowSpeed>SalmonSwim.HARD&&brain.gait()==SalmonSwim.Gait.BURST) {
                double px=BlockPos.getX(pocket)+.5-fish.getX(),pz=BlockPos.getZ(pocket)+.5-fish.getZ(),d=Math.hypot(px,pz);
                if(d>.4) {hx=px/d;hz=pz/d;}
                vy=Math.clamp((BlockPos.getY(pocket)+.5-fish.getY())*.5,-.4,.4);
            } else if(lead!=null) {
                // The slot behind its leader: 1.5 to 3 blocks downstream of it, offset sideways by (id % 3 - 1) x 1.2.
                double back=1.5+(fish.getId()&1)*1.5,side=(Math.floorMod(fish.getId(),3)-1)*1.2;
                double sx=lead.getX()-upX*back-upZ*side-fish.getX(),sz=lead.getZ()-upZ*back+upX*side-fish.getZ(),d=Math.hypot(sx,sz);
                if(d>1.5) {hx=sx/d;hz=sz/d;}
            }
            swim(s,hx,hz,vy);
        } else {
            if(heading==null||--headingAge<=0) {heading=upstream(level);headingAge=40;}
            if(heading==null) {stage=Stage.HOLD;timer=HOLD_MIN;return;}
            s=brain.step(0,0,0,0);
            double px=heading.getX()+.5-fish.getX(),py=heading.getY()+.5-fish.getY(),pz=heading.getZ()+.5-fish.getZ();
            double d=Math.hypot(px,pz);
            if(d>.01) swim(s,px/d,pz/d,Math.clamp(py*.5,-.4,.4));
            fish.getLookControl().setLookAt(heading.getX()+.5,heading.getY()+.5,heading.getZ()+.5);
        }
        // A pushing fish noses up into the flow, which is the whole of its "animation" and is vanilla's own model
        // doing it -- R335 forbids a second copy of the mob, and this is what is left: pose, not geometry.
        fish.setXRot(-12);
    }

    public boolean running() {return RUNNING.contains(fish);}

    /** A STEP (water surface one higher within 2 blocks upstream) or a ROCK (a solid block directly upstream with its top
     *  at most 1 above the surface) in the fish's way, checked every 10 ticks while it has the vigour for it; true when it leapt. */
    private boolean leapAhead(ServerLevel level) {
        if((fish.tickCount+fish.getId())%LEAP_CHECK!=0||brain.vigour()<.15) return false;
        int ux=Math.abs(upX)>=Math.abs(upZ)?(upX>0?1:-1):0,uz=ux==0?(upZ>0?1:-1):0;
        var from=fish.blockPosition();
        var c=new BlockPos.MutableBlockPos();
        boolean headRoom=!level.getFluidState(c.set(from.getX(),from.getY()+1,from.getZ())).is(FluidTags.WATER);
        // STEP: our water ends at this block, theirs stands one higher.
        if(headRoom) for(int d=1;d<=2;d++) {
            int x=from.getX()+ux*d,z=from.getZ()+uz*d,y=from.getY();
            if(level.getFluidState(c.set(x,y+1,z)).is(FluidTags.WATER)&&!level.getFluidState(c.set(x,y+2,z)).is(FluidTags.WATER)) {
                leap(level,SalmonRunHotspots.Kind.STEP,ux,uz);return true;
            }
        }
        // ROCK: solid at the fish's level, free above it, water beyond.
        int rx=from.getX()+ux,rz=from.getZ()+uz,y=from.getY();
        if(solid(level,c.set(rx,y,rz))&&!solid(level,c.set(rx,y+1,rz))
                &&(level.getFluidState(c.set(rx+ux,y,rz+uz)).is(FluidTags.WATER)||level.getFluidState(c.set(rx+ux,y+1,rz+uz)).is(FluidTags.WATER))) {
            leap(level,SalmonRunHotspots.Kind.ROCK,ux,uz);return true;
        }
        return false;
    }
    private static boolean solid(ServerLevel level,BlockPos pos) {
        return !level.getBlockState(pos).getCollisionShape(level,pos).isEmpty();
    }

    /** A step or rock leap: thrown up and forward along the unit step (ux, uz); the odds decide HOW HIGH, so a failure comes down short. */
    private void leap(ServerLevel level,SalmonRunHotspots.Kind kind,int ux,int uz) {
        stage=Stage.LEAP;timer=LEAP_TICKS;leaps++;airborne=false;grounded=0;leapKind=kind;
        boolean step=kind==SalmonRunHotspots.Kind.STEP;
        double odds=step?SalmonSwim.stepOdds(brain.vigour()):SalmonSwim.ROCK_ODDS;
        leapWin=fish.getRandom().nextDouble()<odds;
        brain.spend(step?SalmonSwim.STEP_COST:SalmonSwim.ROCK_COST);
        double vy=step?SalmonSwim.STEP_VY:SalmonSwim.ROCK_VY;
        double fwd=step?SalmonSwim.STEP_FORWARD:.16;
        if(!leapWin) {vy*=.7;fwd*=.4;}
        fish.setDeltaMovement(ux*fwd,vy,uz*fwd);
        SalmonRunHotspots.record(level,fish.blockPosition(),kind);
        level.playSound(null,fish.blockPosition(),SoundEvents.PLAYER_SPLASH,SoundSource.NEUTRAL,.3F,1.4F);
    }

    /** The leap itself. The impulse is real -- the fish is thrown, it is not moved -- so it arcs, and so a failure
     *  looks like a failure: it comes down short, hits the sheet and washes back. */
    private void beginLeap(ServerLevel level,BlockPos fall) {
        stage=Stage.LEAP;timer=LEAP_TICKS;leaps++;airborne=false;grounded=0;leapKind=SalmonRunHotspots.Kind.FALL;
        brain.spend(LEAP_COST);
        var toward=Vec3.atCenterOf(fall).subtract(fish.position()).normalize();
        // Up hard and forward a little: a salmon at a fall goes almost vertically.
        fish.setDeltaMovement(toward.x*.28,.72+.14*brain.vigour(),toward.z*.28);
        SalmonRunHotspots.record(level,fish.blockPosition(),SalmonRunHotspots.Kind.FALL);
        level.playSound(null,fish.blockPosition(),SoundEvents.PLAYER_SPLASH_HIGH_SPEED,SoundSource.NEUTRAL,.35F,1.5F);
    }
    private void leaping(ServerLevel level) {
        // Nose up on the way up and down on the way down: the one thing that makes a leaping fish read as a fish.
        fish.setXRot(fish.getDeltaMovement().y>0?-55:40);
        boolean inWater=fish.isInWater();
        if(!inWater) airborne=true;
        --timer;
        // Still rising or in the air: wait. A leap that never cleared the water (4 ticks of it) counts as landed.
        if(inWater&&!airborne&&++grounded<4&&timer>0) return;
        if(!inWater&&timer>0) return;
        // Down again. Whether it made it is decided by where it landed AND by the odds -- a fish that lands in the
        // water above the lip has made it, and the odds are what put it there in the first place.
        if(inWater) {
            boolean higher=SalmonRun.inChannel(level,fish.blockPosition())
                    &&(leapKind==SalmonRunHotspots.Kind.FALL?fish.getRandom().nextFloat()<leapOdds():leapWin);
            stage=Stage.HOLD;
            timer=higher?HOLD_MIN/2:HOLD_MIN+fish.getRandom().nextInt(HOLD_MAX-HOLD_MIN);
            if(!higher) {
                // Washed back. Pushed downstream a little so a failure is visible as a loss of ground rather than as
                // the fish landing where it started. A fish that fails a leap leaves its pod.
                fish.setDeltaMovement(fish.getDeltaMovement().add(0,-.1,0).scale(.5));
                leavePod(fish);
            }
            fish.setXRot(0);
            heading=null;
        } else {
            // Out of water and out of time: it is on rock beside the fall. Back in it goes, hard.
            stage=Stage.HOLD;timer=HOLD_MIN;fish.setXRot(0);
        }
    }
    /** How likely this leap is to get the fish up, from what it has left. R310 asks for MOST of them to fail, and at
     *  one in five for a fresh fish and one in fifty for a spent one, most of them do. */
    private float leapOdds() {return (float)SalmonSwim.fallOdds(brain.vigour()/VIGOUR);}

    /** At the gravel: working the bed, CUTTING THE NEST, and then standing over it.
     *
     *  R397 is the reason this stage stopped being a particle effect. It used to turn a block of gravel over for the
     *  look of it and then let the fish die; now the turning is a real block that stays -- {@link
     *  org.realisticworldgen.fabric.Redds#cut} lays the pit and the mound down the flow -- and until it succeeds the
     *  fish keeps working, because a hen that cannot find gravel does not spawn where she is standing. */
    private void onTheGravel(ServerLevel level) {
        fish.setXRot(20);
        readFlow(level);station();
        fish.setDeltaMovement(fish.getDeltaMovement().multiply(.5,.4,.5));
        if(++onGravel%CUT_EVERY==0) {
            var bed=fish.blockPosition().below();
            // The mark, whether or not a nest comes of it: a fish beating a hollow lifts the bed. HEARD here, as the
            // gravel's own break sound, and SEEN on the client, which is told on this tick (R378, AirActs): the block-
            // break event this used to raise threw sixty-four particles into the inside of a gravel block that was
            // still standing, outside any budget, where nobody could see one of them.
            var gravel=level.getBlockState(bed);
            if(gravel.is(Blocks.GRAVEL)) {
                var sound=gravel.getSounds(level);
                sound.breakSound().ifPresent(event -> level.playSound(null,bed,event.value(),SoundSource.BLOCKS,
                        (sound.volume()+1)/2F,sound.pitch()*.8F));
                org.realisticworldgen.fabric.AirActs.say(fish,org.realisticworldgen.fabric.AirActs.CUT);
            }
            var cut=org.realisticworldgen.fabric.Redds.cut(level,bed);
            if(cut!=null) {
                redd=cut;guard=0;stage=Stage.GUARD;
                GUARDS.put(fish,cut);
                MaterialSounds.get(level,BlockSoundSets.GRAVEL).placeSound().ifPresent(sound->
                        level.playSound(null,bed,sound,SoundSource.NEUTRAL,.5F,1.3F));
                return;
            }
        }
        if(onGravel<GRAVEL_TICKS) return;
        spend(level);
    }

    /** R397. Standing over the finished nest and driving off what comes at it.
     *
     *  A hen holds over her redd until she has nothing left, and that is not sentiment: while she is there the nest is
     *  not robbed ({@link org.realisticworldgen.fabric.Redds#rob} asks {@link org.realisticworldgen.fabric.Redds#guarded}
     *  first), and when she dies it is. So the whole of "the fish that dug it defends it, and something eats the eggs
     *  if it is left unguarded" is this timer and one query, with no new predator anywhere.
     *
     *  What she actually DOES is what a fish can do: she holds station on the mound, and she shoves any other adult
     *  off it, because the thing that most often destroys a redd in a real river is the next hen cutting over it. */
    private void guardingTheRedd(ServerLevel level) {
        if(redd==null) {spend(level);return;}
        fish.setXRot(8);
        double dx=redd.getX()+.5-fish.getX(),dy=redd.getY()+1.4-fish.getY(),dz=redd.getZ()+.5-fish.getZ();
        if(dx*dx+dz*dz>4) {
            SwimControl.steer(fish,redd.getX()+.5,redd.getY()+1.4,redd.getZ()+.5,.9);
        } else {
            // On station: nose into the flow, holding, which is what a fish over a redd looks like from the bank.
            readFlow(level);station();
            fish.setDeltaMovement(fish.getDeltaMovement().multiply(.45,.5,.45).add(0,dy*.02,0));
        }
        if(++guard%20==0) shove(level);
        if(guard<GUARD_TICKS) return;
        spend(level);
    }
    /** Any other adult salmon over the nest is pushed off it. Once a second, over two blocks, and never at a fry --
     *  the fry in that margin are hers. */
    private void shove(ServerLevel level) {
        var box=new net.minecraft.world.phys.AABB(redd).inflate(SHOVE);
        for(var other:level.getEntitiesOfClass(AbstractFish.class,box)) {
            if(other==fish||!other.isAlive()||FryGoal.isFry(other)) continue;
            var away=other.position().subtract(fish.position());
            if(away.lengthSqr()<1e-4) continue;
            away=away.normalize().scale(.22);
            other.setDeltaMovement(other.getDeltaMovement().add(away.x,.04,away.z));
        }
    }

    /** Spent: it has spawned, and it dies. Only ever called for a fish that actually finished the journey, or by
     *  {@link org.realisticworldgen.fabric.SalmonRun} for one of its OWN fish at the end of the window -- never for a
     *  salmon a player bred, bucketed or farmed. */
    public void spend(ServerLevel level) {
        stage=Stage.SPENT;
        // The nest is on its own from here, which is what makes it worth anything to a bear.
        GUARDS.remove(fish);
        // The body goes ON THE BANK, which is where R310 says the run leaves it and where a player finds it a week
        // later; the block drops a raw salmon when broken, so a player gets exactly what a dead salmon would have
        // given, on the gravel instead of bobbing away downstream. Where there is no bank to lay it on the fish dies
        // normally and drops what a salmon drops, so nothing is ever quietly lost.
        if(SalmonRun.litter(level,fish.blockPosition())) fish.discard();
        else fish.kill(level);
    }

    // ---------------------------------------------------------------- reading the river

    /** The block in front of the fish whose river water stands highest: upstream. Eight samples of the model's own
     *  column at nine blocks, every forty ticks, which is the whole cost of navigating a river. */
    private BlockPos upstream(ServerLevel level) {
        var planet=MobSpawns.planet(level);
        if(planet==null) return null;
        var from=fish.blockPosition();
        double best=Double.NEGATIVE_INFINITY;BlockPos found=null;
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4;
            int x=from.getX()+(int)Math.round(Math.cos(a)*LOOK),z=from.getZ()+(int)Math.round(Math.sin(a)*LOOK);
            if(!level.hasChunkAt(x,z)) continue;
            var column=planet.column(x,z);
            if(column.channelDistance()>=SalmonRun.CHANNEL||!Double.isFinite(column.riverWater())) continue;
            if(column.riverWater()<=best) continue;
            int y=(int)Math.floor(Math.min(column.riverWater(),from.getY()+2));
            var candidate=new BlockPos(x,y,z);
            if(!level.getFluidState(candidate).is(FluidTags.WATER)) continue;
            best=column.riverWater();found=candidate;
        }
        return found;
    }

    /** A wall of falling water in front of the fish, or null. The mod's own falls are columns of water standing above
     *  the river's surface, so this asks the blocks rather than the model: a fish leaps at the water it can see. */
    private BlockPos fallAhead(ServerLevel level) {
        var from=fish.blockPosition();
        var cursor=new BlockPos.MutableBlockPos();
        for(int dx=-FALL_LOOK;dx<=FALL_LOOK;dx++) for(int dz=-FALL_LOOK;dz<=FALL_LOOK;dz++) {
            if(dx*dx+dz*dz>FALL_LOOK*FALL_LOOK) continue;
            cursor.set(from.getX()+dx,from.getY()+2,from.getZ()+dz);
            if(!level.getFluidState(cursor).is(FluidTags.WATER)) continue;
            // Water standing two blocks or more above the fish's own level, with more above it: a sheet, not a ripple.
            int height=0;
            for(int up=0;up<FALL_HEIGHT;up++) {
                cursor.set(from.getX()+dx,from.getY()+2+up,from.getZ()+dz);
                if(!level.getFluidState(cursor).is(FluidTags.WATER)) break;
                height++;
            }
            if(height>=2) return new BlockPos(from.getX()+dx,from.getY()+2+height,from.getZ()+dz);
        }
        return null;
    }
}
