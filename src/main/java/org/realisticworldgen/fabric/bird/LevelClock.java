package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.mob.Spots;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;

/** BN-5. The real-level half of {@link EggClock}: a {@link EggClock.Site} over a nest block and an
 *  {@link EggClock.Env} over a {@link ServerLevel}. Nothing here decides anything; every rule is in the clock.
 *
 *  Shell chips use {@code levelEvent 2001} with a turtle egg's block state: the vanilla break burst, tinted like the
 *  shell it shows. (The item-particle route, an {@code ItemParticleOption} of the species' own egg, would tint the chips
 *  by species; its 26.3 constructor and tint are NOT VERIFIED and this fallback costs nothing.) */
public final class LevelClock {
    private LevelClock() {}

    /** Where nestlings go when they fledge. The default makes {@code n} adults of the species' own type at the nest; the clock
     *  only fledges when that type exists ({@link EggClock#tick}), so a nest never empties into nothing. A flock card may set this
     *  to its own {@code fledge(n)}. */
    @FunctionalInterface public interface Fledger {void fledge(ServerLevel level,BlockPos nest,BirdEggs.Species species,int n);}
    public static volatile Fledger FLEDGER=LevelClock::fledgeAdults;

    /** A wall cup belongs to a flock, not a single BirdBehaviour.Nester. Queried only
     *  for a nearby adult on an attendance-dependent roll. Never acquire a claim here. */
    public interface WallCupParent {
        boolean tendsCup(BlockPos pos);
    }

    /** The default fledge: {@code n} adults of the species' type, just above the nest. Nothing if the type is not registered. */
    static void fledgeAdults(ServerLevel level,BlockPos nest,BirdEggs.Species species,int n) {
        var type=chickType(species);
        if(type==null) return;
        for(int i=0;i<n;i++) {
            var entity=type.create(level,EntitySpawnReason.NATURAL);
            if(entity==null) return;
            entity.snapTo(nest.getX()+.5+(level.getRandom().nextDouble()-.5)*.6,nest.getY()+.6,nest.getZ()+.5+(level.getRandom().nextDouble()-.5)*.6,
                    level.getRandom().nextFloat()*360F,0F);
            level.addFreshEntity(entity);
        }
    }

    /** The chick's registered type, or null if that bird is not built (yet). */
    public static EntityType<?> chickType(BirdEggs.Species species) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,species.entity());
        return BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
    }

    /** A buried clutch supplies its own soil state and exit point. */
    public static EggClock.Result tickBuried(ServerLevel level,BlockPos pos,RandomSource random,EggClock.Site site) {
        return EggClock.tick(new LevelEnv(level,pos,random,site.species()),site);
    }

    /** One random tick of a nest block. Other nest blocks (hollow, burrow, wall cup) add their own site here. */
    public static void tick(ServerLevel level,BlockPos pos,BlockState state,RandomSource random) {
        if(!state.is(BirdContent.BIRD_NEST)) return;
        if(state.getValue(BirdNestBlock.SPECIES)==BirdEggs.Species.OSTRICH) {
            OstrichClutch.tick(level,pos,state,random);
            return;
        }
        EggClock.tick(new LevelEnv(level,pos,random,state.getValue(BirdNestBlock.SPECIES)),new NestSite(level,pos,state));
    }

    /** BN-7. One random tick of a tree hollow that holds a clutch. */
    public static void tickHollow(ServerLevel level,BlockPos pos,BlockState state,RandomSource random) {
        if(!(state.getBlock() instanceof TreeHollowBlock)||!TreeHollowBlock.isClutch(state)) return;
        EggClock.tick(new LevelEnv(level,pos,random,state.getValue(TreeHollowBlock.SPECIES)),new HollowSite(pos,state,(st,flags)->level.setBlock(pos,st,flags)));
    }

    /** Two chicks of one hollow clutch are at least this far apart: the cavity is 6/16 wide, so the open-nest .35 would
     *  fit two chicks and push the rest into the wood. */
    public static final double HOLLOW_APART=.15;

    /** BN-7. WHERE A CHICK OF A HOLLOW CLUTCH STANDS. Altricial chicks (woodpecker, robin, hummingbird) stand INSIDE the
     *  cavity, on the bed, in two columns by rows going back from the mouth, so four chicks keep {@link #HOLLOW_APART}
     *  and every one is within .5 of {@link TreeHollowBlock#mouth} and behind it. Precocial ducklings stand on the lip
     *  and just outside it, the place from which they jump to the ground (a chick takes no fall damage, 2.5). Pure over
     *  the state and a random source, so a test places chicks without a world. */
    public static Vec3 hollowChickSpot(BlockPos pos,BlockState state,int index,RandomSource random) {
        var facing=state.getValue(TreeHollowBlock.FACING);
        var mouth=TreeHollowBlock.mouth(pos,state);
        double y=pos.getY()+TreeHollowBlock.floor(state)+.0625+.02;
        double lx=Math.abs(facing.getStepZ()),lz=Math.abs(facing.getStepX());
        double side,depth;
        if(state.getValue(TreeHollowBlock.SPECIES).young()==BirdEggs.Young.PRECOCIAL) {
            side=(index-1.5)*.17+(random.nextDouble()-.5)*.03;
            depth=-.12-random.nextDouble()*.04;
        } else {
            side=(index%2==0?-.1:.1)+(random.nextDouble()-.5)*.04;
            depth=.14+(index/2)*.26+(random.nextDouble()-.5)*.08;
        }
        return new Vec3(mouth.x-facing.getStepX()*depth+lx*side,y,mouth.z-facing.getStepZ()*depth+lz*side);
    }

    /** The height of the floor of each nest kind inside its block, where a chick stands. */
    static double floor(BirdNestBlock.Kind kind) {
        return switch(kind) {
            case PLATFORM->.25;case MOUND->.3;case CUP->.15;default->.1;
        };
    }

    /** The bird_nest block as a clock site. */
    static final class NestSite implements EggClock.Site {
        private final ServerLevel level;private final BlockPos pos;private BlockState state;
        NestSite(ServerLevel level,BlockPos pos,BlockState state) {this.level=level;this.pos=pos;this.state=state;}
        @Override public BirdEggs.Species species() {return state.getValue(BirdNestBlock.SPECIES);}
        @Override public BirdNestBlock.Kind kind() {return state.getValue(BirdNestBlock.KIND);}
        @Override public int eggs() {return state.getValue(BirdNestBlock.EGGS);}
        @Override public int hatch() {return state.getValue(BirdNestBlock.HATCH);}
        @Override public void setHatch(int hatch) {
            state=state.setValue(BirdNestBlock.HATCH,hatch);
            level.setBlock(pos,state,2);
        }
        @Override public void empty() {
            state=BirdNestBlock.withEggs(state,0);
            level.setBlock(pos,state,3);
        }
        @Override public Vec3 chickSpot(int index,RandomSource random) {
            double top=pos.getY()+floor(kind());
            var env=new Spots.Env() {
                @Override public double topY(BlockPos p) {return top;}
                @Override public boolean openAt(double x,double y,double z) {return true;}
            };
            return Spots.jitter(env,pos,random,.3);
        }
    }

    /** The tree hollow as a clock site (BN-7): the crack stage is the HELD value, the clutch stays on its bed. The world
     *  is reached only through {@code writer} (state, setBlock flags), so a test drives the real site without a level. */
    static final class HollowSite implements EggClock.Site {
        private final BlockPos pos;private BlockState state;
        private final java.util.function.BiConsumer<BlockState,Integer> writer;
        HollowSite(BlockPos pos,BlockState state,java.util.function.BiConsumer<BlockState,Integer> writer) {
            this.pos=pos;this.state=state;this.writer=writer;
        }
        BlockState state() {return state;}
        private TreeHollowBlock.Held held() {return state.getValue(TreeHollowBlock.HELD);}
        @Override public BirdEggs.Species species() {return state.getValue(TreeHollowBlock.SPECIES);}
        @Override public BirdNestBlock.Kind kind() {return BirdNestBlock.Kind.HOLLOW;}
        @Override public int eggs() {return held().eggs();}
        @Override public int hatch() {return held().crack();}
        @Override public void setHatch(int hatch) {
            state=state.setValue(TreeHollowBlock.HELD,held().withCrack(hatch));
            writer.accept(state,2);
        }
        @Override public void empty() {
            state=state.setValue(TreeHollowBlock.HELD,held().withEggs(0));
            writer.accept(state,3);
        }
        @Override public Vec3 chickSpot(int index,RandomSource random) {return hollowChickSpot(pos,state,index,random);}
        @Override public double apart() {return HOLLOW_APART;}
    }

    /** A server level as the clock's world. */
    static final class LevelEnv implements EggClock.Env {
        private final ServerLevel level;private final BlockPos pos;private final RandomSource random;
        /** Whose parent counts as near (BN-7 hollow, BN-8 burrow and wall cup carry no bird_nest species): every nest block
         *  passes its clutch species; null counts any nester. */
        private final BirdEggs.Species clutch;
        /** BN-12: the sex of egg 0 of this hatch. */
        private Boolean firstMale;
        LevelEnv(ServerLevel level,BlockPos pos,RandomSource random,BirdEggs.Species clutch) {
            this.level=level;this.pos=pos;this.random=random;this.clutch=clutch;
            // BN-9. Every clutch tick registers or refreshes the nest in the ledger: worldgen clutches join on their first tick.
            NestLedger.touch(level,pos);
        }
        @Override public double roll() {return random.nextDouble();}
        @Override public RandomSource random() {return random;}
        @Override public boolean parentNear() {
            var box=new AABB(pos).inflate(1);
            return !level.getEntitiesOfClass(Mob.class,box,m->!m.isBaby()&&m.isAlive()
                    &&(clutch==BirdEggs.Species.OSTRICH?m instanceof OstrichClutch.Bird b&&b.guarding(pos)
                        :clutch==BirdEggs.Species.CAVE_SWIFTLET?m instanceof WallCupParent flock&&flock.tendsCup(pos)
                        :m instanceof BirdBehaviour.Nester n&&(clutch==null||n.kind().species()==clutch))).isEmpty();
        }
        @Override public boolean typeExists(BirdEggs.Species species) {return chickType(species)!=null;}
        @Override public int countNear(BirdEggs.Species species) {
            var type=chickType(species);
            if(type==null) return 0;
            return level.getEntities((net.minecraft.world.entity.Entity)null,new AABB(pos).inflate(EggClock.COUNT_RADIUS),
                    e->e.getType()==type&&e.isAlive()).size();
        }
        @Override public boolean spawnChick(BirdEggs.Species species,Vec3 at,int index,int age) {
            var type=chickType(species);
            if(type==null) return false;
            var entity=type.create(level,EntitySpawnReason.BREEDING);
            if(!(entity instanceof AgeableMob chick)) return false;
            chick.setAge(age);
            // BN-12: the chicks of one clutch alternate in sex by egg index from a random first sex (Courtship.clutchMale).
            if(chick instanceof BirdBehaviour.Nester n) {
                if(firstMale==null) firstMale=random.nextBoolean();
                n.setMale(Courtship.clutchMale(firstMale,index));
            }
            chick.snapTo(at.x,at.y,at.z,random.nextFloat()*360F,0F);
            return level.addFreshEntity(chick);
        }
        @Override public void cracked(BirdEggs.Species species,int hatch) {
            level.playSound(null,pos,SoundEvents.TURTLE_EGG_CRACK,SoundSource.BLOCKS,.7F,species.pitch()+random.nextFloat()*.2F);
            level.levelEvent(2001,pos,Block.getId(Blocks.TURTLE_EGG.defaultBlockState()));
            level.gameEvent(GameEvent.BLOCK_CHANGE,pos,GameEvent.Context.of(level.getBlockState(pos)));
        }
        @Override public void hatchSound(BirdEggs.Species species) {
            level.playSound(null,pos,SoundEvents.TURTLE_EGG_HATCH,SoundSource.BLOCKS,.7F,species.pitch()+random.nextFloat()*.2F);
        }
        @Override public void shellBurst(BirdEggs.Species species,Vec3 at) {
            level.levelEvent(2001,BlockPos.containing(at),Block.getId(Blocks.TURTLE_EGG.defaultBlockState()));
        }
        @Override public void fledge(BirdEggs.Species species,int n) {FLEDGER.fledge(level,pos,species,n);}
    }
}
