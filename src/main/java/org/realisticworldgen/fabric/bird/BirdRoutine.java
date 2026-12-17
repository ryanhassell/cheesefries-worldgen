package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.mob.Spots;

import java.util.EnumSet;
import java.util.UUID;

/** BIRDS-NESTS 2.6 (BN-11). THE IDLE ROUTINE: what a bird does when it is doing nothing in particular, which today is a
 *  wander. One low-priority goal, looked at every 20 to 60 ticks (never every tick), that picks an ACT by weighted random
 *  from the species' {@link Routine}, multiplied by the time of day and the weather and by this bird's own taste
 *  ({@link Personality}), never the same act twice running, each act lasting 60 % to 140 % of its base. The pick is pure
 *  ({@link #pick}), so the distribution and the no-repeat rule are tested without a world.
 *
 *  Acts: PREEN, STRETCH, SHAKE, LOOK, HOP (2 to 5 hops to a jittered point within 4), CALL (at most one per 200 ticks),
 *  BATHE (shallow water within 6: twelve random samples, not a scan), DUST (dry dirt or sand within 6, the same
 *  sampling), SUN (wings open), DOZE and PERCH_SWAP (fly to another perch within 12 by {@link Spots#pick}). */
public final class BirdRoutine {
    private BirdRoutine() {}

    public enum Act {
        PREEN(80),STRETCH(40),SHAKE(30),LOOK(60),HOP(50),CALL(30),BATHE(140),DUST(120),SUN(200),DOZE(300),PERCH_SWAP(40);
        /** Ticks the act lasts before the 60 % to 140 % spread and the bird's pace. */
        public final int base;
        Act(int base) {this.base=base;}
        /** The saved byte: 0 is no act. */
        public byte code() {return (byte)(ordinal()+1);}
        public static Act of(byte code) {return code<=0||code>values().length?null:values()[code-1];}
    }

    /** The relative weight of each act for one species. Zero never happens. */
    public record Routine(double preen,double stretch,double shake,double look,double hop,double call,double bathe,double dust,
                          double sun,double doze,double perchSwap) {
        /** A small perching bird: busy, calling, bathing and dusting where it can. */
        public static final Routine GENERIC=new Routine(3,1.5,1,3,3,1.5,1,1,1.2,1.5,1);
        public double weight(Act act) {
            return switch(act) {
                case PREEN->preen;case STRETCH->stretch;case SHAKE->shake;case LOOK->look;case HOP->hop;case CALL->call;
                case BATHE->bathe;case DUST->dust;case SUN->sun;case DOZE->doze;case PERCH_SWAP->perchSwap;
            };
        }
    }

    /** What the bird is in: the hour, the weather and what is near enough for an act that needs a place. */
    public record Context(long dayTime,boolean raining,boolean justRained,boolean water,boolean dust,boolean perch,int sinceCall) {}

    /** Per-bird character from the UUID (no save): {@code pace} scales speeds and act lengths, {@code bold} the flush
     *  distance, {@code band} the preferred perch height (0 low to 1 high), {@code side} the preferred side of the
     *  territory (-1 to 1); {@code taste} gives each act its own factor, so two birds beside each other never run the same
     *  day. */
    public record Personality(double pace,double bold,double band,double side,long seed) {
        public static final Personality NEUTRAL=new Personality(1,1,.5,0,0);
        public static Personality of(UUID id) {
            long h=mix(id.getMostSignificantBits()*31+id.getLeastSignificantBits());
            double a=((h&0xFFFF)/65535.0),b=(((h>>>16)&0xFFFF)/65535.0),c=(((h>>>32)&0xFFFF)/65535.0),d=(((h>>>48)&0xFFFF)/65535.0);
            return new Personality(.8+.4*a,.7+.6*b,c,d*2-1,h);
        }
        /** This bird's liking for an act, .7 to 1.3. */
        public double taste(Act act) {
            long h=mix(seed+act.ordinal()*0x9E3779B97F4A7C15L);
            return .7+.6*((h&0xFFFF)/65535.0);
        }
    }

    static long mix(long x) {
        x^=x>>>30;x*=0xBF58476D1CE4E5B9L;x^=x>>>27;x*=0x94D049BB133111EBL;x^=x>>>31;
        return x;
    }

    /** CALL at most once per this many ticks. */
    public static final int CALL_EVERY=200;

    /** Hour of day, as a fraction of a day (0 sunrise-ish): dawn and dusk calling, noon dozing, night roosting, sun-bathing
     *  on clear mornings, shaking after rain. */
    public static double factor(Act act,Context ctx) {
        long t=Math.floorMod(ctx.dayTime(),24000L);
        boolean dawn=t>=22500||t<1800,dusk=t>=11300&&t<13300,noon=t>=5000&&t<8500,night=t>=13300&&t<22500,morning=t<4500||t>=22500;
        double f=1;
        switch(act) {
            case CALL->{if(dawn||dusk) f=2.6;else if(night) f=.15;else if(noon) f=.6;}
            case DOZE->{if(night) f=5;else if(noon) f=2.5;else if(dawn) f=.3;}
            case SUN->{f=morning&&!ctx.raining()&&!ctx.justRained()?2.4:night?0:ctx.raining()?0:.8;}
            case SHAKE->{if(ctx.justRained()) f=4;else if(ctx.raining()) f=1.6;}
            case PREEN->{if(ctx.justRained()) f=2;else if(night) f=.5;}
            case HOP,PERCH_SWAP,BATHE,DUST->{if(night) f=.1;else if(ctx.raining()) f=.4;}
            default->{}
        }
        return f;
    }

    /** The weight of an act in a context for one bird; zero when the act is impossible here (no water, no dust, no perch) or
     *  was the last one or a call too soon after the last. */
    public static double weight(Routine routine,Personality me,Context ctx,Act act,Act last) {
        if(act==last) return 0;
        if(act==Act.BATHE&&!ctx.water()) return 0;
        if(act==Act.DUST&&!ctx.dust()) return 0;
        if(act==Act.PERCH_SWAP&&!ctx.perch()) return 0;
        if(act==Act.CALL&&ctx.sinceCall()<CALL_EVERY) return 0;
        return routine.weight(act)*factor(act,ctx)*me.taste(act);
    }

    /** The next act: weighted random, never {@code last}. LOOK when nothing else has weight. */
    public static Act pick(RandomSource random,Routine routine,Personality me,Context ctx,Act last) {
        Act[] all=Act.values();
        double total=0;
        double[] w=new double[all.length];
        for(int i=0;i<all.length;i++) {w[i]=weight(routine,me,ctx,all[i],last);total+=w[i];}
        if(total<=0) return last==Act.LOOK?Act.PREEN:Act.LOOK;
        double roll=random.nextDouble()*total;
        for(int i=0;i<all.length;i++) {roll-=w[i];if(w[i]>0&&roll<=0) return all[i];}
        for(int i=all.length-1;i>=0;i--) if(w[i]>0) return all[i];
        return Act.LOOK;
    }

    /** How long an act lasts: its base times a random 60 % to 140 % times the bird's pace (a quick bird finishes sooner). */
    public static int length(RandomSource random,Act act,Personality me) {
        double spread=.6+random.nextDouble()*.8;
        return Math.max(4,(int)Math.round(act.base*spread/me.pace()));
    }
    /** Ticks between two looks at the routine, 20 to 60. */
    public static int interval(RandomSource random) {return 20+random.nextInt(41);}

    // ---------------------------------------------------------------- the goal

    /** The goal. It holds no state a save needs: the act and its ticks live on the entity through {@link
     *  BirdBehaviour.Nester#act} so the model can read them. */
    public static final class RoutineGoal extends Goal {
        private final PathfinderMob bird;
        private final BirdBehaviour.Nester host;
        private final Routine routine;
        private int wait,hopsLeft,sinceCall=CALL_EVERY,rainAgo=100000;
        private boolean wasRaining;
        private Act last,current;
        private Spots.Approach walk;
        private BlockPos swapTo;

        /** BN-12: whether the bird's own state lets it idle now (a bird driven by its own state machine gates the routine). */
        private final java.util.function.BooleanSupplier allowed;

        public RoutineGoal(PathfinderMob bird,BirdBehaviour.Nester host) {this(bird,host,()->true);}
        public RoutineGoal(PathfinderMob bird,BirdBehaviour.Nester host,java.util.function.BooleanSupplier allowed) {
            this.allowed=allowed;
            this.bird=bird;this.host=host;this.routine=host.kind().routine();
            setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK));
            wait=interval(bird.getRandom());
        }

        private boolean idle() {
            if(bird instanceof AgeableMob baby&&baby.isBaby()) return false;
            if(host.sitting()||host.flight().flying()) return false;
            return allowed.getAsBoolean();
        }
        @Override public boolean canUse() {
            if(--wait>0) return false;
            wait=interval(bird.getRandom());
            return idle()&&(bird.onGround()||bird.isInWater());
        }
        @Override public boolean canContinueToUse() {return host.actTicks()>0&&allowed.getAsBoolean()&&!host.sitting()&&!host.flight().flying()&&current!=null;}
        @Override public boolean requiresUpdateEveryTick() {return true;}

        private static boolean shallow(net.minecraft.world.level.LevelReader level,BlockPos pos) {
            return level.getFluidState(pos).is(FluidTags.WATER)&&level.getBlockState(pos.above()).isAir();
        }
        private static boolean dry(net.minecraft.world.level.LevelReader level,BlockPos pos) {
            var s=level.getBlockState(pos);
            return (s.is(BlockTags.DIRT)||s.is(BlockTags.SAND))&&level.getBlockState(pos.above()).isAir();
        }

        @Override public void start() {
            var level=bird.level();
            var random=bird.getRandom();
            if(level.isRaining()) {wasRaining=true;rainAgo=0;} else {if(wasRaining) wasRaining=false;rainAgo+=wait;}
            var area=new Spots.Area(bird.position(),6);
            var water=area.sample(random,2,12,p->shallow(level,p));
            var dust=area.sample(random,2,12,p->dry(level,p));
            var perches=new Spots.Area(bird.position(),12).sample(random,4,10,p->level.getBlockState(p).isSolid()&&level.getBlockState(p.above()).isAir());
            var me=host.personality();
            var ctx=new Context(bird.level().getDefaultClockTime(),level.isRaining(),rainAgo<1200,!water.isEmpty(),!dust.isEmpty(),!perches.isEmpty(),sinceCall);
            var act=pick(random,routine,me,ctx,last);
            current=act;last=act;
            int ticks=length(random,act,me);
            host.setAct(act.code(),ticks);
            walk=null;swapTo=null;hopsLeft=0;
            var env=new Spots.LevelEnv(level);
            switch(act) {
                case BATHE->walk=Spots.approach(bird,Spots.jitter(env,water.get(random.nextInt(water.size())),random,.3),.9*me.pace());
                case DUST->walk=Spots.approach(bird,Spots.jitter(env,dust.get(random.nextInt(dust.size())),random,.3),.9*me.pace());
                case HOP->{hopsLeft=2+random.nextInt(4);nextHop(env,random,me);}
                case PERCH_SWAP->{
                    var claims=Spots.Claims.of(level);
                    swapTo=Spots.pick(random,perches,p->-Math.abs(p.getY()-(bird.getY()+1+me.band()*4)),1.5,p->claims.free(p,PERCH,bird.getUUID(),PERCH_CAPACITY,level.getGameTime()));
                    if(swapTo!=null) {
                        claims.claim(swapTo,PERCH,bird.getUUID(),PERCH_CAPACITY,level.getGameTime());
                        host.flight().flyTo(swapTo.above(),Spots.jitter(env,swapTo,random,.35));
                    } else host.setAct((byte)0,0);
                }
                case CALL->{sinceCall=0;var snd=host.callSound();if(snd!=null) bird.playSound(snd,.8F,.95F+random.nextFloat()*.2F+(float)(me.pace()-1)*.3F);}
                default->bird.getNavigation().stop();
            }
        }
        /** Perch cell claims: kind byte and capacity for a branch block or a fence post. */
        public static final byte PERCH=(byte)'P';
        public static final int PERCH_CAPACITY=1;
        /** BN-11 fix. This goal stops on the first tick of a swap flight ({@code flying()} is true from CLIMB on), so stop()
         *  must NOT release the perch then: the claim ends by its {@link Spots#CLAIM_TTL} (or the landing), and the perch stays
         *  CLAIMED for the whole flight so two birds are not sent to one capacity-1 perch. It is released only when the swap
         *  is abandoned, i.e. no flight is under way. */
        public static boolean releasesPerchOnStop(boolean flightUnderway) {return !flightUnderway;}

        private void nextHop(Spots.Env env,RandomSource random,Personality me) {
            var spot=Spots.pick(random,Spots.scan(env,bird.blockPosition(),4,2,random,p->env.openAt(p.getX()+.5,p.getY()+1.05,p.getZ()+.5)&&!bird.level().getBlockState(p).isAir(),6),p->0,1);
            if(spot==null) {walk=null;return;}
            walk=Spots.approach(bird,Spots.jitter(env,spot.above(),random,.4),.8*me.pace());
        }
        @Override public void tick() {
            host.setAct(host.act(),host.actTicks()-1);
            sinceCall++;
            if(walk!=null) {
                var state=walk.tick();
                if(state!=Spots.State.MOVING) {
                    walk=null;
                    if(current==Act.HOP&&--hopsLeft>0) nextHop(new Spots.LevelEnv(bird.level()),bird.getRandom(),host.personality());
                }
            }
        }
        @Override public void stop() {
            host.setAct((byte)0,0);
            if(swapTo!=null&&releasesPerchOnStop(host.flight().flying())) Spots.Claims.of(bird.level()).release(swapTo,PERCH,bird.getUUID());
            swapTo=null;
            walk=null;current=null;
            bird.getNavigation().stop();
        }
    }
}
