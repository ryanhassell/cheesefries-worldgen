package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.mob.Spots;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** BIRDS-NESTS 2.6 and D3 (BN-11). SEX, COURTSHIP AND THE PAIR.
 *
 *  <ul>
 *  <li><b>Sex is assigned</b> ({@link #sexAtSpawn}): ABUNDANCE caps several species at 2 to 4 within 48, so a coin flip
 *      leaves a quarter to a half of such areas single-sex and never breeding. A bird that spawns with an unpaired adult
 *      of its type within 48 takes the OPPOSITE sex of the nearest one; otherwise the UUID low bit. Chicks of one clutch
 *      alternate by egg index from a random first sex ({@link #clutchMale}).</li>
 *  <li><b>Courtship</b> ({@link CourtshipGoal}, breeding season): an unpaired adult looks every 200 ticks for an unpaired
 *      adult of its type and the other sex within 48; both perform the species' {@link Display} for 100 to 300 ticks;
 *      then {@link #pair} sets {@code mate} on both and they go to SITE together.</li>
 *  <li><b>No laying without a mate</b> ({@link #mateReady}): the mate must be alive within 64.</li>
 *  </ul>
 *  Everything that decides is pure over a {@link Bird} (a small view), so it is tested with fakes. */
public final class Courtship {
    private Courtship() {}

    /** The species' courtship display. */
    public enum Display {NONE,BOW,SING,FLIGHT,DRUM,HEAD_PUMP,STRETCH,MARCH,FEED}

    /** How far a bird looks for a mate (blocks), how often (ticks), and how long a display lasts. */
    public static final double SEARCH=48,MATE_ALIVE=64;
    public static final int LOOK_EVERY=200,DISPLAY_MIN=100,DISPLAY_MAX=300;
    public static final float BREEDING_FROM=.12F;

    /** What courtship needs of a bird. */
    public interface Bird {
        UUID id();
        boolean male();
        UUID mate();
        void setMate(UUID mate);
        boolean adult();
        boolean alive();
        Vec3 position();
    }

    /** A bird that qualifies as a partner for {@code self}: adult, alive, unpaired, the other sex, within {@code range}. */
    public static boolean suits(Bird self,Bird other,double range) {
        if(other==self||other.id().equals(self.id())) return false;
        if(!other.adult()||!other.alive()||other.mate()!=null) return false;
        if(other.male()==self.male()) return false;
        return other.position().distanceTo(self.position())<=range;
    }

    /** The nearest bird that suits {@code self}, or null. */
    public static Bird find(Bird self,List<? extends Bird> candidates,double range) {
        Bird best=null;double bd=Double.MAX_VALUE;
        for(var c:candidates) {
            if(!suits(self,c,range)) continue;
            double d=c.position().distanceToSqr(self.position());
            if(d<bd) {bd=d;best=c;}
        }
        return best;
    }

    /** Both of a pair store the other's id; false when either already has a mate or they are the same sex. */
    public static boolean pair(Bird a,Bird b) {
        if(a.mate()!=null||b.mate()!=null||a.male()==b.male()||a.id().equals(b.id())) return false;
        a.setMate(b.id());b.setMate(a.id());
        return true;
    }

    // ---------------------------------------------------------------- sex

    /** An unpaired adult of the type within 48 of a newcomer, as sexAtSpawn sees it. */
    public record Neighbour(boolean male,Vec3 position) {}

    /** A bird spawns with the OPPOSITE sex of the nearest unpaired adult of its type within 48; with none it takes the low bit
     *  of its UUID. True is male. {@code neighbours} are unpaired adults only (the caller filters). */
    public static boolean sexAtSpawn(UUID self,Vec3 at,List<Neighbour> neighbours) {
        Neighbour near=null;double bd=SEARCH*SEARCH;
        for(var n:neighbours) {
            double d=n.position().distanceToSqr(at);
            if(d<=bd) {bd=d;near=n;}
        }
        if(near==null) return (self.getLeastSignificantBits()&1L)==0;
        return !near.male();
    }

    /** The live form: one bounded {@code getEntitiesOfClass} by type within 48, only at spawn, on the accessor finalizeSpawn was
     *  handed (a WorldGenRegion answers with no entities). CHUNK_GENERATION never queries: it runs on a worldgen worker and a
     *  live ServerLevel entity read from there raced the server thread (ConcurrentModificationException). */
    public static boolean sexAtSpawn(ServerLevelAccessor level,Mob bird,EntitySpawnReason reason) {
        return sexAtSpawn(bird.getUUID(),bird.position(),reason,()->{
            var found=new ArrayList<Neighbour>();
            level.getEntitiesOfClass(bird.getClass(),bird.getBoundingBox().inflate(SEARCH,16,SEARCH),m->m!=bird&&m.isAlive()).forEach(m->{
                if(m instanceof AgeableMob a&&a.isBaby()) return;
                if(m instanceof BirdBehaviour.Nester n&&n.mate()==null) found.add(new Neighbour(n.male(),m.position()));
            });
            return found;
        });
    }

    /** The neighbour lookup runs only when the spawn is not chunk generation; otherwise the UUID coin flip applies. */
    public static boolean sexAtSpawn(UUID self,Vec3 at,EntitySpawnReason reason,Supplier<List<Neighbour>> lookup) {
        List<Neighbour> found=reason==EntitySpawnReason.CHUNK_GENERATION?List.of():lookup.get();
        return sexAtSpawn(self,at,found);
    }

    /** Chicks of one clutch alternate by egg index from a random first sex. */
    public static boolean clutchMale(boolean firstMale,int eggIndex) {return (eggIndex&1)==0?firstMale:!firstMale;}

    // ---------------------------------------------------------------- the pair at the nest

    /** LAY needs the mate alive within 64 for a bird that needs one at all. {@code mateDistance} is negative when the mate is
     *  dead, unloaded or unknown. */
    public static boolean mateReady(boolean needsMate,double mateDistance) {
        if(!needsMate) return true;
        return mateDistance>=0&&mateDistance<=MATE_ALIVE;
    }

    /** Of two parents both wanting the nest, the one that sits: whoever is there first; if both are, the lower UUID. The other
     *  goes foraging. */
    public static boolean sitsFirst(UUID self,UUID mate,boolean selfThere,boolean mateThere,boolean mateSitting) {
        if(mate==null||!mateThere) return true;
        if(mateSitting) return false;
        if(!selfThere) return false;
        return self.compareTo(mate)<0;
    }

    /** How long a display lasts. */
    public static int displayLength(RandomSource random) {return DISPLAY_MIN+random.nextInt(DISPLAY_MAX-DISPLAY_MIN+1);}

    // ---------------------------------------------------------------- the entity side

    /** A {@link Bird} over a live nester. */
    public static Bird of(PathfinderMob mob,BirdBehaviour.Nester nester) {
        return new Bird() {
            @Override public UUID id() {return mob.getUUID();}
            @Override public boolean male() {return nester.male();}
            @Override public UUID mate() {return nester.mate();}
            @Override public void setMate(UUID mate) {nester.setMate(mate);}
            @Override public boolean adult() {return !(mob instanceof AgeableMob a)||!a.isBaby();}
            @Override public boolean alive() {return mob.isAlive();}
            @Override public Vec3 position() {return mob.position();}
        };
    }

    /** The courtship goal: the male looks (every 200 ticks, in season), walks (or flies) to a spot beside the female (never
     *  her block), and both perform the display; then they are a pair. The female is held by her own display act. */
    public static final class CourtshipGoal extends Goal {
        private final PathfinderMob bird;
        private final BirdBehaviour.Nester nester;
        private int look,ticks,length;
        private PathfinderMob partner;
        private Spots.Approach walk;
        /** How the bird gets beside a point: a walk or swim by default; a bird that clings or flies says how. */
        private final java.util.function.Function<Vec3,Spots.Approach> reach;

        public CourtshipGoal(PathfinderMob bird,BirdBehaviour.Nester nester) {
            this(bird,nester,null);
        }
        /** @param reach BN-12: how the bird gets to a point beside its partner (null: {@link Spots#approach} on foot). */
        public CourtshipGoal(PathfinderMob bird,BirdBehaviour.Nester nester,java.util.function.Function<Vec3,Spots.Approach> reach) {
            this.reach=reach!=null?reach:v->Spots.approach(bird,v,1.0);
            this.bird=bird;this.nester=nester;
            setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK));
            look=LOOK_EVERY/2+bird.getRandom().nextInt(LOOK_EVERY);
        }
        @Override public boolean canUse() {
            if(nester.mate()!=null||!nester.male()) return false;
            if(bird instanceof AgeableMob a&&a.isBaby()) return false;
            if(--look>0) return false;
            look=LOOK_EVERY;
            if(!(bird.level() instanceof ServerLevel level)||BirdSeason.breeding(level,bird.blockPosition())<=BREEDING_FROM) return false;
            var self=of(bird,nester);
            var near=new ArrayList<Bird>();
            var byBird=new java.util.HashMap<UUID,PathfinderMob>();
            for(var m:level.getEntitiesOfClass(bird.getClass(),bird.getBoundingBox().inflate(SEARCH,16,SEARCH),m->m!=bird&&m.isAlive())) {
                if(m instanceof PathfinderMob pm&&m instanceof BirdBehaviour.Nester n) {near.add(of(pm,n));byBird.put(pm.getUUID(),pm);}
            }
            var found=find(self,near,SEARCH);
            if(found==null) return false;
            partner=byBird.get(found.id());
            return partner!=null;
        }
        @Override public boolean canContinueToUse() {
            return partner!=null&&partner.isAlive()&&nester.mate()==null&&ticks<length+400;
        }
        @Override public void start() {
            ticks=0;length=displayLength(bird.getRandom());walk=null;
        }
        @Override public void tick() {
            ticks++;
            var pn=(BirdBehaviour.Nester)partner;
            double d=bird.distanceTo(partner);
            if(d>3) {
                if(walk==null||ticks%40==0) {
                    var side=Spots.behind(bird.getUUID(),partner.position(),partner.getLookAngle(),.8,1.0);
                    walk=reach.apply(side);
                }
                walk.tick();
                return;
            }
            // Both display: the act field is what the model and the sound read. DISPLAY is the code after the routine's.
            byte code=(byte)(BirdRoutine.Act.values().length+1+nester.kind().display().ordinal());
            if(nester.act()!=code) {nester.setAct(code,length);pn.setAct(code,length);}
            bird.getLookControl().setLookAt(partner,30,30);
            if(ticks>=length) {
                if(pair(of(bird,nester),of(partner,pn))) {
                    nester.setAct((byte)0,0);pn.setAct((byte)0,0);
                    ((ServerLevel)bird.level()).sendParticles(net.minecraft.core.particles.ParticleTypes.HEART,
                            bird.getX(),bird.getY()+bird.getBbHeight()+.2,bird.getZ(),2,.2,.1,.2,0);
                }
                partner=null;
            }
        }
        @Override public void stop() {
            if(nester.act()>BirdRoutine.Act.values().length) nester.setAct((byte)0,0);
            partner=null;walk=null;
        }
    }
}
