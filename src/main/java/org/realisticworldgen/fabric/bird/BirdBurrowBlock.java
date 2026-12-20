package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Supplier;

/** BN-8. THE BURROW: a tunnel a bird dug into a bank or into the ground (kingfisher, burrowing owl), as ONE block.
 *
 *  The block IS the bank it was carved in. {@link #BANK} says which of the seven earths it was (and what it drops and
 *  collapses back into), the model draws that earth with vanilla's own texture on every outside face and cuts a dark
 *  mouth into the {@link #FACING} face (UP for a ground burrow, with a heap of spoil beside the mouth). The clutch is
 *  drawn just inside the mouth. There is no block entity: the clock is the random tick ({@link EggClock}), the stage
 *  is {@link #HATCH} 0..2 (no nestlings: the young are real chicks that stand at the mouth), and the block carries
 *  only what a player can see.
 *
 *  1050 states = 5 facings x 7 banks x 5 egg counts x 3 hatch stages x 2 species (a test holds it to the number).
 *
 *  COLLAPSE. A burrow nothing has used (a generated one, HATCH {@link #PRISTINE}) is stable and never ages. Once a clutch
 *  has been in it, or a bird has {@link #CLAIMED claimed} it, it is {@link #USED}: from then on, with no eggs, a pass at
 *  {@link EggClock#P_SAT} ages it to the last stage and every further pass is a 1 in 4 chance of it caving in to the
 *  plain bank block. Laying resets the stage. A burrow that somebody claims never ages. The rule is pure
 *  ({@link #decay}) and tested. */
public final class BirdBurrowBlock extends Block {

    /** The earths a bird can dig in, each with the vanilla block it is, drops and collapses into. */
    public enum Bank implements StringRepresentable {
        DIRT("dirt",()->Blocks.DIRT),COARSE_DIRT("coarse_dirt",()->Blocks.COARSE_DIRT),SAND("sand",()->Blocks.SAND),
        RED_SAND("red_sand",()->Blocks.RED_SAND),CLAY("clay",()->Blocks.CLAY),GRAVEL("gravel",()->Blocks.GRAVEL),
        MUD("mud",()->Blocks.MUD);
        private final String name;private final Supplier<Block> block;
        Bank(String name,Supplier<Block> block) {this.name=name;this.block=block;}
        @Override public String getSerializedName() {return name;}
        /** The vanilla block this earth is. */
        public Block block() {return block.get();}
        /** Which earth a block is, or null when a bird cannot dig in it. */
        public static Bank of(BlockState state) {
            for(var bank:values()) if(state.is(bank.block())) return bank;
            return null;
        }
    }

    /** Where the mouth faces: the four sides of a bank, or UP for a burrow dug into level ground. */
    public static final EnumProperty<Direction> FACING=EnumProperty.create("facing",Direction.class,d->d!=Direction.DOWN);
    public static final EnumProperty<Bank> BANK=EnumProperty.create("bank",Bank.class);
    public static final IntegerProperty EGGS=BirdNestBlock.EGGS;
    /** 0 fresh, 1 cracked, 2 very cracked. On an empty burrow it counts the passes towards collapse. */
    public static final IntegerProperty HATCH=IntegerProperty.create("hatch",0,EggClock.VERY_CRACKED);
    public static final EnumProperty<BirdEggs.Species> SPECIES=EnumProperty.create("species",BirdEggs.Species.class,
            BirdEggs.Species::inBurrow);
    public static final int CLUTCH=BirdNestBlock.CLUTCH;
    /** The chance an old empty burrow that has aged three passes caves in on a further pass. */
    public static final double COLLAPSE_CHANCE=.25;

    /** Whether something claims this burrow (a burrowing owl colony; BN-9's {@code NestClaims} sets this). A claimed
     *  burrow never ages and never collapses. */
    @FunctionalInterface public interface ClaimCheck {boolean claimed(ServerLevel level,BlockPos pos);}
    public static volatile ClaimCheck CLAIMED=(level,pos)->false;

    public BirdBurrowBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.UP).setValue(BANK,Bank.DIRT).setValue(EGGS,0)
                .setValue(HATCH,0).setValue(SPECIES,BirdEggs.Species.KINGFISHER));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,BANK,EGGS,HATCH,SPECIES);
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        var facing=state.getValue(FACING);
        return facing==Direction.UP?state:state.setValue(FACING,rotation.rotate(facing));
    }
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {
        var facing=state.getValue(FACING);
        return facing==Direction.UP?state:state.rotate(mirror.getRotation(facing));
    }
    /** Pick-block gives the earth it was dug in: the burrow has no item of its own. */
    @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData) {
        return new ItemStack(state.getValue(BANK).block());
    }

    // ---------------------------------------------------------------------------------- carving and collapsing

    /** The burrow a bird digs in this earth, empty: null if the earth is not one a bird digs in or the facing is DOWN. */
    public static BlockState carved(BlockState earth,Direction facing,BirdEggs.Species species) {
        var bank=Bank.of(earth);
        if(bank==null||facing==Direction.DOWN||!species.inBurrow()) return null;
        return BirdContent.BIRD_BURROW.defaultBlockState().setValue(FACING,facing).setValue(BANK,bank)
                .setValue(SPECIES,species).setValue(EGGS,0).setValue(HATCH,0);
    }
    /** The plain earth a burrow caves back into. */
    public static BlockState collapsed(BlockState state) {return state.getValue(BANK).block().defaultBlockState();}

    /** HATCH of an empty burrow nothing has used yet (a generated one, or a freshly carved one): it is stable and never ages. */
    public static final int PRISTINE=0;
    /** HATCH of an empty burrow a clutch or a bird has used: it ages from here (one pass to the last stage, then it may cave in). */
    public static final int USED=1;

    /** What one random tick does to a burrow with no eggs. */
    public enum Decay {NONE,AGE,RESET,COLLAPSE}

    /** THE COLLAPSE RULE, pure. With eggs: nothing. Claimed: it is marked USED and never collapses. Pristine: nothing. Otherwise a
     *  roll below {@link EggClock#P_SAT} is a pass: the first ages it, and a later pass caves it in when
     *  {@code second} is below {@link #COLLAPSE_CHANCE}. */
    public static Decay decay(int eggs,int hatch,boolean claimed,double roll,double second) {
        if(eggs>0) return Decay.NONE;
        if(claimed) return hatch!=USED?Decay.RESET:Decay.NONE;
        if(hatch==PRISTINE) return Decay.NONE;
        if(roll>=EggClock.P_SAT) return Decay.NONE;
        if(hatch<EggClock.VERY_CRACKED) return Decay.AGE;
        return second<COLLAPSE_CHANCE?Decay.COLLAPSE:Decay.NONE;
    }

    // ------------------------------------------------------------------------------------------- eggs in and out

    /** The same burrow with a different number of eggs: the crack stage stays on the eggs that are left; none left means
     *  none to crack (and the count towards collapse starts again at 0). */
    public static BlockState withEggs(BlockState state,int eggs) {
        int n=Math.max(0,Math.min(CLUTCH,eggs));
        var next=state.setValue(EGGS,n);
        return n==0?next.setValue(HATCH,USED):next;
    }
    /** The state after one more egg of this species, or null when it cannot be laid (full, not a burrow bird's egg, or
     *  another bird's clutch). The first egg of a clutch resets the stage; adding to a clutch never does. */
    public static BlockState laid(BlockState state,BirdEggs.Species species) {
        int eggs=state.getValue(EGGS);
        if(eggs>=CLUTCH||!species.inBurrow()) return null;
        if(eggs==0) return state.setValue(EGGS,1).setValue(SPECIES,species).setValue(HATCH,0);
        return species==state.getValue(SPECIES)?state.setValue(EGGS,eggs+1):null;
    }
    public static boolean fits(BlockState state,BirdEggs.Species species) {
        if(!species.inBurrow()||state.getValue(EGGS)>=CLUTCH) return false;
        return state.getValue(EGGS)==0||state.getValue(SPECIES)==species;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        int eggs=state.getValue(EGGS);
        if(eggs<=0) return InteractionResult.PASS;
        if(level instanceof ServerLevel server) {
            if(!NestEggInteraction.canEdit(server,pos,player)) return InteractionResult.FAIL;
            int take=player.isShiftKeyDown()?eggs:1;
            // Only pay out eggs that were removed from this clutch.
            if(!level.isLoaded(pos)||level.getBlockState(pos)!=state) return InteractionResult.FAIL;
            if(!level.setBlock(pos,withEggs(state,eggs-take),3)) return InteractionResult.FAIL;
            NestEggInteraction.give(player.getInventory(),BirdEggs.egg(state.getValue(SPECIES)),take);
            level.playSound(null,pos,SoundEvents.TURTLE_EGG_CRACK,SoundSource.BLOCKS,.6F,1.4F);
            level.gameEvent(player,net.minecraft.world.level.gameevent.GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player player,
                                                    InteractionHand hand,BlockHitResult hit) {
        if(!stack.is(BirdContent.BIRD_EGG)) return NestEggInteraction.fallback(hand,stack,player);
        var species=BirdEggs.speciesOf(stack);
        if(!fits(state,species)) return InteractionResult.FAIL;
        if(level instanceof ServerLevel server) {
            if(!server.isLoaded(pos)||server.getBlockState(pos)!=state
                    ||!NestEggInteraction.canDeposit(server,pos,player,hand,stack)) return InteractionResult.FAIL;
            if(!server.setBlock(pos,laid(state,species),3)) return InteractionResult.FAIL;
            server.playSound(null,pos,SoundEvents.CHICKEN_EGG,SoundSource.BLOCKS,.5F,1.3F);
            if(!player.getAbilities().instabuild) stack.shrink(1);
            level.gameEvent(player,net.minecraft.world.level.gameevent.GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    /** Mined: the loot table drops the earth; the eggs in it are the block's to hand back. */
    @Override protected void spawnAfterBreak(BlockState state,ServerLevel level,BlockPos pos,ItemStack tool,boolean dropExperience,net.minecraft.world.entity.Entity breaker) {
        super.spawnAfterBreak(state,level,pos,tool,dropExperience,breaker);
        for(int i=0;i<state.getValue(EGGS);i++) popResource(level,pos,BirdEggs.egg(state.getValue(SPECIES)));
    }

    // ------------------------------------------------------------------------------------------- the clock

    /** Every burrow ticks, empty ones too, so an abandoned one can cave in: they are few (a bank, a colony), and an empty
     *  tick is one comparison. */
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(state.getValue(EGGS)>0) {
            EggClock.tick(new LevelClock.LevelEnv(level,pos,random,state.getValue(SPECIES)),new Site(level,pos,state));
            return;
        }
        var what=decay(0,state.getValue(HATCH),CLAIMED.claimed(level,pos),random.nextDouble(),random.nextDouble());
        switch(what) {
            case AGE->level.setBlock(pos,state.setValue(HATCH,state.getValue(HATCH)+1),2);
            case RESET->level.setBlock(pos,state.setValue(HATCH,USED),2);
            case COLLAPSE->level.setBlock(pos,collapsed(state),3);
            default->{}
        }
    }

    /** Where a chick of this burrow stands: at the mouth, a jittered point just outside it (or on the heap of spoil for a
     *  ground burrow), never inside the solid block. Pure over the state, so it is tested without a world. */
    public static Vec3 chickSpot(BlockPos pos,BlockState state,RandomSource random) {
        var facing=state.getValue(FACING);
        double along=random.nextDouble()-.5,lateral=(random.nextDouble()-.5)*.5;
        if(facing==Direction.UP) return new Vec3(pos.getX()+.5+along*.5,pos.getY()+1.0,pos.getZ()+.5+lateral);
        double nx=facing.getStepX(),nz=facing.getStepZ();
        // out of the face by .15 to .4, along it by up to .25 either side
        double out=.65+random.nextDouble()*.25;
        double px=pos.getX()+.5+nx*out+(nz!=0?lateral:0),pz=pos.getZ()+.5+nz*out+(nx!=0?lateral:0);
        return new Vec3(px,pos.getY()+.19,pz);
    }

    /** The burrow as a clock site. */
    static final class Site implements EggClock.Site {
        private final ServerLevel level;private final BlockPos pos;private BlockState state;
        Site(ServerLevel level,BlockPos pos,BlockState state) {this.level=level;this.pos=pos;this.state=state;}
        @Override public BirdEggs.Species species() {return state.getValue(SPECIES);}
        @Override public BirdNestBlock.Kind kind() {return BirdNestBlock.Kind.BURROW;}
        @Override public int eggs() {return state.getValue(EGGS);}
        @Override public int hatch() {return state.getValue(HATCH);}
        @Override public void setHatch(int hatch) {
            state=state.setValue(HATCH,Math.min(hatch,EggClock.VERY_CRACKED));
            level.setBlock(pos,state,2);
        }
        @Override public void empty() {
            state=withEggs(state,0);
            level.setBlock(pos,state,3);
        }
        @Override public Vec3 chickSpot(int index,RandomSource random) {return BirdBurrowBlock.chickSpot(pos,state,random);}
    }
}
