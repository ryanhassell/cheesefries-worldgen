package org.realisticworldgen.fabric.bird;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Prediction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.function.Predicate;

/** R336, R366. A bird's nest: one block, every kind of nest, and the eggs visible in it.
 *
 *  R336 asks that a nest be "a real block in a real place chosen for the bird" and that the eggs be something "a player
 *  can see in it and take". Both of those are here and neither is a number on an entity: the {@link Kind} says what
 *  shape of nest it is, {@link #EGGS} is how many eggs are actually drawn in it, and {@link #BUILT} is how far along
 *  the building has got, because a bird that builds has to be watchable doing it.
 *
 *  ONE BLOCK AND NOT SIX. Ten more birds are queued behind the heron and they want a cup, a scrape, a stick platform,
 *  a woven purse, a tree hollow and a cliff ledge between them. Six blocks would be six registrations, six loot tables
 *  and six sets of assets, and a goal that had to know which one to place; one block with a kind on it is one of each
 *  and a parameter on the bird. The blockstate is MULTIPART, so the nest's own shape and the eggs lying in it are two
 *  models composed rather than one model per combination -- which is what keeps six kinds times five clutches times two
 *  build stages from being sixty hand-written files.
 *
 *  THERE IS NO BLOCK ENTITY, deliberately. Since BN-5 the CLOCK is the nest's own random tick ({@link EggClock}) and how
 *  far the eggs have come is the {@link #HATCH} property, so a worldgen clutch with no parent hatches, a chunk that
 *  unloads loses nothing, and the block carries only what a player can see. The one clock that is still the parent's is
 *  the emperor penguin's egg carried on its feet ({@link Kind#CARRY}), which is in no block.
 *
 *  Taking an egg is a right-click and it is NOTICED: the block records nothing, but the bird that owns the nest can
 *  see that its clutch is smaller than it left it, which is what R336 and R308 ask for. */
public final class BirdNestBlock extends Block {

    /** What shape of nest it is, and therefore where it can be and what it looks like. The three that have a bird are
     *  drawn; the other three are named so the birds queued behind the heron have their slot, and fall back to the cup
     *  until the bird that wants them arrives. */
    public enum Kind implements StringRepresentable {
        /** A woven cup of grass in a fork or a bush: most small birds. */
        CUP("cup"),
        /** A scrape of pebbles on bare ground: terns, plovers, penguins, anything of a beach or a bare flat. */
        SCRAPE("scrape"),
        /** A raft of sticks in a treetop or on a crag, added to year after year: herons, ospreys, storks. */
        PLATFORM("platform"),
        /** A purse hung off a branch tip: weavers, tailorbirds. A SITE kind only (not a value of the block property). */
        WOVEN("woven"),
        /** Inside a tree's hollow (R303): woodpeckers, robins. A SITE kind only: the hollow is another block. */
        HOLLOW("hollow"),
        /** A pale flat pad on a shelf of rock: the canyon wren's cup on a ledge. */
        LEDGE("ledge"),
        /** BN-5. A low cup pressed into the corner of a rock crevice (snow bunting); BN-8 draws it at half the cup's height. */
        CREVICE("crevice"),
        /** BN-5. A truncated mud cone with a shallow bowl on top (flamingo); BN-8 draws it from vanilla mud pixels. */
        MOUND("mound"),
        /** A tunnel in a bank or the ground (kingfisher, burrowing owl). A SITE kind only: bird_burrow (BN-8). */
        BURROW("burrow"),
        /** A saliva cup glued to a cave wall (swiftlet). A SITE kind only: wall_nest (BN-8). */
        WALL("wall"),
        /** The emperor penguin's egg carried on its feet: in no block, the ONE parent-counted clock. */
        CARRY("carry");
        private final String name;
        Kind(String name) {this.name=name;}
        @Override public String getSerializedName() {return name;}
        /** Whether this kind is a value of the bird_nest block's KIND property. */
        public boolean onBlock() {
            return switch(this) {case CUP,SCRAPE,PLATFORM,LEDGE,CREVICE,MOUND->true;default->false;};
        }
        /** Whether this kind has a model of its own (BN-8 drew CREVICE and MOUND, so every value of the property has one). */
        public boolean drawn() {return this==CUP||this==SCRAPE||this==PLATFORM||this==LEDGE||this==CREVICE||this==MOUND;}
        /** BN-5. Who counts the incubation time: CARRY is the parent, every other kind is the nest's random tick. */
        public EggClock.Clock clock() {return this==CARRY?EggClock.Clock.PARENT:EggClock.Clock.NEST;}
        /** Whether a walking animal can crush an egg here like a turtle egg (scrape, mound, crevice: on the ground). */
        public boolean trampled() {return this==SCRAPE||this==MOUND||this==CREVICE;}
    }

    public static final EnumProperty<Kind> KIND=EnumProperty.create("kind",Kind.class,Kind::onBlock);
    /** How many eggs are in it, and drawn in it. */
    public static final int CLUTCH=4;
    public static final IntegerProperty EGGS=IntegerProperty.create("eggs",0,CLUTCH);
    /** How far the building has got: a scatter of material, a shape taking form, a finished nest. A bird that builds
     *  has to be watchable building, so this is three states and not a boolean. */
    public static final int STAGES=2;
    public static final IntegerProperty BUILT=IntegerProperty.create("built",0,STAGES);
    /** R336, R337. WHOSE CLUTCH IT IS. The eggs in a nest are six texels across and a player tells a gannet's from a
     *  heron's by colour, so the species is carried here and the model is tinted by it -- one texture and one model a
     *  clutch size, rather than a texture and four models per bird. See {@link BirdEggs}. */
    public static final EnumProperty<BirdEggs.Species> SPECIES=EnumProperty.create("species",BirdEggs.Species.class,BirdEggs.Species::onNestBlock);
    /** BN-5. HOW FAR THE CLUTCH HAS COME: 0 fresh, 1 cracked, 2 very cracked, 3 nestlings (flock species only). The
     *  nest's random tick moves it ({@link EggClock}); a stage means nothing without eggs, so it resets when the last
     *  egg goes. */
    public static final IntegerProperty HATCH=IntegerProperty.create("hatch",0,EggClock.NESTLINGS);

    /** Every kind is low: a nest is a thing on a branch, not a step. The platform is the widest and the deepest. */
    private static final VoxelShape CUP_SHAPE=Block.box(3,0,3,13,5,13);
    private static final VoxelShape SCRAPE_SHAPE=Block.box(2,0,2,14,2,14);
    private static final VoxelShape PLATFORM_SHAPE=Block.box(0,0,0,16,4,16);
    private static final VoxelShape CREVICE_SHAPE=Block.box(3,0,3,13,3,13);
    private static final VoxelShape MOUND_SHAPE=Block.box(2,0,2,14,5,14);

    public BirdNestBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(KIND,Kind.CUP).setValue(EGGS,0).setValue(BUILT,STAGES)
                .setValue(SPECIES,BirdEggs.DEFAULT).setValue(HATCH,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(KIND,EGGS,BUILT,SPECIES,HATCH);
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return switch(state.getValue(KIND)) {
            case SCRAPE,LEDGE->SCRAPE_SHAPE;
            case PLATFORM->PLATFORM_SHAPE;
            case CREVICE->CREVICE_SHAPE;
            case MOUND->MOUND_SHAPE;
            default->CUP_SHAPE;
        };
    }
    /** A nest carries nothing and stops nothing: a player walks over a scrape and through a cup, and the one thing a
     *  nest must never do is hold an animal up in the air. */
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return net.minecraft.world.phys.shapes.Shapes.empty();
    }
    /** What each kind can sit on. This is the block half of "a real place chosen for the bird"; the other half, which
     *  says WHERE to look for such a place, is {@link Nests}. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        var under=level.getBlockState(below);
        return switch(state.getValue(KIND)) {
            // A purse hangs: it needs something over it and nothing under it.
            case WOVEN->level.getBlockState(pos.above()).is(net.minecraft.tags.BlockTags.LEAVES);
            // Player-built branches work too, including persistent leaves and horizontal logs.
            case CUP,PLATFORM->under.is(net.minecraft.tags.BlockTags.LEAVES)||under.is(net.minecraft.tags.BlockTags.LOGS)
                    ||under.isFaceSturdy(level,below,Direction.UP);
            default->under.isFaceSturdy(level,below,Direction.UP)||under.is(net.minecraft.tags.BlockTags.LEAVES);
        };
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,net.minecraft.world.level.ScheduledTickAccess ticks,
                                               BlockPos pos,Direction direction,BlockPos neighbourPos,BlockState neighbour,
                                               net.minecraft.util.RandomSource random) {
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        // A nest a player places is an empty finished one; the eggs are the bird's business.
        return defaultBlockState().setValue(EGGS,0).setValue(BUILT,STAGES).setValue(HATCH,0);
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}

    // Callbacks can still hold an earlier clutch. Only a successful server write earns an item or costs one.
    static boolean commit(BlockState current,BlockState expected,BlockState next,Predicate<BlockState> write) {
        return current==expected&&next!=null&&next!=expected&&write.test(next);
    }
    private static boolean replace(Level level,BlockPos pos,BlockState state,BlockState next,int flags) {
        return level.hasChunkAt(pos)&&commit(level.getBlockState(pos),state,next,value->level.setBlock(pos,value,flags));
    }
    /** Taking an egg out, one at a time, with an empty hand, or the whole clutch crouching. The CRACK STAGE stays on
     *  the eggs that are left (a stage means nothing on an empty nest, so the last egg resets it). */
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        int eggs=state.getValue(EGGS);
        if(eggs<=0) return InteractionResult.PASS;
        if(level instanceof ServerLevel server) {
            // Nestlings are not eggs: a hand in the nest takes nothing from them.
            if(state.getValue(HATCH)==EggClock.NESTLINGS) return InteractionResult.SUCCESS;
            if(!NestEggInteraction.canEdit(server,pos,player)) return InteractionResult.FAIL;
            int take=player.isShiftKeyDown()?eggs:1;
            var clutch=BirdEggs.egg(state.getValue(SPECIES));
            clutch.setCount(take);
            if(!replace(server,pos,state,withEggs(state,eggs-take),3)) return InteractionResult.FAIL;
            // A withdrawal is an inventory transfer even with block drops disabled. Only overflow drops.
            player.getInventory().placeItemBackInInventory(clutch,true,Prediction.SERVER_ONLY);
            level.playSound(null,pos,SoundEvents.TURTLE_EGG_CRACK,SoundSource.BLOCKS,.6F,1.4F);
            level.gameEvent(player,net.minecraft.world.level.gameevent.GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    /** An egg put back into a nest with room in it. An empty nest becomes whoever is laid in it first; a clutch already
     *  begun takes only its own species' eggs, and keeps its crack stage. A species this block does not carry, or a
     *  nest of nestlings, takes none. */
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player player,
                                                    InteractionHand hand,BlockHitResult hit) {
        // Vanilla tries the empty-hand action after the default main-hand result. Do not turn a deposit into a take.
        if(hand==InteractionHand.MAIN_HAND&&stack.isEmpty()&&player!=null&&player.getOffhandItem().is(BirdContent.BIRD_EGG))
            return InteractionResult.PASS;
        if(!stack.is(BirdContent.BIRD_EGG))
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        var species=BirdEggs.speciesOf(stack);
        if(!finished(state)||state.getValue(EGGS)>=CLUTCH||!fits(state,species)) return InteractionResult.FAIL;
        if(level instanceof ServerLevel server) {
            if(!NestEggInteraction.canDeposit(server,pos,player,hand,stack)||!tryLay(server,pos,state,species))
                return InteractionResult.FAIL;
            if(!player.getAbilities().instabuild) stack.shrink(1);
            level.gameEvent(player,net.minecraft.world.level.gameevent.GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    /** Whether an egg of this species can be laid into this nest by a hand: the block carries the species, it is not
     *  hatching nestlings, and it is empty or the same species'. */
    public static boolean fits(BlockState state,BirdEggs.Species species) {
        if(species==BirdEggs.Species.OSTRICH&&state.getValue(KIND)!=Kind.SCRAPE) return false;
        if(species.inHollow()&&species.cupNester()&&state.getValue(KIND)!=Kind.CUP) return false;
        if(!species.onNestBlock()||state.getValue(HATCH)==EggClock.NESTLINGS) return false;
        return state.getValue(EGGS)==0||state.getValue(SPECIES)==species;
    }
    /** The nest itself is soft and instantly broken; what falls out of it is in the loot table. */
    public static boolean empty(BlockState state) {return state.getValue(EGGS)==0;}
    public static boolean finished(BlockState state) {return state.getValue(BUILT)>=STAGES;}
    /** The same nest with a different number of eggs: the crack stage is kept, except that none left means none to crack. */
    public static BlockState withEggs(BlockState state,int eggs) {
        int n=Math.max(0,Math.min(CLUTCH,eggs));
        var next=state.setValue(EGGS,n);
        return n==0?next.setValue(HATCH,0):next;
    }
    /** Lay one more egg in a nest, or nothing if it is full. The species is the LAYER's, and an empty nest takes it: a
     *  nest holds whatever built it, and a clutch is one bird's. A FRESH clutch (0 to 1 eggs) starts at HATCH 0; adding
     *  to a clutch never resets its stage. A species this block does not carry is not laid. */
    public static void lay(ServerLevel level,BlockPos pos,BlockState state,BirdEggs.Species species) {
        tryLay(level,pos,state,species);
    }
    private static boolean tryLay(ServerLevel level,BlockPos pos,BlockState state,BirdEggs.Species species) {
        if(!replace(level,pos,state,laid(state,species),3)) return false;
        level.playSound(null,pos,SoundEvents.CHICKEN_EGG,SoundSource.BLOCKS,.5F,1.3F);
        return true;
    }
    /** The state after one more egg of this species, or null when it cannot be laid (full, nestlings, a species this
     *  block does not carry, or another bird's clutch). Pure: the first egg of a clutch resets the stage to 0. */
    public static BlockState laid(BlockState state,BirdEggs.Species species) {
        int eggs=state.getValue(EGGS);
        if(eggs>=CLUTCH||!fits(state,species)) return null;
        if(eggs==0) return state.setValue(EGGS,1).setValue(SPECIES,species).setValue(HATCH,0);
        return species==state.getValue(SPECIES)?state.setValue(EGGS,eggs+1):null;
    }

    // ---------------------------------------------------------------- BN-5: the clock and the trampling

    /** Only a nest that holds eggs or nestlings is ticked at all, so an empty nest costs nothing. */
    @Override protected boolean isRandomlyTicking(BlockState state) {return state.getValue(EGGS)>0;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,net.minecraft.util.RandomSource random) {
        if(level.hasChunkAt(pos)&&level.getBlockState(pos)==state) LevelClock.tick(level,pos,state,random);
    }
    /** A walking animal can crush an egg on the ground kinds, as it can a turtle egg: a fall (chance .3) or a step (1 in
     *  100 a tick). Birds, small things and a sneaking player never do. */
    @Override public void fallOn(Level level,BlockState state,BlockPos pos,net.minecraft.world.entity.Entity entity,double fall) {
        if(crushes(state,level,pos,entity)&&level.getRandom().nextFloat()<.3F) crush(level,pos,state,entity);
        super.fallOn(level,state,pos,entity,fall);
    }
    @Override public void stepOn(Level level,BlockPos pos,BlockState state,net.minecraft.world.entity.Entity entity) {
        if(crushes(state,level,pos,entity)&&level.getRandom().nextInt(100)==0) crush(level,pos,state,entity);
        super.stepOn(level,pos,state,entity);
    }
    /** Estimate at the entity's position for callers without the nest coordinates. */
    public static boolean crushes(BlockState state,Level level,net.minecraft.world.entity.Entity entity) {
        return entity!=null&&crushes(state,level,entity.blockPosition(),entity);
    }
    private static boolean crushes(BlockState state,Level level,BlockPos pos,net.minecraft.world.entity.Entity entity) {
        if(!(level instanceof ServerLevel server)||!state.getValue(KIND).trampled()||state.getValue(EGGS)<=0) return false;
        if(state.getValue(HATCH)==EggClock.NESTLINGS) return false;
        if(!(entity instanceof net.minecraft.world.entity.LivingEntity)||entity instanceof BirdBehaviour.Nester) return false;
        if(entity.getBbWidth()<.5F) return false;
        if(state.getValue(SPECIES)==BirdEggs.Species.OSTRICH&&entity instanceof OstrichClutch.Bird) return false;
        // Match turtle egg protection at the nest, even if the player stands across the spawn boundary.
        if(entity instanceof Player player)
            return !player.isShiftKeyDown()&&!server.getServer().isUnderSpawnProtection(server,pos,player);
        return server.getGameRules().get(GameRules.MOB_GRIEFING);
    }
    private static void crush(Level level,BlockPos pos,BlockState state,net.minecraft.world.entity.Entity entity) {
        if(!replace(level,pos,state,withEggs(state,state.getValue(EGGS)-1),2)) return;
        level.playSound(null,pos,SoundEvents.TURTLE_EGG_BREAK,SoundSource.BLOCKS,.7F,.9F+level.getRandom().nextFloat()*.2F);
        level.levelEvent(2001,pos,Block.getId(Blocks.TURTLE_EGG.defaultBlockState()));
        level.gameEvent(net.minecraft.world.level.gameevent.GameEvent.BLOCK_DESTROY,pos,
                net.minecraft.world.level.gameevent.GameEvent.Context.of(entity,state));
    }
    /** One stage further along the building. */
    public static void build(ServerLevel level,BlockPos pos,BlockState state) {
        int built=state.getValue(BUILT);
        if(built>=STAGES||!replace(level,pos,state,state.setValue(BUILT,built+1),3)) return;
        MaterialSounds.get(level,BlockSoundSets.AZALEA_LEAVES).placeSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.5F,1.1F));
    }
    /** R362. ONE STAGE TAKEN OUT OF IT, which is the other half of a nest made of things that can be carried: what a
     *  penguin steals from its neighbour has to come from somewhere, and a theft that cost the victim nothing would
     *  be a decoration. Returns whether there was anything left to take. */
    public static boolean unbuild(ServerLevel level,BlockPos pos,BlockState state) {
        int built=state.getValue(BUILT);
        if(built<=0||!replace(level,pos,state,state.setValue(BUILT,built-1),3)) return false;
        MaterialSounds.get(level,BlockSoundSets.STONE).placeSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.4F,1.5F));
        return true;
    }
}
