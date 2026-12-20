package org.realisticworldgen.fabric.mob;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.util.Mth;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Winds;

/** R433. HOW AN ANIMAL FINDS OUT SOMETHING IS THERE: by seeing it, hearing it or smelling it, and each the way the
 *  species does.
 *
 *  Reported from play: "all mob behavior must be redone too, make them smarter." Every fright goal in this mod asked
 *  the same question -- is a player within N blocks, in a box, through walls, behind the animal's back, upwind or not --
 *  so a reindeer bolted from a player it could neither see nor smell, and a player crouched in plain view of a squirrel
 *  walked up to it. An animal notices a thing in one of three ways, and they differ in every respect that makes an
 *  animal look aware rather than wired:
 *  <ul>
 *  <li>SIGHT: out to a range, within a field of view -- a reindeer's eyes see nearly all the way round, a bear's are
 *      forward and short -- and only along a clear line. A thing standing still is seen at under two thirds of the range
 *      of one moving, and in the dark an animal that is not built for it sees half as far.</li>
 *  <li>SOUND: out to a range times how loud the thing is -- a sprinting player is loud, a walking one is heard, a
 *      crouching one barely -- in every direction, through leaves, and muffled for an animal under water.</li>
 *  <li>SCENT: carried by the model's own prevailing wind ({@link Winds}), so an animal DOWNWIND of a thing smells it a
 *      long way off and one upwind of it does not smell it at all until it is close. A player who comes at a herd into
 *      the wind gets near; one who comes with the wind at his back sends it off before he is in sight. This is the
 *      single thing a player most learns from.</li>
 *  </ul>
 *  Cheap: a caller asks at most once every {@link Mind#SENSE_EVERY} ticks, sight's line test is the last thing asked,
 *  and the wind is read once every few seconds per animal (it turns over hundreds of blocks, not one). */
public final class Senses {
    private Senses() {}

    /** How a species perceives: how far it sees, over how wide a field (degrees, the whole of it), how far it hears a
     *  thing of ordinary loudness, how far it smells one downwind, and whether it sees in the dark. */
    public record Perception(double sight,double field,double hearing,double scent,boolean dark) {
        /** A grazing herd animal: eyes on the sides of the head, a big field and a good nose. */
        public static Perception grazer(double sight,double scent) {return new Perception(sight,300,sight*.8,scent,false);}
        /** A predator: eyes forward, a narrower field, a great nose. */
        public static Perception hunter(double sight,double scent) {return new Perception(sight,180,sight,scent,false);}
        /** A small animal close to the ground: sees little of the distance, hears everything. */
        public static Perception small(double sight,double hearing) {return new Perception(sight,280,hearing,6,false);}
        /** Something that lives by touch and vibration in the dark: no sight at all. */
        public static Perception blind(double feel) {return new Perception(0,0,feel,feel,true);}
    }
    /** How it found out. TOLD is another animal's alarm, which is its own kind of knowing. */
    public enum Sense {NONE,SIGHT,SOUND,SCENT,TOLD}

    /** How loud a thing is, one for something walking: what the ear's range is multiplied by. */
    public static double loudness(Entity thing) {
        double moving=motion(thing);
        if(thing instanceof Player player) {
            if(player.isShiftKeyDown()) return moving>.01?.18:.06;
            if(player.isSprinting()) return 1.6;
            return moving>.01?1:.12;
        }
        if(moving<.01) return .1;
        return Math.clamp(moving/.12,.4,1.8);
    }
    /** Whether the thing is moving at all this tick: what makes a thing stand out to an eye. */
    static boolean moving(Entity thing) {return motion(thing)>.01;}
    /** How far the thing moves in a tick, flat. Not only this tick's step: a player's position is set by its client
     *  between ticks and its old position is reset when the level ticks it, so an animal ticked after the player in the
     *  level's list saw every walking player as standing still. The movement its client last reported -- or a mob's own
     *  velocity -- is asked too, and the larger taken. */
    static double motion(Entity thing) {
        double dx=thing.getX()-thing.xo,dz=thing.getZ()-thing.zo;
        var known=thing.getKnownMovement();
        return Math.max(Math.sqrt(dx*dx+dz*dz),Math.sqrt(known.x*known.x+known.z*known.z));
    }

    /** Which of its senses, if any, tells this animal about that thing now. {@code downwind} is the wind's direction at
     *  the animal ({x, z}, toward which it blows), or null where there is no wind to read. */
    public static Sense notices(Mob animal,Perception p,Entity thing,double[] downwind) {
        double dx=thing.getX()-animal.getX(),dy=thing.getY()-animal.getY(),dz=thing.getZ()-animal.getZ();
        double d=Math.sqrt(dx*dx+dy*dy+dz*dz);
        boolean underwater=submerged(animal);
        // SIGHT
        if(p.sight()>0) {
            double range=p.sight()*(moving(thing)?1:.62);
            if(thing instanceof Player player&&player.isShiftKeyDown()) range*=.7;
            if(!p.dark()&&dim(animal)) range*=.5;
            if(underwater!=submerged(thing)) range*=.55;
            if(d<=range&&inField(animal,dx,dz,p.field())&&animal.hasLineOfSight(thing)) return Sense.SIGHT;
        }
        // SOUND
        // A blind animal's hearing is touch -- the lateral line, the vibration in the water -- and the water it lives in
        // carries it rather than muffling it.
        double heard=p.hearing()*loudness(thing)*(underwater&&p.sight()>0?.5:1);
        if(d<=heard) return Sense.SOUND;
        // SCENT: carried down the wind, and only close by against it.
        if(p.scent()>0&&!underwater) {
            double reach=p.scent()*.15;
            if(downwind!=null&&d>1e-3) {
                // The wind carries the thing's scent to the animal when it blows from the thing TO the animal.
                double along=(-dx*downwind[0]-dz*downwind[1])/Math.max(1e-3,Math.sqrt(dx*dx+dz*dz));
                if(along>.8) reach=p.scent();
                else if(along>.5) reach=p.scent()*.5;
            }
            if(d<=reach) return Sense.SCENT;
        }
        return Sense.NONE;
    }
    /** Every step of {@link #notices}, spelt out, for a trace. */
    static String why(Mob animal,Perception p,Entity thing,double[] downwind) {
        double dx=thing.getX()-animal.getX(),dy=thing.getY()-animal.getY(),dz=thing.getZ()-animal.getZ();
        double d=Math.sqrt(dx*dx+dy*dy+dz*dz);
        double range=p.sight()*(moving(thing)?1:.62);
        if(!p.dark()&&dim(animal)) range*=.5;
        return String.format(java.util.Locale.ROOT,"sight %.1f (moving %s, dim %s) field %s los %s; heard %.1f (loud %.2f); -> %s",
                range,moving(thing),dim(animal),inField(animal,dx,dz,p.field()),animal.hasLineOfSight(thing),
                p.hearing()*loudness(thing),loudness(thing),notices(animal,p,thing,downwind));
    }
    /** Whether a thing's eyes are in water, from the block they are in: the entity's own flag is only set by its own
     *  tick, which a player's body on a server between packets may not have had. */
    static boolean submerged(Entity e) {
        return e.level().getFluidState(net.minecraft.core.BlockPos.containing(e.getX(),e.getEyeY(),e.getZ())).is(net.minecraft.tags.FluidTags.WATER);
    }
    /** Whether the direction lies inside a field of view centred on where the animal is looking. */
    static boolean inField(Mob animal,double dx,double dz,double field) {
        if(field>=360) return true;
        double d=Math.sqrt(dx*dx+dz*dz);
        if(d<1e-3) return true;
        float yaw=animal.getYHeadRot()*Mth.DEG_TO_RAD;
        double fx=-Math.sin(yaw),fz=Math.cos(yaw);
        double cos=(fx*dx+fz*dz)/d;
        return cos>=Math.cos(Math.toRadians(field/2));
    }
    /** Too dark to see far by: night outside, or the dark under cover. */
    static boolean dim(Mob animal) {
        return animal.level().getMaxLocalRawBrightness(animal.blockPosition())<7;
    }

    /** The wind at an animal from the model it lives on, or null off a planet. */
    public static double[] wind(Mob animal) {
        PlanetModel model=MobSpawns.planet(animal.level());
        if(model==null) return null;
        // ONE READ FOR A WHOLE HERD. Asking the planet is dear (the harness measured an ibex's mind at 15 us a tick,
        // nearly all of it one wind read a minute), and the prevailing wind is the same across a 256-block cell for
        // hours: the cell's answer is kept for a quarter of a day and shared by everything in it.
        long cell=((long)(Mth.floor(animal.getX())>>8)<<32)^(Mth.floor(animal.getZ())>>8&0xffffffffL);
        long now=animal.level().getGameTime();
        var kept=WINDS.get(cell);
        if(kept!=null&&kept.model()==model&&now-kept.at()<6000) return kept.downwind();
        var downwind=Winds.downwind(model,(Mth.floor(animal.getX())>>8<<8)+128,(Mth.floor(animal.getZ())>>8<<8)+128);
        if(WINDS.size()>4096) WINDS.clear();
        WINDS.put(cell,new KeptWind(model,now,downwind));
        return downwind;
    }
    private record KeptWind(PlanetModel model,long at,double[] downwind) {}
    private static final java.util.Map<Long,KeptWind> WINDS=new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether a living thing is weak -- young, hurt or old: what a predator picks, and what a herd closes round. */
    public static double weakness(LivingEntity prey) {
        double w=prey.isBaby()?1:0;
        w+=1-prey.getHealth()/Math.max(1,prey.getMaxHealth());
        return w;
    }
}
