package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.util.function.Predicate;

/** R336, R366. What the shared bird goals agree about: the parameters that make one bird different from another, and
 *  the handful of things a bird has to be able to answer.
 *
 *  THE WHOLE DESIGN IS THAT A NEW BIRD IS A {@link Kind} AND A PLACEMENT RULE. Ten are queued behind the heron --
 *  penguin, weaver, tailorbird, cuckoo, crow, honeyguide, woodpecker, bowerbird, osprey -- and
 *  vanilla's chicken and parrot besides. If any of them has to rewrite the flying, the building, the laying, the
 *  sitting, the hatching or the feeding, this package has failed. So everything that differs between birds is a field
 *  of {@link Kind}, everything that differs about WHERE is a {@link BirdNestBlock.Kind} and a reach, and everything
 *  that differs about WHAT IS FED is one predicate. */
public final class BirdBehaviour {
    private BirdBehaviour() {}

    /** HOW CROWDED A COLONY OF THIS BIRD IS, which is not the same question for two birds and used to be a constant.
     *
     *  The heron's heronry is a handful of stick platforms spread through one canopy; R344's gannetry is a cliff
     *  "where every nest is one neck-length from its neighbours" and R297's ledges are crowded by definition. Those
     *  are the same rule with different numbers, so the numbers moved out of {@link Nests} and into the bird. The
     *  framework's own constants are still what a bird that does not care gets ({@link #LOOSE}).
     *
     *  @param joins whether it prefers to nest beside one of its own at all, which is the whole of what makes a colony.
     *  @param apart how many blocks two nests stand from one another. ONE is touching -- a gannet's neck-length --
     *         and three is far enough that two stick platforms read as two nests and not one pile.
     *  @param full how many nests one colony holds before a newcomer goes and looks elsewhere.
     *  @param spread how far from the first nest the colony reaches. */
    public record Colony(boolean joins,int apart,int full,int spread) {}
    /** A bird that nests alone. */
    public static final Colony ALONE=new Colony(false,Nests.APART,1,Nests.SPREAD);
    /** The framework's own spacing: a handful of nests, well apart, in one grove. What the heron has. */
    public static final Colony LOOSE=new Colony(true,Nests.APART,Nests.COLONY_FULL,Nests.SPREAD);

    /** One species' nesting habits, and the only thing that should differ between two birds using these goals.
     *
     *  @param nest what shape of nest it makes, which decides where it can go.
     *  @param colony whether and how tightly it nests beside its own.
     *  @param clutchLeast the fewest eggs it lays.
     *  @param clutchMost the most.
     *  @param buildBeat ticks between one visible stage of building and the next.
     *  @param incubation ticks an egg takes to hatch while a parent is sitting it. BN-5: USED ONLY WHEN THE CLOCK IS
     *         THE PARENT'S ({@link BirdNestBlock.Kind#clock()} is PARENT: the emperor's carried egg; and, until BN-7
     *         gives the tree hollow its own clock, a hollow clutch). A {@code bird_nest} counts its own time
     *         ({@link EggClock}) and the Adelie's sit count is retired; the field stays for the season arithmetic.
     *  @param brood ticks of feeding a chick needs before it can fly, which vanilla's own ageing then carries.
     *  @param feeds how many chicks one nest will raise at once.
     *  @param defend how close something has to come to a nest with eggs or young in it before the bird goes for it.
     *  @param species whose eggs they are, which is what the nest is drawn with and what a player takes out of it
     *         (R336, R337). It is a field of the Kind for the same reason everything else here is: a new bird names
     *         its egg in the same line it names its clutch, and nothing in the goals has to learn a second thing.
     *  @param fetches whether the nest is MADE OF something the bird has to go and get, one piece at a time. A heron
     *         picks a stick up on the way and the building is the whole of it; R362's penguin carries PEBBLES and
     *         R338's tailorbird carries spider silk, and for those two the fetching is not a detail of the building,
     *         it IS the behaviour a player stands and watches. So the goal asks {@link Nester#carryingMaterial}
     *         before every stage and hands the bird back to itself with {@link Nester#fetchMaterial} until it has
     *         something in its bill. A bird that says false here is never asked and nothing changes for it. */
    /** BN-11. How its young are raised: ALTRICIAL chicks are pinned at the nest and fed ({@link Brood#NESTLING}), PRECOCIAL
     *  chicks follow the mother in loose file ({@link Brood#FOLLOW}). */
    public enum Young {ALTRICIAL,PRECOCIAL}

    /** @param routine BN-11: the weights of the idle routine ({@link BirdRoutine}).
     *  @param display BN-11: the courtship display ({@link Courtship.Display}).
     *  @param territory BN-11: how close a same-type non-mate may come to an active nest before it is chased (0: none).
     *  @param young BN-11: whether its chicks stay ({@link Young#ALTRICIAL}) or follow ({@link Young#PRECOCIAL}). */
    public record Kind(BirdNestBlock.Kind nest,Colony colony,int clutchLeast,int clutchMost,
                       int buildBeat,int incubation,int brood,int feeds,double defend,BirdEggs.Species species,
                       boolean fetches,boolean bores,NestSites.Finder site,
                       BirdRoutine.Routine routine,Courtship.Display display,double territory,Young young) {
        /** The habits of a bird that cuts no hole of its own and names no special finder (the finder follows the nest). */
        public Kind(BirdNestBlock.Kind nest,Colony colony,int clutchLeast,int clutchMost,
                    int buildBeat,int incubation,int brood,int feeds,double defend,BirdEggs.Species species,
                    boolean fetches) {
            this(nest,colony,clutchLeast,clutchMost,buildBeat,incubation,brood,feeds,defend,species,fetches,false,null);
        }
        /** The 13-field form, with the generic routine, no display, no territory and altricial young. */
        public Kind(BirdNestBlock.Kind nest,Colony colony,int clutchLeast,int clutchMost,
                    int buildBeat,int incubation,int brood,int feeds,double defend,BirdEggs.Species species,
                    boolean fetches,boolean bores,NestSites.Finder site) {
            this(nest,colony,clutchLeast,clutchMost,buildBeat,incubation,brood,feeds,defend,species,fetches,bores,site,
                    BirdRoutine.Routine.GENERIC,Courtship.Display.NONE,0,Young.ALTRICIAL);
        }
        /** BN-9. The site finder this bird uses: the one it names, else the one its nest kind implies. {@code bores}: it CUTS
         *  its hole (the woodpecker) instead of taking a vacant one. */
        public NestSites.Finder finder() {return site!=null?site:NestSites.Finder.of(nest,bores);}
        /** BN-11. The same habits with the life of the bird (routine, display, territory, young) named. */
        public Kind lived(BirdRoutine.Routine routine,Courtship.Display display,double territory,Young young) {
            return new Kind(nest,colony,clutchLeast,clutchMost,buildBeat,incubation,brood,feeds,defend,species,fetches,bores,site,
                    routine,display,territory,young);
        }
    }

    /** A bird that nests. Everything the shared goals need of one, and nothing else.
     *
     *  The four state fields -- the nest, the sitting, the carried food and the mate -- are on the ENTITY rather than
     *  in the goal, because a goal is created and thrown away and a nest outlives one. */
    public interface Nester {
        Kind kind();
        /** Where its nest is, or null if it has none. */
        BlockPos nest();
        void setNest(BlockPos pos);
        /** Whether it is sitting eggs this instant, which the model reads to draw the bird down on the nest. */
        boolean sitting();
        void setSitting(boolean sitting);
        /** Whether it has food in it for a chick. A heron answers this with the fish it has just swallowed; a
         *  woodpecker with a grub; a gannet with what is in its crop. */
        boolean carryingFood();
        /** Called when it has given what it was carrying to a chick. */
        void gaveFood();
        /** Make a chick of this species. Vanilla's own ageing then grows it, which is why this is an AgeableMob. */
        AgeableMob chick();
        /** How it gets somewhere: the shared flight, so a goal never has to know whether this bird walks or flies. */
        BirdFlight flight();
        /** Told to go somewhere, by air or on foot as the bird sees fit. */
        void goTo(BlockPos pos);
        /** R362, R338. Whether it has a piece of nest material in it: a pebble, a stick, a beakful of silk. Only
         *  asked of a bird whose {@link Kind#fetches} is true, and true by default so that a bird which simply builds
         *  -- the heron -- never has to think about it. */
        default boolean carryingMaterial() {return true;}
        /** Told to go and get a piece. What that MEANS is entirely the bird's business, and for the penguin it is the
         *  best part of the animal: it means walk to the beach for a pebble, or -- far more likely -- take one out of
         *  the nest next door while its owner is not looking. */
        default void fetchMaterial() {}
        /** Told that the piece it was carrying has gone into the nest. The bird that has to fetch is the bird that
         *  has to be told it has SPENT what it fetched, or it would build the whole thing off one pebble. */
        default void usedMaterial() {}
        /** Whether it is where it was told to go. */
        boolean reached(BlockPos pos);
        /** R307. WHETHER IT GOES BACK TO LAST YEAR'S NEST. A heron, an osprey and a gannet do -- a platform is added to
         *  every year until it is enormous, which is R317's point -- and a woodpecker does NOT: it cuts a fresh hole
         *  every spring and leaves the old one standing empty, which is the whole reason a wood with woodpeckers in it
         *  fills up with hollows for everything else (R303). A bird that answers false here is never handed an old nest
         *  to claim and forgets its own when its brood has flown. */
        default boolean reusesNests() {return true;}
        /** BN-9. The mate of the pair that owns the nest, or null while single. BN-11's courtship sets it; until then every
         *  bird is its own pair. Both of a pair hold the one {@link NestClaims} claim. */
        default java.util.UUID mate() {return null;}
        /** BN-11. Pair up: both of the pair store the other's id (SAVED by the bird, BN-12 wires it into the kept birds). */
        default void setMate(java.util.UUID mate) {}
        /** BN-11. Its sex, a SAVED field set once in {@code finalizeSpawn} by {@link Courtship#sexAtSpawn}. */
        default boolean male() {return true;}
        default void setMale(boolean male) {}
        /** BN-11. Whether it needs a mate alive within 64 before it lays (D3). False until a bird is wired onto the
         *  pairing system (BN-12 turns it on for the kept birds), so an unwired bird nests as it did. */
        default boolean needsMate() {return false;}
        /** BN-11. Told that its mate has taken over the sitting: it goes off to forage instead. */
        default void relieved() {}
        /** BN-11. The idle act, as {@link BirdRoutine.Act#code()}; 0 is none. The model reads it. */
        default byte act() {return 0;}
        default int actTicks() {return 0;}
        default void setAct(byte act,int ticks) {}
        /** BN-11. Character from the UUID: pace, boldness, perch band, side. */
        default BirdRoutine.Personality personality() {
            return this instanceof Entity e?BirdRoutine.Personality.of(e.getUUID()):BirdRoutine.Personality.NEUTRAL;
        }
        /** BN-11. Its call, played by the routine's CALL act; null for silence. */
        default net.minecraft.sounds.SoundEvent callSound() {return null;}
    }

    /** What a bird will drive off its nest. By default anything that is not another of its own kind and not a chick of
     *  it: a player, a fox, a raccoon, a snake up the trunk. */
    public static Predicate<Entity> intruder(Mob owner) {
        return entity->{
            if(entity==owner||entity.getType()==owner.getType()) return false;
            if(entity instanceof net.minecraft.world.entity.player.Player player&&player.isSpectator()) return false;
            return entity instanceof LivingEntity living&&living.isAlive();
        };
    }
    /** R433. WHETHER A BIRD GOES NOW, from its {@link Mind}: something it has noticed -- seen, heard -- is inside its
     *  flight distance (farther for a fox, farther again for a player who hurt it, much nearer for one who fed it), or
     *  its own kind round it has just gone up. A flock that flushes one bird at a time, each at the moment a player
     *  reaches it, is the thing R433 was reported for; this is what makes the whole raft go when the first one does. */
    public static boolean startled(Mob bird,org.realisticworldgen.fabric.mob.Mind mind) {
        if(mind.fear()<.7F||mind.threatAt()==null) return false;
        if(mind.toldWithin(30)) return true;
        return mind.threatAt().distanceTo(bird.position())<=mind.flightFrom(bird,mind.threat());
    }
    /** Where a startled bird makes for: {@code far} blocks off on the side away from the threat, give or take a third
     *  of a turn, and {@code up} over whatever is there. */
    public static BlockPos away(Mob bird,net.minecraft.world.phys.Vec3 from,double far,int up) {
        double dx=bird.getX()-(from==null?bird.getX()+1:from.x),dz=bird.getZ()-(from==null?bird.getZ():from.z);
        double d=Math.max(1e-3,Math.sqrt(dx*dx+dz*dz));
        double a=Math.atan2(dz/d,dx/d)+(bird.getRandom().nextDouble()-.5)*1.1;
        int x=(int)Math.floor(bird.getX()+Math.cos(a)*far),z=(int)Math.floor(bird.getZ()+Math.sin(a)*far);
        int y=org.realisticworldgen.fabric.Heights.free(bird.level(),net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,x,z);
        // Over something that hurts (a cactus, a berry bush), a little higher, so it does not come down on it.
        if(up<3&&org.realisticworldgen.fabric.mob.Safety.hurts(bird.level().getBlockState(new BlockPos(x,y-1,z)))) up=3;
        return new BlockPos(x,y+up,z);
    }
    /** How long a bird stays cross after something came at its nest. */
    public static final int ANGRY_FOR=200;
}
