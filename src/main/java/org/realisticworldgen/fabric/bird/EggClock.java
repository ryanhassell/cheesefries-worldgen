package org.realisticworldgen.fabric.bird;

import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** BN-5. THE EGG CLOCK: the nest's own random tick moves a clutch from fresh to cracked to very cracked to hatched.
 *
 *  Why the block and not the bird: a worldgen clutch has no parent, a chunk that unloads takes its birds with it, and
 *  the old clock only ran while a parent sat the eggs (not saved, 0.2 of a day an egg). The vanilla turtle egg is the
 *  model -- HATCH 0..2, crack, crack, hatch -- but with a FLAT chance per random tick instead of vanilla's dawn window:
 *  vanilla's {@code turtle_egg_hatch_chance} is 1.0 only for day ticks 21062-21905, so a player who sleeps every night
 *  (ticks 12542 to 24000 skipped) would almost never pass a roll, and with {@code doDaylightCycle} off the window may
 *  never come. A flat roll counts ticks, not day time, so neither can stall it.
 *
 *  Numbers (random-tick speed 3, so a block is ticked 24000 x 3 / 4096 = 17.6 times a day): three passes (crack, crack,
 *  hatch) at {@link #P_SAT} take 3.1 days with a parent within the nest's box and 5.2 days unattended
 *  ({@link #UNATTENDED}). Everything here is pure over {@link Env} and {@link Site}, so it is tested without a world.
 *
 *  The ONE exception is the emperor penguin's egg carried on the feet ({@link BirdNestBlock.Kind#CARRY}): it is in no
 *  block, keeps the parent-counted path in {@code Penguin}, and this class never touches it. */
public final class EggClock {
    private EggClock() {}

    /** Who counts the time: the nest block's random tick, or the parent that sits (the emperor's carried egg only). */
    public enum Clock {NEST,PARENT}

    /** The chance a random tick passes a stage while a parent is near, and the share of it left when none is. */
    public static final double P_SAT=.055,UNATTENDED=.6,P_LONE=P_SAT*UNATTENDED;
    /** Nestlings fledge on ONE pass at this share of the chance: the mean of the two passes the design names, with no
     *  extra block state to count them. */
    public static final double FLEDGE_SHARE=.5;
    /** A chick starts this many ticks young (1.5 days), like vanilla's breeding ages. */
    public static final int CHICK_AGE=-36000;
    /** How far a hatch counts the chicks and adults of the hatching type, and the most a flock takes in at once. */
    public static final int COUNT_RADIUS=48,FLOCK_CAP=40;
    /** Two chicks of one clutch are at least this far apart. */
    public static final double CHICK_APART=.35;
    /** The highest HATCH value on a nest block: 0 fresh, 1 cracked, 2 very cracked, 3 nestlings. */
    public static final int CRACKED=1,VERY_CRACKED=2,NESTLINGS=3;

    /** What one tick did. */
    public enum Result {NOTHING,CRACKED,HATCHED,FAILED,STUCK,NESTLINGS_BORN,FLEDGED}

    /** The nest as the clock sees it: state in, state out, and where a chick would stand. */
    public interface Site {
        BirdEggs.Species species();
        /** The kind of nest: {@link BirdNestBlock.Kind#CARRY} is the parent's clock and is never touched. */
        BirdNestBlock.Kind kind();
        int eggs();
        int hatch();
        void setHatch(int hatch);
        /** Eggs and stage back to nothing; the bed stays (a failed or finished nest is real). */
        void empty();
        /** A jittered point on or in the nest for chick {@code index}. */
        Vec3 chickSpot(int index,RandomSource random);
        /** How far apart two chicks of this nest are placed: {@link #CHICK_APART} on open nests; a cavity too small to
         *  hold four chicks that far apart (a tree hollow, BN-7) says less. */
        default double apart() {return CHICK_APART;}
    }

    /** The world as the clock sees it. */
    public interface Env {
        /** The chance source: a uniform double in [0,1). A test feeds a fake. */
        double roll();
        /** Whether a parent is within the nest's 3x3x3 box (one small AABB query; only asked on a roll that would fail without it). */
        boolean parentNear();
        /** Whether the species' chick type is registered. */
        boolean typeExists(BirdEggs.Species species);
        /** Chicks and adults of that type within {@link #COUNT_RADIUS}. */
        int countNear(BirdEggs.Species species);
        /** Makes one chick with the given age ({@link #CHICK_AGE}) at the point. False if it could not (the egg fails). */
        boolean spawnChick(BirdEggs.Species species,Vec3 at,int index,int age);
        /** Crack sound (volume .7, pitch from the species), shell chips, game event. */
        void cracked(BirdEggs.Species species,int hatch);
        /** The hatch sound, and one shell burst per egg at the point. */
        void hatchSound(BirdEggs.Species species);
        void shellBurst(BirdEggs.Species species,Vec3 at);
        /** Nestlings leave for the flock: {@code n} birds, to the nearest flock or a new one. */
        void fledge(BirdEggs.Species species,int n);
        RandomSource random();
    }

    /** Whether a roll passes: below {@link #P_LONE} always, below {@link #P_SAT} only with a parent near. */
    public static boolean passes(Env env,double share) {
        double r=env.roll();
        if(r<P_LONE*share) return true;
        return r<P_SAT*share&&env.parentNear();
    }

    /** One random tick of a nest. */
    public static Result tick(Env env,Site site) {
        if(site.kind().clock()==Clock.PARENT) return Result.NOTHING;
        int hatch=site.hatch(),eggs=site.eggs();
        var species=site.species();
        if(hatch==NESTLINGS) {
            if(eggs<=0) {site.empty();return Result.NOTHING;}
            // No fledgling type to fledge into: the nestlings hold in the nest rather than vanish with no bird.
            if(!env.typeExists(species)) return Result.STUCK;
            if(!passes(env,FLEDGE_SHARE)) return Result.NOTHING;
            env.fledge(species,Math.min(eggs,FLOCK_CAP));
            site.empty();
            return Result.FLEDGED;
        }
        if(eggs<=0) return Result.NOTHING;
        if(hatch<VERY_CRACKED) {
            if(!passes(env,1)) return Result.NOTHING;
            site.setHatch(hatch+1);
            env.cracked(species,hatch+1);
            return Result.CRACKED;
        }
        // Very cracked: the hatch itself.
        if(species.young()==BirdEggs.Young.NESTLINGS) {
            if(!passes(env,1)) return Result.NOTHING;
            site.setHatch(NESTLINGS);
            env.hatchSound(species);
            return Result.NESTLINGS_BORN;
        }
        // No chick type registered yet: the clutch waits at very cracked, no hatch and no loss, until the type exists.
        if(!env.typeExists(species)) return Result.STUCK;
        if(!passes(env,1)) return Result.NOTHING;
        env.hatchSound(species);
        int room=Math.max(0,species.localCap()-env.countNear(species));
        int born=0;
        var spots=new ArrayList<Vec3>();
        for(int i=0;i<eggs;i++) {
            var at=spot(site,env.random(),i,spots);
            spots.add(at);
            env.shellBurst(species,at);
            if(born<room&&env.spawnChick(species,at,i,CHICK_AGE)) born++;
        }
        site.empty();
        return born>0?Result.HATCHED:Result.FAILED;
    }

    /** A chick spot at least {@link #CHICK_APART} from the ones already used: re-drawn a few times, then placed on a
     *  small ring round the first so a crowded nest still never stacks two chicks on one point. */
    static Vec3 spot(Site site,RandomSource random,int index,List<Vec3> used) {
        for(int t=0;t<12;t++) {
            var at=site.chickSpot(index,random);
            if(apart(at,used,site.apart())) return at;
        }
        var first=used.isEmpty()?site.chickSpot(index,random):used.getFirst();
        for(int k=0;k<16;k++) {
            double a=(index+k*.37)*2.399963+random.nextDouble()*.4;
            var at=new Vec3(first.x+Math.cos(a)*(site.apart()+.05+.03*k),first.y,first.z+Math.sin(a)*(site.apart()+.05+.03*k));
            if(apart(at,used,site.apart())) return at;
        }
        return first.add(index*(site.apart()+.05),0,0);
    }
    private static boolean apart(Vec3 at,List<Vec3> used,double min) {
        for(var u:used) if(u.distanceTo(at)<min) return false;
        return true;
    }
}
