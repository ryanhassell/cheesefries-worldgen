package org.realisticworldgen.fabric.mob;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.gamerules.GameRules;
import org.realisticworldgen.fabric.Redds;
import org.realisticworldgen.fabric.ReddBlock;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.AbstractSchoolingFish;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.RiverFlowField;
import org.realisticworldgen.fabric.RiverLee;
import org.realisticworldgen.fabric.RiverObservation;
import org.realisticworldgen.fabric.SalmonRun;
import org.realisticworldgen.fabric.SalmonRunHotspots;
import org.realisticworldgen.mixin.SchoolingFishLeaderAccessor;
import org.realisticworldgen.planet.RiverFlowSample;

import java.util.EnumSet;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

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
 *  <li>SPENT -- it leaves the nest unguarded and feeds the river bank.</li>
 *  </ul>
 *
 *  <h2>What makes it cheap, and what makes it vanilla elsewhere</h2>
 *  Recheck that an adult is in a mapped run channel every five seconds. The season only
 *  scales the density. Leave bucket and named fish to their owners.
 *
 *  The goal takes {@link Goal.Flag#MOVE} and {@link Goal.Flag#LOOK} while it runs, so vanilla's own swimming and
 *  schooling goals yield to it exactly as they yield to vanilla's panic goal, and get them straight back when the fish
 *  is off the run. Nothing is removed from the salmon: not a drop, not the bucket, not breeding, not the spawn egg. */
public final class SalmonRunGoal extends Goal {
    /** How often the expensive question -- is this river a run river -- may be asked again, in ticks. Five seconds:
     *  a fish does not leave a river between one and the next. */
    public static final int RECHECK=100;
    private static final int FLOW_RETRY=5;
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
    /** Historical timeout kept for callers. A failed cut no longer kills an unspawned fish. */
    @Deprecated
    public static final int GRAVEL_TICKS=1200;
    /** R397. Ticks standing over the finished nest before the fish is spent, how often it tries to cut while it is on
     *  the gravel, and how far it will drive another fish off its own redd.
     *
     *  The guard is not decoration: {@link org.realisticworldgen.fabric.Redds#rob} refuses a nest that has its hen
     *  over it, so this timer is exactly how long a redd is safe from the bears and the herons working the same
     *  river. When it runs out the fish dies and the nest is on its own. */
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
    private int timer,leaps,onGravel,guard;
    private long recheck;
    private long lastSwim=Long.MIN_VALUE;
    private long tryGravelAfter;
    /** RL-20: the river as the fish feels it, read every 4 ticks: the free stream, the unit UPSTREAM direction, the lee. */
    private boolean flowKnown;
    private double flowSpeed,cEff,upX,upZ,lee,lastX,lastZ,lastD;
    private int flowAge,pocketAge;
    private long pocket=Long.MIN_VALUE;
    private static final int SUBMERGED_LIMIT=4;
    private Launch launch;
    private static final net.minecraft.resources.Identifier FALLS=RiverObservation.id("salmon_falls");
    private BlockPos crest;
    private SalmonPoolHop hop;
    private boolean leapWin;
    private int grounded;
    private boolean onRun;
    /** R397. The nest this fish cut, once it has cut one. */
    private BlockPos redd;
    private BlockPos diggingBed;
    private SalmonReddWarning warning;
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
        if(FryGoal.isFry(fish)||fish.fromBucket()||fish.hasCustomName()) return false;
        // 3. Only now, and only every few seconds, the model question -- which answers false at once in any world
        //    this mod did not generate, and is what keeps a vanilla salmon vanilla everywhere else (R335).
        if(fish.tickCount>=recheck) {
            var at=fish.blockPosition();
            // A reloaded adult on a bend can arrive before its flow sample. Read readiness
            // first so a worker publishing during the route check cannot hide a transient miss.
            boolean pending=level instanceof ServerLevel server
                    &&RiverFlowField.preparing(server,at.getX()>>4,at.getZ()>>4);
            onRun=SalmonRun.inRunChannel(level,at);
            recheck=(long)fish.tickCount+(!onRun&&pending?FLOW_RETRY:RECHECK);
        }
        return onRun;
    }
    @Override public boolean canContinueToUse() {
        // Both kinds of airborne movement have a bounded landing. A pool hop stays in HOLD.
        if(hop!=null) return freeToHop();
        return stage!=Stage.SPENT&&((stage==Stage.LEAP&&timer>0)||canUse());
    }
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
        recheck=0;
        diggingBed=null;
        crest=null;
        launch=null;
        hop=null;
        warning=null;
        RUNNING.remove(fish);
        GUARDS.remove(fish);   // a fish that stops running guards nothing: no stale claim on its redd
    }

    // ---------------------------------------------------------------- the journey

    @Override public void tick() {
        var level=(ServerLevel)fish.level();
        lastSwim=level.getGameTime();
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
        if(hop!=null) {porpoise(level);return;}
        brain.vigour(Math.min(VIGOUR,brain.vigour()+REST_GAIN));
        fish.setXRot(0);
        readFlow(level);
        station();
        if(flowKnown) face(upX,upZ);
        fish.setDeltaMovement(fish.getDeltaMovement().multiply(1,.7,1));
        if(restProbeWindow(timer)&&spawningHere(level)) {
            stage=Stage.GRAVEL;onGravel=0;return;
        }
        if(fish.getRandom().nextInt(PORPOISE_ODDS)==0&&fish.isInWater()&&freeToHop()
                &&SalmonPoolHop.window(timer,cEff,fish.getDeltaMovement())) {
            hop=SalmonPoolHop.open(level,fish.getBoundingBox());
            if(hop!=null) {porpoise(level);return;}
        }
        if(--timer>0) return;
        // Never shorten this fish's own recovery. Once it is ready, wait only as
        // long as its leader actually holds. Keep the departure gravel probe live.
        if(waitForPod(podLeader())) {timer=1;return;}
        brain.resumeAfterRest(cEff);
        stage=Stage.PUSH;
        heading=null;
    }

    private boolean freeToHop() {
        return fish.isAlive()&&!fish.fromBucket()&&!fish.hasCustomName()&&!FryGoal.isFry(fish)
                &&!fish.isPassenger()&&!fish.isVehicle()&&!fish.mayBeLeashed()&&fish.hurtTime==0;
    }

    /** Pause the rest counter while airborne, so the staggered gravel checks keep their full windows.
     *  The vanilla water re-entry supplies the splash. A submerged impulse alone is silent. */
    private void porpoise(ServerLevel level) {
        var v=fish.getDeltaMovement();
        var motion=hop.move(fish.getY(),v.y,fish.isInWater(),
                !freeToHop()||fish.horizontalCollision||fish.verticalCollision&&(!fish.onGround()||!fish.isInWater())
                        ||!hop.inPool(fish.position(),level.getGameTime()));
        switch(motion) {
            case RISE -> {
                fish.setXRot(-24);
                fish.setDeltaMovement(v.x*.45,SalmonPoolHop.RISE,v.z*.45);
                return;
            }
            case LIFT -> {
                // A swimmer rising from depth may now have a new roof or an unloaded landing.
                if(SalmonPoolHop.open(level,fish.getBoundingBox())!=null) {
                    fish.setXRot(-45);
                    fish.setDeltaMovement(flowKnown?upX*.03:0,SalmonPoolHop.LIFT,flowKnown?upZ*.03:0);
                    return;
                }
            }
            case ARC -> {
                fish.setXRot((float)Math.clamp(-v.y*150,-45,38));
                return;
            }
            case SETTLE -> {
                double dy=hop.settle(fish.getY());
                fish.setXRot((float)(-110*dy));
                fish.setDeltaMovement(v.x*.55,dy,v.z*.55);
                return;
            }
            case LAND -> fish.setDeltaMovement(v.x,0,v.z);
            case DONE -> {}
        }
        fish.setXRot(0);
        hop=null;
        flowAge=0;
    }

    /** The initial hold starts at HOLD_MIN. Allow one staggered probe before drift
     *  carries the fish off a short gravel bar, and retain the departure check. */
    static boolean restProbeWindow(int remaining) {
        return remaining==1||(remaining<=HOLD_MIN&&remaining>HOLD_MIN-LEAP_CHECK);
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

    /** RL-20. Reuse the existing school and the active goals. A leader that has
     *  left the run, started nesting or gone airborne supplies no steering target. */
    private SalmonRunGoal podLeader() {
        if(!(fish instanceof AbstractSchoolingFish member)||!member.isFollower()) return null;
        var lead=((SchoolingFishLeaderAccessor)member).realisticWorldgen$leader();
        if(lead==null) return null;
        if(lead.level()!=fish.level()||fish.distanceToSqr(lead)>POD_LOSE*POD_LOSE) {
            leavePod(fish);
            return null;
        }
        if(!freeToHop()||lead.isFollower()||!lead.isInWater()||Math.abs(lead.getY()-fish.getY())>2) return null;
        var ref=GOALS.get(lead);
        var goal=ref==null?null:ref.get();
        // A leader in a loaded but non-ticking chunk can still have a running goal.
        if(goal==null||goal.lastSwim<lastSwim-1||goal.lastSwim>lastSwim||!goal.running()
                ||goal.hop!=null||!goal.freeToHop()) return null;
        return goal.stage==Stage.HOLD||goal.stage==Stage.PUSH?goal:null;
    }

    /** A pool rest and a short rest behind a rock are both real stops. A fish
     *  still in the fast tongue must get to its own shelter before it can wait. */
    static boolean podPause(Stage leader,SalmonSwim.Gait gait,SalmonSwim.Gait own,double distance2,double effective) {
        // A follower already resting behind a rock must keep counting down its own lee timer.
        return own!=SalmonSwim.Gait.HOLD&&distance2<36&&effective<=SalmonSwim.HARD
                &&(leader==Stage.HOLD||leader==Stage.PUSH&&gait==SalmonSwim.Gait.HOLD);
    }

    private boolean waitForPod(SalmonRunGoal leader) {
        return leader!=null&&flowKnown
                &&podPause(leader.stage,leader.brain.gait(),brain.gait(),fish.distanceToSqr(leader.fish),cEff);
    }

    /** A headwater cell can contain an entire pool, or end against bare stone. Look for
     *  actual spawning gravel under the fish through the whole eligible water depth. */
    static BlockPos bedBelow(LevelReader level,BlockPos at) {
        if(!level.hasChunkAt(at)) return null;
        var cursor=at.mutable();
        for(int depth=1;depth<=Redds.DEEPEST;depth++) {
            var state=level.getBlockState(cursor);
            // Seagrass is swimmable water over the bed. A waterlogged building block is not.
            if(!SalmonRun.swimWater(state)) return null;
            cursor.move(net.minecraft.core.Direction.DOWN);
            if(Redds.spawningGravel(level.getBlockState(cursor))) return cursor.immutable();
        }
        return null;
    }

    private boolean spawningHere(ServerLevel level) {
        if(fish.tickCount<tryGravelAfter||(fish.tickCount+fish.getId())%LEAP_CHECK!=0
                ||!level.getGameRules().get(GameRules.MOB_GRIEFING)) return false;
        var bed=bedBelow(level,fish.blockPosition());
        if(bed==null||!Redds.canCut(level,bed)) return false;
        // A locally deepened bar may extend below the mapped channel. Never steer
        // the salmon out of its run to reach it, even at the periodic recheck.
        diggingBed=SalmonRun.inChannel(level,bed.above())?bed:null;
        return true;
    }

    /** Working up the channel. RL-20: the heading is the river's own upstream (the flow field), the speed comes from
     *  {@link SalmonSwim.Brain} (cruise, or lee to lee in hard water), the thrust is added by hand so the river's push and
     *  the fish's swimming add up exactly as {@link SalmonSwim} says, and a step or a rock in the way is a leap. Where the
     *  river model has no flow (a lake, a cube world, vanilla water) the old waypoint probe heads the fish. */
    private void pushing(ServerLevel level) {
        if(brain.vigour()<=0) {stage=Stage.HOLD;timer=HOLD_MIN+fish.getRandom().nextInt(HOLD_MAX-HOLD_MIN);return;}
        if(spawningHere(level)) {stage=Stage.GRAVEL;onGravel=0;return;}
        readFlow(level);
        if((fish.tickCount+fish.getId())%LEAP_CHECK==0) {
            var fall=fallAhead(level,fish.blockPosition(),flowKnown?upX:0,flowKnown?upZ:0);
            if(fall!=null) {beginLeap(level,fall);return;}
        }
        double hx=upX,hz=upZ,vy=0;
        double s;
        var guide=podLeader();
        if(waitForPod(guide)) {
            // A social pause used to roll an independent 120..419 tick rest.
            // Hold station now and check for departure on the next tick instead.
            stage=Stage.HOLD;timer=1;fish.setXRot(0);station();return;
        }
        if(flowKnown) {
            if(leapAhead(level)) return;
            s=brain.step(flowSpeed,cEff,lee,lastD);
            if(pocket!=Long.MIN_VALUE&&flowSpeed>SalmonSwim.HARD&&brain.gait()==SalmonSwim.Gait.BURST) {
                double px=BlockPos.getX(pocket)+.5-fish.getX(),pz=BlockPos.getZ(pocket)+.5-fish.getZ(),d=Math.hypot(px,pz);
                if(d>.4) {hx=px/d;hz=pz/d;}
                vy=Math.clamp((BlockPos.getY(pocket)+.5-fish.getY())*.5,-.4,.4);
            } else if(guide!=null&&brain.gait()!=SalmonSwim.Gait.HOLD) {
                var lead=guide.fish;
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

    /** RL-25. A goal starts life in HOLD even on a fish that has never run. Only expose live swims. */
    static SalmonStation.Motion station(Stage stage,boolean running,boolean hopping) {
        if(!running||hopping) return SalmonStation.Motion.NONE;
        return switch(stage) {
            case HOLD -> SalmonStation.Motion.HOLD;
            case PUSH -> SalmonStation.Motion.PUSH;
            default -> SalmonStation.Motion.NONE;
        };
    }

    public static SalmonStation.Motion station(AbstractFish fish) {
        var ref=GOALS.get(fish);
        var goal=ref==null?null:ref.get();
        return goal==null||FryGoal.isFry(fish)?SalmonStation.Motion.NONE:station(goal.stage,goal.running(),goal.hop!=null);
    }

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
            if(level.hasChunkAt(x,z)&&level.getFluidState(c.set(x,y+1,z)).is(FluidTags.WATER)&&!level.getFluidState(c.set(x,y+2,z)).is(FluidTags.WATER)) {
                leap(level,SalmonRunHotspots.Kind.STEP,ux,uz);return true;
            }
        }
        // ROCK: solid at the fish's level, free above it, water beyond.
        int rx=from.getX()+ux,rz=from.getZ()+uz,y=from.getY();
        if(level.hasChunkAt(rx,rz)&&level.hasChunkAt(rx+ux,rz+uz)&&solid(level,c.set(rx,y,rz))&&!solid(level,c.set(rx,y+1,rz))
                &&(level.getFluidState(c.set(rx+ux,y,rz+uz)).is(FluidTags.WATER)||level.getFluidState(c.set(rx+ux,y+1,rz+uz)).is(FluidTags.WATER))) {
            leap(level,SalmonRunHotspots.Kind.ROCK,ux,uz);return true;
        }
        return false;
    }
    private static boolean solid(ServerLevel level,BlockPos pos) {
        return !level.getBlockState(pos).getCollisionShape(level,pos).isEmpty();
    }

    /** An impulse below a roof or inside a sheet of falling water can stay wholly submerged.
     *  Anglers and hunting animals share the first breach, even if the fish later falls short. */
    static final class Launch {
        final SalmonRunHotspots.Kind kind;
        private final Vec3 origin;
        private final java.util.UUID salmon;
        private final long tick;
        private boolean airborne;
        private boolean local=true;

        Launch(SalmonRunHotspots.Kind kind,Vec3 origin,long tick) {
            this(kind,origin,tick,null);
        }

        Launch(SalmonRunHotspots.Kind kind,Vec3 origin,long tick,java.util.UUID salmon) {
            this.salmon=salmon;
            this.kind=kind;
            this.origin=origin;
            this.tick=tick;
        }

        boolean observe(Object river,long now,Vec3 position,boolean inWater,boolean onGround) {
            if(airborne) return true;
            // Leaving the launch pool invalidates this cue even if a later sample is back at the lip.
            local&=origin.distanceToSqr(position)<=SalmonRunHotspots.POOL*SalmonRunHotspots.POOL;
            if(inWater) return false;
            airborne=true;
            // Preserve landing physics even after displacement. Date valid cues at the first breach.
            if(local&&!onGround&&now>tick&&now-tick<=SUBMERGED_LIMIT)
                SalmonRunHotspots.record(river,now,BlockPos.containing(origin),kind,salmon);
            return true;
        }
    }

    private void startLeap(SalmonRunHotspots.Kind kind) {
        stage=Stage.LEAP;timer=LEAP_TICKS;leaps++;grounded=0;
        launch=new Launch(kind,fish.position(),lastSwim,fish.getUUID());
    }

    /** A step or rock leap: thrown up and forward along the unit step (ux, uz); the odds decide HOW HIGH, so a failure comes down short. */
    private void leap(ServerLevel level,SalmonRunHotspots.Kind kind,int ux,int uz) {
        startLeap(kind);
        crest=null;
        boolean step=kind==SalmonRunHotspots.Kind.STEP;
        double odds=step?SalmonSwim.stepOdds(brain.vigour()):SalmonSwim.ROCK_ODDS;
        leapWin=fish.getRandom().nextDouble()<odds;
        brain.spend(step?SalmonSwim.STEP_COST:SalmonSwim.ROCK_COST);
        double vy=step?SalmonSwim.STEP_VY:SalmonSwim.ROCK_VY;
        double fwd=step?SalmonSwim.STEP_FORWARD:.16;
        if(!leapWin) {vy*=.7;fwd*=.4;}
        fish.setDeltaMovement(ux*fwd,vy,uz*fwd);
        level.playSound(null,fish.blockPosition(),SoundEvents.PLAYER_SPLASH,SoundSource.NEUTRAL,.3F,1.4F);
    }

    /** The leap itself. The impulse is real -- the fish is thrown, it is not moved -- so it arcs, and so a failure
     *  looks like a failure: it comes down short, hits the sheet and washes back. */
    private void beginLeap(ServerLevel level,BlockPos fall) {
        startLeap(SalmonRunHotspots.Kind.FALL);
        brain.spend(LEAP_COST);
        crest=fall;
        var toward=Vec3.atCenterOf(fall).subtract(fish.position()).normalize();
        // Up hard and forward a little: a salmon at a fall goes almost vertically.
        fish.setDeltaMovement(toward.x*.28,.72+.14*brain.vigour(),toward.z*.28);
        level.playSound(null,fish.blockPosition(),SoundEvents.PLAYER_SPLASH_HIGH_SPEED,SoundSource.NEUTRAL,.35F,1.5F);
    }
    // fallAhead returns the first air cell over a sheet at least three water cells high.
    // The random rest-duration roll is not evidence that the body crossed the lip.
    static boolean overLip(BlockPos crest,BlockPos body) {
        return crest!=null&&body.getY()>=crest.getY()
                &&body.getX()==crest.getX()&&body.getZ()==crest.getZ();
    }

    private void leaping(ServerLevel level) {
        // Nose up on the way up and down on the way down: the one thing that makes a leaping fish read as a fish.
        fish.setXRot(fish.getDeltaMovement().y>0?-55:40);
        boolean inWater=fish.isInWater();
        boolean airborne=launch.observe(level,lastSwim,fish.position(),inWater,fish.onGround());
        if(!inWater&&overLip(crest,fish.blockPosition())&&level.hasChunkAt(crest)
                &&level.getBlockState(crest).isAir()&&level.getBlockState(crest.below()).is(Blocks.WATER)) {
            crest=null;
            RiverObservation.finish(level,fish,FALLS,RiverObservation.witnesses(level,fish));
        }
        --timer;
        // Still rising or in the air: wait. A leap that never cleared the water (4 ticks of it) counts as landed.
        if(inWater&&!airborne&&++grounded<SUBMERGED_LIMIT&&timer>0) return;
        if(!inWater&&timer>0) return;
        // Down again. Whether it made it is decided by where it landed AND by the odds -- a fish that lands in the
        // water above the lip has made it, and the odds are what put it there in the first place.
        if(inWater) {
            boolean higher=SalmonRun.inChannel(level,fish.blockPosition())
                    &&(launch.kind==SalmonRunHotspots.Kind.FALL?fish.getRandom().nextFloat()<leapOdds():leapWin);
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
        launch=null;
    }
    /** How likely this leap is to get the fish up, from what it has left. R310 asks for MOST of them to fail, and at
     *  one in five for a fresh fish and one in fifty for a spent one, most of them do. */
    private float leapOdds() {return (float)SalmonSwim.fallOdds(brain.vigour()/VIGOUR);}

    // Damping alone holds the salmon high in the pool. Ease down to a fin's
    // clearance above the gravel, leaving the horizontal station stroke alone.
    static double diggingY(BlockPos chosen,BlockPos below,double y,double velocity) {
        double damped=velocity*.4;
        if(chosen==null||!chosen.equals(below)) return damped;
        if(Math.abs(velocity)>SalmonSwim.BURST) return damped;
        double error=chosen.getY()+1.10-y;
        return Math.max(-.085,damped+Math.clamp(error*.18,-.054,.010));
    }

    /** Work the gravel for one cut interval. A displaced fish, failed write or rule
     *  change leaves an unspawned fish free to keep swimming and try the next riffle. */
    private void onTheGravel(ServerLevel level) {
        fish.setXRot(20);
        readFlow(level);station();
        var bed=bedBelow(level,fish.blockPosition());
        var v=fish.getDeltaMovement();
        double y=fish.hurtTime==0&&level.getGameRules().get(GameRules.MOB_GRIEFING)
                ?diggingY(diggingBed,bed,fish.getY(),v.y):v.y*.4;
        fish.setDeltaMovement(v.x*.5,y,v.z*.5);
        if(++onGravel<CUT_EVERY) return;
        diggingBed=null;
        var cut=bed==null?null:Redds.cut(level,bed);
        if(cut==null) {
            tryGravelAfter=(long)fish.tickCount+CUT_EVERY;
            stage=Stage.PUSH;
            return;
        }
        redd=cut;guard=0;stage=Stage.GUARD;
        GUARDS.put(fish,cut);
        org.realisticworldgen.fabric.AirActs.say(fish,org.realisticworldgen.fabric.AirActs.CUT);
        var gravel=Blocks.GRAVEL.defaultBlockState().getSounds(level);
        gravel.breakSound().ifPresent(event -> level.playSound(null,bed,event.value(),SoundSource.BLOCKS,
                (gravel.volume()+1)/2F,gravel.pitch()*.8F));
        MaterialSounds.get(level,BlockSoundSets.GRAVEL).placeSound().ifPresent(sound->
                level.playSound(null,bed,sound,SoundSource.NEUTRAL,.5F,1.3F));
    }

    /** R397. Standing over the finished nest and driving off what comes at it.
     *
     *  A hen holds over her redd until she has nothing left, and that is not sentiment: while she is there the nest is
     *  not robbed ({@link org.realisticworldgen.fabric.Redds#rob} asks {@link org.realisticworldgen.fabric.Redds#guarded}
     *  first), and when she dies it is. So the whole of "the fish that dug it defends it, and something eats the eggs
     *  if it is left unguarded" is this timer and one query, with no new predator anywhere.
     *
     *  She holds station on the mound and turns to drive a nearby rival salmon
     *  off it, because the thing that most often destroys a redd in a real river is the next hen cutting over it. */
    private void guardingTheRedd(ServerLevel level) {
        if(redd==null) {spend(level);return;}
        float yaw=fish.getYRot();
        fish.setXRot(8);
        double dx=redd.getX()+.5-fish.getX(),dy=redd.getY()+1.4-fish.getY(),dz=redd.getZ()+.5-fish.getZ();
        if(dx*dx+dz*dz>4) {
            SwimControl.steer(fish,redd.getX()+.5,redd.getY()+1.4,redd.getZ()+.5,.9);
        } else {
            // On station: nose into the flow, holding, which is what a fish over a redd looks like from the bank.
            readFlow(level);station();
            fish.setDeltaMovement(fish.getDeltaMovement().multiply(.45,.5,.45).add(0,dy*.02,0));
        }
        ++guard;
        if(dx*dx+dz*dz>4) warning=null;
        else if(warning!=null||guard%20==0&&guard+SalmonReddWarning.LAST<GUARD_TICKS)
            defend(level,yaw);
        if(guard<GUARD_TICKS) return;
        spend(level);
    }
    private boolean eligibleRival(Salmon other) {
        return other!=fish&&other.isAlive()&&other.isInWater()&&!other.isNoAi()&&!other.fromBucket()
                &&!other.hasCustomName()&&!other.isPersistenceRequired()&&!FryGoal.isFry(other)
                &&!other.isPassenger()&&!other.isVehicle()&&!other.mayBeLeashed()&&other.hurtTime==0
                &&!GUARDS.containsKey(other)&&SalmonReddWarning.near(fish.position(),other.position())
                &&other.getDeltaMovement().lengthSqr()<.25*.25;
    }

    /** Use the original once-a-second opportunity. The hen has to be here, and a
     * second adult has to be in open water with her when she finishes her dash. */
    private void defend(ServerLevel level,float yaw) {
        if(!freeToHop()||fish.horizontalCollision||!fish.isInWater()||!level.hasChunkAt(redd)
                ||!ReddBlock.holdsEggs(level.getBlockState(redd))) {warning=null;return;}
        long now=level.getGameTime();
        // Never deliver a delayed shove if the warning was interrupted.
        if(warning!=null&&now-warning.start()!=guard%20) {warning=null;return;}
        Salmon rival=null;
        if(warning==null) {
            var box=new net.minecraft.world.phys.AABB(redd).inflate(SHOVE);
            for(var other:level.getEntitiesOfClass(Salmon.class,box,this::eligibleRival))
                if(rival==null||fish.distanceToSqr(other)<fish.distanceToSqr(rival))rival=other;
            if(rival==null)return;
            warning=new SalmonReddWarning(rival.getId(),fish.position(),yaw,now);
        } else if(now-warning.start()<=SalmonReddWarning.DRIVE
                &&level.getEntity(warning.rivalId()) instanceof Salmon other&&eligibleRival(other))rival=other;
        var step=warning.step(level,fish.getBoundingBox(),rival==null?null:rival.getBoundingBox(),yaw,now);
        if(step==null) {warning=null;return;}
        fish.setYRot(step.yaw());
        fish.yBodyRot=step.yaw();
        fish.setYHeadRot(step.yaw());
        fish.setDeltaMovement(step.motion().x,fish.getDeltaMovement().y,step.motion().z);
        if(rival!=null&&step.shove().lengthSqr()>0)rival.setDeltaMovement(rival.getDeltaMovement().add(step.shove()));
        if(now-warning.start()>=SalmonReddWarning.LAST)warning=null;
    }

    /** Release the redd before the normal fish death and loot handling. */
    public void spend(ServerLevel level) {
        if(stage==Stage.SPENT||!fish.isAlive()) return;
        stage=Stage.SPENT;
        warning=null;
        GUARDS.remove(fish);
        SalmonRun.finish(level,fish);
        fish.kill(level);
    }

    // ---------------------------------------------------------------- reading the river

    /** Only at a real corner. Look one cell sideways, then along at most three blocks of bank.
     * A detour must come back around the lip to current flowing toward the blocked lane. */
    static BlockPos aroundLip(BlockPos from,BlockPos heading,Predicate<BlockPos> solid,
            BiPredicate<BlockPos,BlockPos> open, BiPredicate<BlockPos,Direction> current) {
        if(heading==null) return null;
        int dx=heading.getX()-from.getX(),dz=heading.getZ()-from.getZ();
        if((dx==0)==(dz==0)) return null; // no heading or an ambiguous diagonal
        var ahead=Direction.getApproximateNearest(dx,0,dz);
        if(!solid.test(from.relative(ahead))) return null;
        var left=ahead.getCounterClockWise();
        var right=ahead.getClockWise();
        boolean wallLeft=solid.test(from.relative(left)),wallRight=solid.test(from.relative(right));
        if(wallLeft==wallRight) return null;
        var back=wallLeft?left:right;
        var out=from.relative(back.getOpposite());
        if(!open.test(from,out)) return null;
        var along=out;
        for(int i=0;i<3;i++) {
            var next=along.relative(ahead);
            if(!open.test(along,next)) return null;
            along=next;
            var across=along.relative(back);
            if(!open.test(along,across)) continue;
            if(current.test(across,back)) return out;
            var far=across.relative(back);
            if(open.test(across,far)&&current.test(far,back)) return out;
        }
        return null;
    }

    private boolean clearStep(ServerLevel level,BlockPos a,BlockPos b) {
        if(!level.hasChunkAt(b)||!level.getWorldBorder().isWithinBounds(b)
                ||!SalmonRun.swimWater(level.getBlockState(b))||!SalmonRun.inRunChannel(level,b)
                ||level.getFluidState(b).getHeight(level,b)<=Math.max(.5,fish.getY()-b.getY())) return false;
        var box=fish.getBoundingBox();
        if(!a.equals(fish.blockPosition()))
            box=box.move(a.getX()+.5-fish.getX(),0,a.getZ()+.5-fish.getZ());
        var centre=box.getCenter();
        var path=box.expandTowards(b.getX()+.5-centre.x,b.getY()+.5-box.minY,b.getZ()+.5-centre.z);
        return level.getWorldBorder().isWithinBounds(path)
            &&level.hasChunksAt(Mth.floor(path.minX)-1,Mth.floor(path.minZ)-1,Mth.floor(path.maxX)+1,Mth.floor(path.maxZ)+1)
            &&level.noCollision(fish,path);
    }

    static boolean exitCurrent(int y,Direction step,RiverFlowSample flow) {
        return flow!=null&&flow.speed()>.002F&&y<=flow.maxY()&&y>=flow.minY()
            &&step.getStepX()*flow.dirX()+step.getStepZ()*flow.dirZ()<-.5;
    }

    /** Distant sampling remains the default. The local probe only happens during a blocked, currentless
     * heading refresh, never for a fish already swimming against the current. */
    private BlockPos upstream(ServerLevel level) {
        var planet=MobSpawns.planet(level);
        if(planet==null) return null;
        var from=fish.blockPosition();
        if(fish.horizontalCollision&&!flowKnown&&heading!=null&&RiverFlow.velocity(level,from)==null) {
            var exit=aroundLip(from,heading,
                p->level.hasChunkAt(p)&&level.getWorldBorder().isWithinBounds(p)&&level.getBlockState(p).isCollisionShapeFullBlock(level,p),
                (a,b)->clearStep(level,a,b),
                (p,d)->exitCurrent(p.getY(),d,RiverFlow.sample(level,p.getX(),p.getY(),p.getZ())));
            if(exit!=null) return exit;
        }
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
    static BlockPos fallAhead(LevelReader level,BlockPos from,double upstreamX,double upstreamZ) {
        // Looking from the bottom of a deep, flat river used to find a "fall" in every direction.
        if(!level.hasChunkAt(from)||!level.getBlockState(from.above()).isAir()) return null;
        var cursor=new BlockPos.MutableBlockPos();
        for(int dx=-FALL_LOOK;dx<=FALL_LOOK;dx++) for(int dz=-FALL_LOOK;dz<=FALL_LOOK;dz++) {
            if(dx*dx+dz*dz>FALL_LOOK*FALL_LOOK||dx==0&&dz==0
                    ||dx*upstreamX+dz*upstreamZ<0||!level.hasChunkAt(from.getX()+dx,from.getZ()+dz)) continue;
            cursor.set(from.getX()+dx,from.getY()+1,from.getZ()+dz);
            if(!level.getBlockState(cursor).is(Blocks.WATER)) continue;
            // Water standing two blocks or more above the fish's own level, with more above it: a sheet, not a ripple.
            int height=0;
            for(int up=0;up<FALL_HEIGHT;up++) {
                cursor.set(from.getX()+dx,from.getY()+2+up,from.getZ()+dz);
                if(!level.getBlockState(cursor).is(Blocks.WATER)) break;
                height++;
            }
            if(height>=2) return new BlockPos(from.getX()+dx,from.getY()+2+height,from.getZ()+dz);
        }
        return null;
    }
}
