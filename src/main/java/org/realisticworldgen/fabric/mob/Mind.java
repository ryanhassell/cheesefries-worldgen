package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.function.Predicate;

/** R433. WHAT AN ANIMAL KNOWS, WANTS AND FEARS: one small object per animal that every shared goal reads.
 *
 *  Reported from play: "all mob behavior must be redone too, make them smarter." The behaviour harness
 *  ({@code MindSmoke}) measured why the animals looked dumb, and it was three things everywhere:
 *  <ol>
 *  <li>THEY KNEW NOTHING. Each goal re-asked the world its own question -- a box round the animal, every so often --
 *      so a reindeer that had just seen a wolf forgot it the moment the wolf stepped behind a rock, and no animal ever
 *      heard another's alarm.</li>
 *  <li>THEY WANTED NOTHING. A goal ran because it could, until it timed out: nothing ever made an animal go and drink,
 *      and nothing made a hungry animal eat before a sated one.</li>
 *  <li>THEIR GOALS FOUGHT. Two goals of neighbouring priority that both "could" handed the animal back and forth every
 *      few ticks -- measured, a reindeer's herd goals started and stopped several hundred times a minute, which is an
 *      animal twitching on the spot.</li>
 *  </ol>
 *  So a mind holds, per animal:
 *  <ul>
 *  <li>its SENSES' last word ({@link Senses}): the thing it fears most right now, how it knows, and how afraid it is --
 *      fear rises as a threat comes in and falls away slowly after it has gone, and one animal's alarm is heard by its
 *      own kind round it;</li>
 *  <li>its NEEDS -- hunger, thirst, rest, safety and company -- rising with time and with the hours it keeps, and
 *      WEIGHED against each other ({@link #need}), with the one it is already seeing to kept a little ahead, so it
 *      finishes a drink before it wanders off to eat;</li>
 *  <li>its MEMORY: where it last ate, drank and sheltered, where it last met a predator and what it was, and which
 *      players hurt it or fed it ({@link FaceMemory}).</li>
 *  </ul>
 *  A species states what it is in a {@link Profile}; the mind is ticked by {@link Thinking}, a goal that holds no flags
 *  and so never takes the animal away from anything. Cheap: the senses are asked every {@link #SENSE_EVERY} ticks and
 *  staggered by the animal's id, one box query then.
 */
public final class Mind {
    /** An animal with a mind. */
    public interface Holder {Mind mind();}
    public static Mind of(Entity entity) {return entity instanceof Holder holder?holder.mind():null;}

    static final boolean TRACE=System.getProperty("realistic_worldgen.smoke.trace","").contains("mind");
    /** How far off another animal is looked for: a predator is noticed nearer than a person is, and this is the box
     *  query every mind makes, so it is the cost of a mind. */
    static final double MOB_RANGE=24;
    /** How often the senses are asked, in ticks. */
    public static final int SENSE_EVERY=10;
    /** MORE FAUNA (G0 1.4). Whether this animal's senses are asked at this tick: once in every {@code every} ticks, each animal
     *  on its own phase (its id), so a crowd does not all look on the same tick. A figure under 1 reads as the default. */
    public static boolean senseDue(int id,long now,int every) {
        if(every<1) every=SENSE_EVERY;
        return Math.floorMod(id+now,(long)every)==0;
    }
    /** MORE FAUNA (G0 1.1, RUN4 G6). Whether a {@link Concealed} animal is no threat from this far off: it is lying hidden and
     *  the other stands farther than {@code seenWithin} blocks from it ({@code distSqr} is the squared distance). */
    public static boolean hiddenFrom(boolean concealed,double seenWithin,double distSqr) {
        return concealed&&distSqr>seenWithin*seenWithin;
    }
    /** A day, in ticks, for the needs' rates. */
    static final double DAY=24000;

    /** What a species does about a threat it has noticed. */
    public enum Style {
        /** Watches, then runs: a reindeer, an ibex, an otter. */ FLEE,
        /** Goes still and hopes, then bolts when it is found: a squirrel, a crab. */ FREEZE,
        /** Closes up with its own kind first, then runs as one: a herd. */ BUNCH,
        /** Stands and faces it: a musk ox's ring, a walrus bull, a bear. */ STAND,
        /** Goes into its armour or its hole: a hermit crab, a pangolin, a crab in wet sand. */ HIDE,
        /** Does not care. */ IGNORE}
    /** The hours a species keeps: it rests in the others. */
    public enum Hours {DAY,NIGHT,TWILIGHT,ANY}
    /** What it needs most. */
    public enum Need {SAFETY,THIRST,HUNGER,REST,COMPANY,NONE}

    /** A species' mind, stated once: how it perceives, how near it lets a player come, what it does about a threat,
     *  what else it fears, how often a day it needs to eat, drink and rest, when it is awake, how close it keeps its own
     *  kind, and how far it will drop. */
    public static final class Profile {
        final Senses.Perception senses;
        double wary=20,flight=10;
        Style style=Style.FLEE;
        Predicate<Entity> predators=e->false;
        double meals=3,drinks=4,sleeps=1;
        Hours hours=Hours.DAY;
        double company;
        boolean drinks_=true;
        /** How often, in ticks, the senses are asked: {@link #SENSE_EVERY}, or 20 for every MORE FAUNA profile. */
        int senseEvery=SENSE_EVERY;
        /** How far it drops and walks away, in blocks; -1 for the game's own figure. */
        int falls=-1;
        /** Whether it raises the alarm to its own kind: null for "if it keeps company" -- a herd, a flock, a school. */
        Boolean alarms;
        public Profile(Senses.Perception senses) {this.senses=senses;}
        /** It takes no harm from a fall this deep: an ibex on a crag, a squirrel out of a tree. */
        public Profile falls(int blocks) {this.falls=blocks;return this;}
        /** Whether one that has seen something tells its own kind round it: a squirrel's chatter does, though it
         *  keeps no company; a crab's scuttle does not, though crabs crowd. */
        public Profile alarms(boolean alarms) {this.alarms=alarms;return this;}
        public boolean alarming() {return alarms!=null?alarms:company>0;}
        public Profile wary(double wary,double flight) {this.wary=wary;this.flight=flight;return this;}
        public Profile style(Style style) {this.style=style;return this;}
        public Profile fears(Predicate<Entity> predators) {this.predators=predators;return this;}
        public Profile needs(double meals,double drinks,double sleeps) {this.meals=meals;this.drinks=drinks;this.sleeps=sleeps;drinks_=drinks>0;return this;}
        public Profile hours(Hours hours) {this.hours=hours;return this;}
        /** MORE FAUNA (G0 1.4): ask the senses once in this many ticks (every MF profile sets 20; older profiles keep 10). */
        public Profile senseEvery(int ticks) {this.senseEvery=Math.max(1,ticks);return this;}
        public int senseEvery() {return senseEvery;}
        public Profile herd(double company) {this.company=company;return this;}
        public Senses.Perception senses() {return senses;}
        public double flight() {return flight;}
        public double wary() {return wary;}
        public Style style() {return style;}
        public double company() {return company;}
        public boolean drinks() {return drinks_;}
    }

    public final Profile profile;
    /** 0 to 1 each. */
    float hunger,thirst,fatigue,fear,lonely;
    /** The thing it fears most now, where it was last known to be, and how it knew. */
    Entity threat;
    Vec3 threatAt;
    Senses.Sense how=Senses.Sense.NONE;
    long threatNoticed;
    /** Remembered places. */
    BlockPos food,water,shelter,danger;
    /** BIRDS-NESTS 2.7 (BN-4). What it remembers of where it drank and where it fed is a PLACE (a centre and a radius), not
     *  a block: each visit re-picks a cell inside it, so animals that share a spring do not all return to one cell. */
    Spots.Area waterArea,foodArea;
    /** How wide the remembered place is, in blocks. */
    public static final double MEMORY_RADIUS=3;
    long dangerSeen;
    String dangerKind;
    public final FaceMemory faces;
    /** Whether the faces are this mind's own to save, or an animal's that saves them itself (a corvid's). */
    private final boolean ownFaces;
    Need need=Need.NONE;
    double[] wind;long windRead=-1000;
    int alarmCool,lastHurtStamp;
    /** Whether the animal is resting now: a resting animal tires no more and recovers. */
    boolean resting;
    /** Habituation: the thing it has been watching, the nearest that thing has come, and how long it has kept away. */
    Entity calmOf;double calmClosest;int calm;
    /** When it last ate and drank (game time, or -1): what a harness reads to tell a meal taken from a goal started. */
    long ateAt=-1,drankAt=-1,now,toldAt=-1000;
    /** SAFETY: whether it is running out of air where it could swim up, and how far it could fall and walk away. */
    boolean drowning;
    /** VOLCANOES-V2 2.16: short of air in volcanic gas (under {@link org.realisticworldgen.fabric.VolcanicGasMobs#ESCAPE_AIR} of the
     *  bar), so up and out to clean air: what {@link Safety.Choke} answers. */
    boolean choking;

    public Mind(Profile profile,net.minecraft.util.RandomSource random) {this(profile,random,null);}
    /** A mind that remembers faces in a memory the animal already keeps -- a corvid's, which its scolding and its
     *  friendships read -- so a friend it was fed by is let close and the one it scolds is not fled. */
    public Mind(Profile profile,net.minecraft.util.RandomSource random,FaceMemory faces) {
        this.profile=profile;
        this.faces=faces!=null?faces:new FaceMemory();
        this.ownFaces=faces==null;
        // A new animal comes into the world part way through its day: some hungry, some thirsty, some tired.
        hunger=.15F+random.nextFloat()*.6F;thirst=profile.drinks_?.15F+random.nextFloat()*.6F:0;
        fatigue=profile.sleeps>0?random.nextFloat()*.5F:0;
    }

    // ---------------------------------------------------------------- what the goals ask

    public Need need() {return need;}
    public boolean wants(Need wanted) {return need==wanted;}
    public float fear() {return fear;}
    public float hunger() {return hunger;}
    public float thirst() {return thirst;}
    public float fatigue() {return fatigue;}
    public Entity threat() {return threat!=null&&threat.isAlive()?threat:null;}
    public Vec3 threatAt() {return threatAt;}
    public Senses.Sense how() {return how;}
    public BlockPos food() {return food;}
    public BlockPos water() {return water;}
    public Spots.Area waterArea() {return waterArea;}
    public Spots.Area foodArea() {return foodArea;}
    public BlockPos shelter() {return shelter;}
    public BlockPos danger() {return danger;}
    public long ateAt() {return ateAt;}
    /** Whether its own kind raised the alarm to it within so many ticks: what sends a flock up as one. */
    public boolean toldWithin(long ticks) {return now-toldAt<=ticks;}
    public long drankAt() {return drankAt;}
    /** Whether it is short of air under water it could leave: what {@link NeedGoals.Surface} answers, and what an animal
     *  with its own AI must answer before anything else. */
    public boolean drowning() {return drowning;}
    /** Whether it is short of air in volcanic gas it can walk out of: what {@link Safety.Choke} answers. */
    public boolean choking() {return choking;}
    /** THE ONE QUESTION EVERY FRIGHT GOAL ASKS, answered from what this animal has actually noticed: the threat its
     *  senses found (or its kind told it of), if the goal fears that kind of thing and it is within the goal's own
     *  distance -- scaled, as the flight distance is, for a predator, a player it holds a grudge against or one that has
     *  fed it. Where {@link MobBehaviour#nearest} finds a player through a wall, behind the animal's back and downwind,
     *  this finds only what the animal could know is there. */
    public Entity noticed(Mob mob,double radius,Predicate<Entity> feared) {
        var t=threat();
        if(t==null||!feared.test(t)) return null;
        double reach=radius*flightFrom(mob,t)/Math.max(1e-3,profile.flight);
        return t.distanceTo(mob)<=reach?t:null;
    }
    /** How near the threat may come before it runs: its own flight distance, farther for a predator, farther again for
     *  a player it holds a grudge against, and a small fraction of it for one that has fed it. */
    public double flightFrom(Mob mob,Entity from) {
        double d=profile.flight;
        if(from!=null&&profile.predators.test(from)) d*=1.7;
        if(from instanceof Player player) {
            long now=mob.level().getGameTime();
            if(faces.grudgeAgainst(player.getUUID(),now)) d*=1.7;
            else if(faces.friendOf(player.getUUID(),now)) d*=.25;
        }
        return d;
    }
    /** The threat's distance, or infinity. */
    public double threatDistance(Mob mob) {
        if(threat()!=null) return threat.distanceTo(mob);
        return threatAt==null?Double.MAX_VALUE:threatAt.distanceTo(mob.position());
    }

    // ---------------------------------------------------------------- what the goals tell it

    public void ate(BlockPos where) {hunger=Math.max(0,hunger-.85F);ateAt=now;if(where!=null) {food=where.immutable();foodArea=remember(foodArea,where);}}
    /** A small meal -- a fish, a grub, a mouthful of grass -- worth a share of a full one. */
    public void ate(BlockPos where,float share) {hunger=Math.max(0,hunger-.85F*share);ateAt=now;if(where!=null) {food=where.immutable();foodArea=remember(foodArea,where);}}
    public void drank(BlockPos where) {thirst=0;drankAt=now;if(where!=null) {water=where.immutable();waterArea=remember(waterArea,where);}}
    /** The place a visit belongs to: the one it already keeps if the cell is inside it (so the place does not wander along
     *  a bank one drink at a time), else a new one round the cell. */
    private static Spots.Area remember(Spots.Area kept,BlockPos where) {
        var centre=new Vec3(where.getX()+.5,where.getY()+.5,where.getZ()+.5);
        return kept!=null&&kept.contains(centre)?kept:new Spots.Area(centre,MEMORY_RADIUS);
    }
    public void rest(boolean now) {resting=now;}
    public void shelterAt(BlockPos where) {if(where!=null) shelter=where.immutable();}
    /** Whether a place is too near where it last met something that hunts it -- within a dozen blocks, in the last
     *  quarter of a day -- for it to go and feed there. A grazer that met a wolf at a spring does not go back to that
     *  spring for a while. */
    public boolean avoids(BlockPos place) {
        return danger!=null&&now-dangerSeen<DAY/4&&danger.closerThan(place,12);
    }
    /** Fed by a player's hand: food, and a friend, unless it holds a grudge. */
    public void fedBy(Mob mob,Player player) {
        long now=mob.level().getGameTime();
        faces.befriend(player.getUUID(),now,now+(long)(DAY*6));
        hunger=Math.max(0,hunger-.5F);
    }
    /** Another animal's alarm: it now knows there is something, and roughly where. */
    public void told(Entity what,Vec3 where) {
        if(profile.style==Style.IGNORE) return;
        fear=Math.max(fear,.7F);
        toldAt=now;
        if(threat()==null) {threat=what;threatAt=where;how=Senses.Sense.TOLD;threatNoticed=now;}
    }
    /** ANOTHER KIND'S ALARM -- a bird's alarm call over a pond, a whistle off a crag: heard by every animal with a mind
     *  near by, which looks up and WATCHES where it came from, and runs only if it then finds the thing itself. Animals
     *  that live together react to one another this way; a heron going up off a pond puts the ducks on it on the alert. */
    public void overheard(Entity what,Vec3 where) {
        if(profile.style==Style.IGNORE||fear>=.45F) return;
        fear=.45F;
        if(threat()==null) {threat=what;threatAt=where;how=Senses.Sense.TOLD;threatNoticed=now;}
    }

    // ---------------------------------------------------------------- the tick

    /** What every mind has cost, for the harness: nanoseconds and ticks, on the server thread. */
    public static long nanos,ticks;
    /** One tick of the animal's mind, on the server. */
    public void tick(Mob mob) {
        long started=System.nanoTime();
        think(mob);
        nanos+=System.nanoTime()-started;ticks++;
    }
    private void think(Mob mob) {
        long now=mob.level().getGameTime();
        this.now=now;
        // SAFETY FIRST: short of air where it could swim up. Checked every tick because air runs out in seconds.
        drowning=!mob.canBreatheUnderwater()&&mob.isUnderWater()&&mob.getAirSupply()<mob.getMaxAirSupply()*.6;
        // And the same in volcanic gas: the air is read first, so clean air costs nothing.
        choking=!drowning&&org.realisticworldgen.fabric.VolcanicGasMobs.choking(mob);
        // The needs rise with time; rest falls instead while it rests, and a need is sated by the goals.
        hunger=Math.min(1,hunger+(float)(profile.meals/DAY));
        if(profile.drinks_) thirst=Math.min(1,thirst+(float)(profile.drinks/DAY));
        if(mob.isInWater()&&profile.drinks_) thirst=Math.max(0,thirst-.01F);
        // An animal whose profile keeps no rest of the mind's (its own den or holt is its rest) never tires here.
        if(profile.sleeps>0) fatigue=resting?Math.max(0,fatigue-(float)(profile.sleeps*10/DAY)):Math.min(1,fatigue+(float)(profile.sleeps/DAY));
        if(alarmCool>0) alarmCool--;
        // HURT: whatever did it is the threat, at once, and a player who did it is remembered.
        var hurter=mob.getLastHurtByMob();
        if(hurter!=null&&mob.getLastHurtByMobTimestamp()!=lastHurtStamp) {
            lastHurtStamp=mob.getLastHurtByMobTimestamp();
            fear=1;threat=hurter;threatAt=hurter.position();how=Senses.Sense.SIGHT;threatNoticed=now;
            if(hurter instanceof Player player) faces.grudge(player.getUUID(),now+(long)(DAY*4));
            else {danger=hurter.blockPosition();dangerSeen=now;dangerKind=hurter.getType().toShortString();}
            alarm(mob);
        }
        if(senseDue(mob.getId(),now,profile.senseEvery)) sense(mob,now);
        weigh(mob,now);
    }

    /** One look round: the most frightening thing it notices, how afraid that makes it, and its kind told. */
    void sense(Mob mob,long now) {
        if(profile.style!=Style.IGNORE) {
            var p=profile.senses;
            double range=Math.min(48,Math.max(p.sight(),Math.max(p.hearing()*1.6,p.scent())));
            // The wind turns over minutes and hundreds of blocks, and asking the planet for it is the dearest thing a
            // mind does: read only by an animal with a nose, and once a minute.
            if(p.scent()>0&&(wind==null||now-windRead>1200)) {wind=Senses.wind(mob);windRead=now;}
            Entity best=null;double bestScore=0,bestDistance=0;Senses.Sense bestHow=Senses.Sense.NONE;
            // WHO IS THERE, cheaply. Players from the level's own short list -- nearly every threat an animal meets is one,
            // and a box query as wide as a whale's hearing walks two hundred sections for them -- and animals from a box
            // only as wide as a predator needs to be noticed from, which is nearer than a person.
            var near=new java.util.ArrayList<Entity>();
            double reach2=range*range;
            for(var player:mob.level().players()) if(player.distanceToSqr(mob)<=reach2&&threatening(mob,player)) near.add(player);
            near.addAll(mob.level().getEntities(mob,mob.getBoundingBox().inflate(Math.min(range,MOB_RANGE)),
                    e->!(e instanceof Player)&&threatening(mob,e)));
            for(var e:near) {
                var sense=Senses.notices(mob,p,e,wind);
                if(TRACE&&e instanceof Player) org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.info("[mind] {} {} a player at {}: {} (fear {})",
                        mob.getType().toShortString(),mob.getId(),String.format(java.util.Locale.ROOT,"%.1f",e.distanceTo(mob)),Senses.why(mob,p,e,wind),fear);
                if(sense==Senses.Sense.NONE) continue;
                double d=e.distanceTo(mob);
                double danger=profile.predators.test(e)?1.5:e instanceof Mob m&&m.getTarget()==mob?1.6:1;
                double score=danger*(1-d/(range+1));
                if(score>bestScore) {bestScore=score;best=e;bestDistance=d;bestHow=sense;}
            }
            if(best!=null) {
                double flight=flightFrom(mob,best);
                double wary=Math.max(profile.wary,flight*1.4);
                float level;
                if(bestDistance<=flight) level=1;
                else if(bestDistance<=wary) level=(float)(.4+.4*(wary-bestDistance)/Math.max(1e-3,wary-flight));
                else level=.25F;
                // Coming straight at it is worse than passing by.
                var v=new Vec3(best.getX()-best.xo,0,best.getZ()-best.zo);
                var to=mob.position().subtract(best.position());
                if(v.lengthSqr()>1e-4&&v.normalize().dot(to.normalize())>.7) level=Math.min(1,level+.15F);
                // HABITUATION. A thing that stays where it is, outside its flight distance, is watched less and less --
                // half a minute of a player standing still at the edge of a meadow and the herd goes back to grazing,
                // and looks up again the moment he comes on. An animal that watched a still figure for ever would
                // never eat with anyone about.
                if(best==calmOf&&bestDistance>=calmClosest-.5&&bestDistance>flight) calm+=profile.senseEvery;
                else {calm=0;calmOf=best;calmClosest=bestDistance;}
                calmClosest=Math.min(calmClosest,bestDistance);
                if(calm>200) level=Math.max(.2F,level-(float)Math.min(.35,(calm-200)/1000.0));
                if(level>fear||threat()==null) {threat=best;how=bestHow;}
                threatAt=best.position();threatNoticed=now;
                // Fear follows what it senses now: up at once, and down only slowly, as it settles.
                fear=level>=fear?level:Math.max(level,fear-.035F);
                if(profile.predators.test(best)) {danger=best.blockPosition();dangerSeen=now;dangerKind=best.getType().toShortString();}
                if(fear>=.8F) alarm(mob);
            } else {
                fear=Math.max(0,fear-.035F);
                if(fear<.15F||now-threatNoticed>300) {threat=null;if(fear<.05F) threatAt=null;how=Senses.Sense.NONE;}
            }
        }
        // COMPANY: how far it has strayed from its own kind.
        if(profile.company>0) {
            double cx=0,cz=0;int n=0;
            for(var e:mob.level().getEntities(mob,mob.getBoundingBox().inflate(profile.company*1.5),e->e instanceof LivingEntity other&&MobBehaviour.sameKind(mob,other)&&e!=mob&&e.isAlive()))
                {cx+=e.getX();cz+=e.getZ();n++;}
            if(n==0) lonely=Math.min(1,lonely+.05F);
            else {
                double d=Math.hypot(cx/n-mob.getX(),cz/n-mob.getZ());
                lonely=d>profile.company?(float)Math.min(1,(d-profile.company)/profile.company+.4):Math.max(0,lonely-.1F);
            }
        }
    }
    /** What counts as a threat at all, before the senses are asked: a player who is playing, anything it fears, and
     *  anything that has it as its target. */
    boolean threatening(Mob mob,Entity e) {
        if(!e.isAlive()) return false;
        if(e instanceof Player player) return !player.isSpectator()&&!player.isCreative();
        // MORE FAUNA (G0 1.1): a pike holding in the weeds is no threat to a minnow until it is close.
        if(e instanceof Concealed c&&hiddenFrom(c.concealed(),c.seenWithin(),mob.distanceToSqr(e))) return false;
        if(profile.predators.test(e)) return true;
        return e instanceof Mob other&&other.getTarget()==mob;
    }
    /** An alarm to its own kind round it, at most every three seconds. */
    void alarm(Mob mob) {
        if(alarmCool>0||threatAt==null||!profile.alarming()) return;
        alarmCool=60;
        double reach=Math.max(12,profile.company*1.5);
        for(var e:mob.level().getEntities(mob,mob.getBoundingBox().inflate(reach),e->e instanceof Mob m&&e!=mob))
            if(of(e) instanceof Mind other) {
                if(MobBehaviour.sameKind(mob,(Mob)e)) {if(other.fear<.7F) other.told(threat(),threatAt);}
                else if(e.distanceTo(mob)<reach*.6) other.overheard(threat(),threatAt);
            }
    }

    /** WEIGHING THE NEEDS. Each need's urgency, the strongest wins, and the one it is already seeing to keeps a lead,
     *  so a small change does not tip it from one to the other every few ticks -- the thrash this was built to end. */
    void weigh(Mob mob,long now) {
        double safety=drowning||choking?4:fear*3;
        double thirsty=profile.drinks_&&thirst>.3?thirst*thirst*1.8:0;
        double hungry=hunger>.3?hunger*hunger*1.6:0;
        double awake=awake(mob);
        double tired=fatigue*(awake>.5?.6:1.8);
        double company=profile.company>0?lonely*1.1:0;
        Need best=Need.NONE;double top=.32;
        double[] u={safety,thirsty,hungry,tired,company};
        Need[] n={Need.SAFETY,Need.THIRST,Need.HUNGER,Need.REST,Need.COMPANY};
        for(int i=0;i<u.length;i++) {
            double score=u[i]+(n[i]==need?.15:0);
            if(score>top) {top=score;best=n[i];}
        }
        need=best;
    }
    /** How much the hours say it should be up and about now, 0 to 1. */
    public double awake(Mob mob) {
        long day=Math.floorMod(mob.level().getDefaultClockTime(),24000L);
        boolean light=day<12300||day>23850;
        boolean twilight=day>11000&&day<14000||day>22000;
        return switch(profile.hours) {
            case DAY->light?1:0;
            case NIGHT->light?0:1;
            case TWILIGHT->twilight?1:.35;
            case ANY->1;
        };
    }

    // ---------------------------------------------------------------- kept

    public void save(ValueOutput output) {
        var out=output.child("Mind");
        out.putFloat("Hunger",hunger);out.putFloat("Thirst",thirst);out.putFloat("Fatigue",fatigue);
        if(food!=null) out.putLong("Food",food.asLong());
        if(water!=null) out.putLong("Water",water.asLong());
        if(shelter!=null) out.putLong("Shelter",shelter.asLong());
        if(danger!=null) {out.putLong("Danger",danger.asLong());out.putLong("DangerSeen",dangerSeen);}
        if(ownFaces) faces.save(out);
    }
    public void load(ValueInput input) {
        input.child("Mind").ifPresent(in->{
            hunger=in.getFloatOr("Hunger",hunger);thirst=in.getFloatOr("Thirst",thirst);fatigue=in.getFloatOr("Fatigue",fatigue);
            food=in.getLong("Food").map(BlockPos::of).orElse(null);
            water=in.getLong("Water").map(BlockPos::of).orElse(null);
            foodArea=food==null?null:remember(null,food);waterArea=water==null?null:remember(null,water);
            shelter=in.getLong("Shelter").map(BlockPos::of).orElse(null);
            danger=in.getLong("Danger").map(BlockPos::of).orElse(null);
            dangerSeen=in.getLongOr("DangerSeen",0);
            if(ownFaces) faces.load(in);
        });
    }

    /** The goal that ticks a mind. It holds no flags, so it never takes the animal from what it is doing; it only
     *  keeps what the animal knows and wants up to date for the goals that do. */
    public static final class Thinking extends Goal {
        private final Mob mob;private final Mind mind;
        public Thinking(Mob mob,Mind mind) {this.mob=mob;this.mind=mind;setFlags(EnumSet.noneOf(Flag.class));}
        @Override public boolean canUse() {return true;}
        @Override public boolean canContinueToUse() {return true;}
        @Override public boolean requiresUpdateEveryTick() {return true;}
        @Override public void tick() {mind.tick(mob);}
    }
}
