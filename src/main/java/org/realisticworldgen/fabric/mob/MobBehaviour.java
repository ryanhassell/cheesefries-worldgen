package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

/** R366. What the shared goals agree about, and the small things every one of them needs.
 *
 *  Two rules bind everything in this package, both from the mob standard at R289's head. Behaviour is STATE-DRIVEN and
 *  CHEAP: a goal gates on the cheapest question it can ask before it asks an expensive one, and it never walks an area
 *  every tick. And behaviour is the ANIMAL'S OWN: these goals are the shapes of behaviour several animals share, not a
 *  list to bolt onto a reskin, and an animal that needs something else writes it and leaves it here for the next one. */
public final class MobBehaviour {
    private MobBehaviour() {}

    /** How often a goal that searches the world may search, in ticks. A goal asks whether anything is near far more
     *  often than it looks at the ground, and the ground is what costs. */
    public static final int SEARCH_EVERY=20;

    /** An animal that shows an alarm the client can draw. The render state reads it; the goals set it. */
    public interface Alarmable {
        void setAlarm(boolean alarmed);
        boolean alarmed();
    }
    /** An animal that stands its ground and displays rather than running when it cannot run. */
    public interface Displays {
        void setDisplaying(boolean displaying);
        boolean displaying();
    }
    /** An animal that pulls itself into armour it is already wearing and stops ({@link WithdrawGoal}). Distinct from
     *  {@link Burrower}, which goes into the ground: this one takes its cover with it. */
    public interface Withdraws {
        void setWithdrawn(boolean withdrawn);
        boolean withdrawn();
    }
    /** An animal that goes into the ground and comes out again. */
    public interface Burrower {
        void setBurrowing(float amount);
        float burrowed();
        /** Whether this is ground the animal will go into: wet sand for a crab, dry soil for a badger. */
        boolean canBurrowInto(BlockState state);
    }
    /** An animal that keeps a place -- a burrow, a cache, a haul-out, a station -- and remembers where it is. */
    public interface Keeps {
        BlockPos kept();
        void keep(BlockPos pos);
    }

    /** CRAYFISH 2.6. An animal a hunter may take whole: a crayfish for an otter or a heron. The hunter's goal asks
     *  {@link #takeableBy} of anything near, weighs the catch by {@link #worth}, and calls {@link #taken} when it has it. */
    public interface Prey {
        /** Alive, in reach of this kind of hunter, and not hidden away where it cannot be taken. */
        boolean takeableBy(net.minecraft.world.entity.PathfinderMob hunter);
        /** How much a meal of it feeds (a fish is .34, a crayfish .20). */
        float worth();
        /** The sound the hunter makes eating it (every 22 ticks on its perch): a crayfish's crunch (2.9). */
        default net.minecraft.sounds.SoundEvent crunchSound() {return net.minecraft.sounds.SoundEvents.GENERIC_EAT.value();}
        /** The item its shell bits are made of, thrown at the hunter's mouth with each crunch; null for none. */
        default net.minecraft.world.item.Item shellBits() {return null;}
        /** It has been caught: by default it is eaten whole and is gone. */
        default void taken(net.minecraft.world.entity.PathfinderMob hunter) {
            if(this instanceof Entity entity) entity.discard();
        }
        /** ABUNDANCE 2.1 A. A hunter has started a chase on it (pushed by the hunter, so it costs no search). Default: nothing. */
        default void hunted(net.minecraft.world.entity.PathfinderMob hunter) {}
        /** ABUNDANCE 2.1 C. At the moment of the take: whether it fights the hunter off (and does so: it may hurt the
         *  hunter and show its claws). Default: never. */
        default boolean resists(net.minecraft.world.entity.PathfinderMob hunter) {return false;}
    }

    /** ABUNDANCE 2.1 C and D. A hunter that is sometimes off a kind of prey (it has just eaten one, or was pinched by one):
     *  {@link ChaseFishGoal} asks it before it picks or keeps a quarry, and tells it when a quarry pinched it. */
    public interface Picky {
        /** Whether it will not hunt this prey just now. Fish are never refused. */
        boolean refuses(Entity prey);
        /** A prey of this kind has just pinched it: stay off that kind for {@code ticks}. Default: nothing. */
        default void shy(Entity prey,int ticks) {}
    }

    /** What a shared goal in this package has an animal DOING, so a model has a state to draw it in.
     *
     *  R334 asks that "every behaviour a requirement names has an animation of its own", and the goals here are the
     *  behaviours several animals share -- so the vocabulary is shared too, rather than each animal inventing its own
     *  enum and each goal being rewritten to set it. A bear and a badger both RAID; a bear and a boar both DIG; a bear
     *  and a marmot both DEN. An animal maps these onto its own poses and ignores the ones it never does.
     *
     *  R301 and R365 add the six a stream's two animals share, and they are the same argument one step on: a beaver
     *  and a porcupine both GNAW, a beaver and an ant both HAUL, a beaver and a swallow both BUILD, an otter and a
     *  penguin both SLIDE, an otter and a heron both CHASE, and a beaver and a squirrel both STORE. */
    public enum Doing {IDLE,RAID,STUNG,FISH,SWIPE,DIG,MARK,BROWSE,DEN,SLEEP,THREAT,SCAVENGE,
        GNAW,HAUL,BUILD,SLIDE,CHASE,STORE,
        // R401, the sugar glider's four. New values go on the END: the value is synced as an ordinal, and an insert
        // in the middle renames every animal's state on every client that has not reloaded.
        CLIMB,GLIDE,GROOM,ALARM,
        // The brown bear's day (RubTreeGoal, GrazeGoal, RestGoal, SniffAirGoal, PlayFightGoal): a back rubbed on a
        // trunk, a meadow cropped, a spell lying up, a stand to scent the air, and two cubs wrestling.
        GRAZE,RUB,REST,SNIFF,PLAY}

    /** An animal the shared goals drive, whose current piece of work the client draws.
     *
     *  The PHASE is the half that is easy to leave out and is the half that matters: a swipe, a tear or a leap has to
     *  land on the client on the same tick it lands on the server, and a client running its own timer for it will be a
     *  frame or two out every single time. So the goal that runs the work says how far through it is, and the animal
     *  syncs that number. See {@link org.realisticworldgen.fabric.Heron#phase()}, which does the same thing by hand. */
    public interface Busy {
        void setDoing(Doing doing);
        Doing doing();
        /** 0 to 1 through the current piece of work. */
        void setDoingPhase(float phase);
    }

    /** An animal that can say, in a word, what it is doing right now -- the behaviour harness's question
     *  ({@code BehaviourSmoke}), for an animal whose synced work does not tell the whole story (a bear lying up in its
     *  day bed and a bear stood still are both IDLE to a model that has no rest state). Null means "ask the work". */
    public interface Activity {String activity();}

    /** Whatever the animal should be frightened of: by default a player who is not a spectator, plus anything that is
     *  hunting it. Passed as a predicate so an animal that fears only a wolf can say so. */
    public static final Predicate<Entity> A_BODY_COMING=entity->
            entity instanceof Player player&&!player.isSpectator()||entity instanceof Mob mob&&mob.getTarget()!=null;

    /** The nearest thing in the box that the predicate accepts, or null. This is the one search every fright goal does,
     *  written once so the box, the filter and the squared distance are the same in all of them. */
    public static Entity nearest(Mob mob,double radius,Predicate<Entity> feared) {
        Entity best=null;double closest=radius*radius;
        for(var entity:mob.level().getEntities(mob,mob.getBoundingBox().inflate(radius),feared::test)) {
            double distance=entity.distanceToSqr(mob);
            if(distance<closest) {closest=distance;best=entity;}
        }
        return best;
    }

    /** R433. THE NEAREST THING A FRIGHT GOAL FEARS, AS THE ANIMAL KNOWS OF IT. For an animal with a {@link Mind}, what
     *  its senses have found -- seen in its field and along a clear line, heard, smelt down the wind, or told of by its
     *  kind -- and nothing it could not know is there ({@link Mind#noticed}); for one without, the box search every fright
     *  goal made before, unchanged, so an animal is given a mind by its own class and by nothing else. */
    public static Entity feared(Mob mob,double radius,Predicate<Entity> feared) {
        var mind=Mind.of(mob);
        return mind!=null?mind.noticed(mob,radius,feared):nearest(mob,radius,feared);
    }

    /** BIRDS-NESTS 2.7 (BN-4). Claim kinds this package's finders use on {@link Spots.Claims}. */
    public static final byte SPOT_WATER=10,SPOT_FORAGE=11;
    /** How many animals may drink at one water cell at once. */
    public static final int WATER_CAPACITY=2;
    /** Score units (blocks) the softmax over the nearest water cells is taken in: a cell a block farther is about .6 as likely. */
    public static final double WATER_TEMP=2.0;
    /** Score units a water cell loses for not being on the shore (all four neighbours water). */
    static final double OPEN_WATER_PENALTY=.75;

    /** The cell an animal drinks at, picked LOOSELY: the top water cell of up to {@link Spots#K_DEFAULT} columns found by a
     *  ring scan from a random start, chosen by softmax over the distance (shore cells slightly preferred), and, when
     *  {@code claims} is given, a cell {@link #WATER_CAPACITY} others do not already hold. Was a first-hit scan: every
     *  animal that thirsted in the same tick at the same place went to the same cell.
     *  <p>Pure over {@link Spots.Env} and {@code isWater}, so it is tested on a fake bank. Null when no water is in reach
     *  (or all of it is held). */
    public static BlockPos waterSpot(Spots.Env env,Predicate<BlockPos> isWater,Spots.Claims claims,java.util.UUID who,BlockPos from,
                                     int radius,int down,int up,net.minecraft.util.RandomSource random,long now) {
        int lo=from.getY()-down,hi=from.getY()+up;
        // The top water cell of its column inside the vertical reach: a deep column is one candidate, at its surface.
        Predicate<BlockPos> top=c->c.getY()>=lo&&c.getY()<=hi&&isWater.test(c)&&(c.getY()>=hi||!isWater.test(c.above()));
        // The four neighbours can cross the scan's loaded boundary. Only known dry land earns the shore bonus.
        Predicate<BlockPos> waterOrUnknown=c->!env.loaded(c)||isWater.test(c);
        java.util.function.ToDoubleFunction<BlockPos> score=c->-Math.sqrt(c.distSqr(from))-(shore(waterOrUnknown,c)?0:OPEN_WATER_PENALTY);
        int dy=Math.max(down,up);
        if(claims==null) {
            var cells=Spots.scan(env,from,radius,dy,random,top,Spots.K_DEFAULT);
            return Spots.pick(random,cells,score,WATER_TEMP);
        }
        return Spots.choose(env,claims,SPOT_WATER,WATER_CAPACITY,who,from,radius,dy,random,top,score,WATER_TEMP,now);
    }

    /** The water cell is on the shore: one of its four sides is not water. */
    static boolean shore(Predicate<BlockPos> isWater,BlockPos c) {
        return !isWater.test(c.north())||!isWater.test(c.south())||!isWater.test(c.east())||!isWater.test(c.west());
    }

    // A full ticket can precede a readable chunk. Never wait for one on the AI thread.
    private static BlockGetter readyColumn(LevelReader level,BlockPos pos) {
        if(!level.hasChunkAt(pos)) return null;
        return level instanceof ServerLevel server
                ?server.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4):level;
    }

    /** Keep ready chunks and misses for one synchronous scan, including checks at different heights.
     *  The usual fourteen-block search plus shore fits in nine chunks. Longer searches still work. */
    private static final class WaterScan implements Spots.Env {
        private final Spots.LevelEnv env;
        private final int cx,cz;
        private final BlockGetter[] chunks=new BlockGetter[9];
        private int checked;

        WaterScan(LevelReader level,BlockPos from) {
            env=new Spots.LevelEnv(level);
            cx=from.getX()>>4;
            cz=from.getZ()>>4;
        }

        private BlockGetter column(BlockPos pos) {
            int dx=(pos.getX()>>4)-cx,dz=(pos.getZ()>>4)-cz;
            if(dx< -1||dx>1||dz< -1||dz>1) return readyColumn(env.level(),pos);
            int i=(dz+1)*3+dx+1;
            if((checked&(1<<i))==0) {
                chunks[i]=readyColumn(env.level(),pos);
                checked|=1<<i;
            }
            return chunks[i];
        }

        @Override public boolean loaded(BlockPos pos) {return column(pos)!=null;}
        @Override public double topY(BlockPos pos) {return env.topY(pos);}
        @Override public boolean openAt(double x,double y,double z) {return env.openAt(x,y,z);}
        boolean water(BlockPos pos) {
            var chunk=column(pos);
            return chunk!=null&&isWater(env.level(),chunk,pos);
        }
    }

    private static boolean isWater(LevelReader level,BlockGetter chunk,BlockPos pos) {
        return (!(level instanceof ServerLevel server)||server.isInValidBounds(pos))
                &&chunk.getFluidState(pos).is(FluidTags.WATER);
    }

    /** A water cell with air over it: where a drinker can be sent, and what a remembered place is re-picked from. */
    public static boolean waterTop(LevelReader level,BlockPos c) {
        var chunk=readyColumn(level,c);
        return chunk!=null&&isWater(level,chunk,c)&&!isWater(level,chunk,c.above());
    }

    /** Water within the given block radius of a position, or null. The old signature, kept for its callers: it now
     *  delegates to the loose finder ({@link #waterSpot}) with no claims, so it is one of the few nearest water cells,
     *  not always THE nearest. A goal that holds a spot uses {@link #nearestWater(Mob,int,int,int)}. */
    public static BlockPos nearestWater(LevelReader level,BlockPos from,int radius,int down,int up) {
        var scan=new WaterScan(level,from);
        return waterSpot(scan,scan::water,null,null,from,radius,down,up,
                net.minecraft.util.RandomSource.create(),0);
    }

    /** A water cell for this animal, claimed in its level (release it with {@code Spots.Claims.of(level).release}). */
    public static BlockPos nearestWater(Mob mob,int radius,int down,int up) {
        var level=mob.level();
        var scan=new WaterScan(level,mob.blockPosition());
        return waterSpot(scan,scan::water,Spots.Claims.of(level),mob.getUUID(),
                mob.blockPosition(),radius,down,up,mob.getRandom(),level.getGameTime());
    }

    /** How long a mob has been unable to get anywhere: a goal that wants to know whether an animal is CORNERED cannot
     *  ask the world, because whether a way out exists is exactly what pathfinding answers. So it asks the navigation,
     *  and this is the question -- it was told to go somewhere, and it is not getting closer. */
    public static boolean stuck(Mob mob,double lastDistance) {
        var navigation=mob.getNavigation();
        return navigation.isDone()||navigation.getPath()!=null&&navigation.getPath().getDistToTarget()>=lastDistance-.05F;
    }

    /** Turns a mob to face something without moving it: what an animal does before it does anything else. */
    public static void faceAway(Mob mob,Entity from) {
        double dx=mob.getX()-from.getX(),dz=mob.getZ()-from.getZ();
        if(dx*dx+dz*dz<1e-4) return;
        float yaw=(float)(Math.atan2(dz,dx)*(180/Math.PI))-90;
        mob.setYRot(yaw);mob.yBodyRot=yaw;mob.yHeadRot=yaw;
    }
    public static void face(Mob mob,Entity at) {
        mob.getLookControl().setLookAt(at,30,30);
        double dx=at.getX()-mob.getX(),dz=at.getZ()-mob.getZ();
        if(dx*dx+dz*dz<1e-4) return;
        float yaw=(float)(Math.atan2(dz,dx)*(180/Math.PI))-90;
        mob.setYRot(yaw);mob.yBodyRot=yaw;
    }

    /** Whether two animals are of a kind, which every herd, ring and follow goal needs and none should spell out. */
    public static boolean sameKind(LivingEntity a,LivingEntity b) {return a.getType()==b.getType();}

    /** The server level a goal is running on. A goal only ever ticks on the server, so this is a cast with a name on
     *  it rather than a check every caller has to write out for the one API that now asks for it. */
    public static net.minecraft.server.level.ServerLevel serverLevel(Mob mob) {
        return (net.minecraft.server.level.ServerLevel)mob.level();
    }
}
