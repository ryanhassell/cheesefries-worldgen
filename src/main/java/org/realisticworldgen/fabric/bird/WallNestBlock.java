package org.realisticworldgen.fabric.bird;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** BN-8. THE WALL CUP: the cave swiftlet's saliva nest, a pale half cup glued to a cave wall.
 *
 *  {@link #FACING} names the WALL it is glued to (the block at {@code pos.relative(FACING)}), which is the face the
 *  cup needs to be sturdy; it pops off when that wall goes. {@link #EGGS} 0..2 (a swiftlet lays two), {@link #BUILT}
 *  0..2 (a half cup is two plates; the bird glues it up), {@link #HATCH} 0..3: the swiftlet is a NESTLINGS species, so
 *  HATCH 3 draws the nestlings in the cup and the next passes fledge them into the flock ({@link EggClock}).
 *
 *  4 x 3 x 3 x 4 = 144 states (a test holds it to the number). No block entity: the clock is the random tick, and only a
 *  cup with eggs or nestlings in it ticks, so an empty one costs nothing. */
public final class WallNestBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final int CLUTCH=2;
    public static final IntegerProperty EGGS=IntegerProperty.create("eggs",0,CLUTCH);
    public static final IntegerProperty BUILT=BirdNestBlock.BUILT;
    public static final IntegerProperty HATCH=BirdNestBlock.HATCH;
    /** The only bird that glues a cup to a wall. */
    public static final BirdEggs.Species SPECIES=BirdEggs.Species.CAVE_SWIFTLET;

    private static final VoxelShape NORTH=Block.box(3,3,0,13,7,6.5),SOUTH=Block.box(3,3,9.5,13,7,16),
            WEST=Block.box(0,3,3,6.5,7,13),EAST=Block.box(9.5,3,3,16,7,13);

    public WallNestBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(EGGS,0)
                .setValue(BUILT,BirdNestBlock.STAGES).setValue(HATCH,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,EGGS,BUILT,HATCH);
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return switch(state.getValue(FACING)) {case SOUTH->SOUTH;case WEST->WEST;case EAST->EAST;default->NORTH;};
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));
    }
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}

    // ------------------------------------------------------------------------------------- the wall it is glued to

    /** Whether the wall in this direction is sturdy where the cup touches it. Pure over the level, so it is tested. */
    public static boolean survives(BlockGetter level,BlockPos pos,Direction wall) {
        var at=pos.relative(wall);
        return level.getBlockState(at).isFaceSturdy(level,at,wall.getOpposite());
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return survives(level,pos,state.getValue(FACING));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==state.getValue(FACING)&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState():state;
    }
    /** Placed by hand against a wall: glued to the face clicked, an empty finished cup (the eggs are the bird's business). */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        for(var look:context.getNearestLookingDirections()) {
            if(look.getAxis().isVertical()) continue;
            var state=defaultBlockState().setValue(FACING,look).setValue(EGGS,0).setValue(BUILT,BirdNestBlock.STAGES).setValue(HATCH,0);
            if(state.canSurvive(context.getLevel(),context.getClickedPos())) return state;
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------- eggs in and out
    public static boolean finished(BlockState state) {return state.getValue(BUILT)>=BirdNestBlock.STAGES;}
    /** The same cup with a different number of eggs; the stage stays on the eggs left, none left means none to crack. */
    public static BlockState withEggs(BlockState state,int eggs) {
        int n=Math.max(0,Math.min(CLUTCH,eggs));
        var next=state.setValue(EGGS,n);
        return n==0?next.setValue(HATCH,0):next;
    }
    /** One more swiftlet egg, or null when it cannot be laid (full, nestlings in it, another bird's egg). */
    public static BlockState laid(BlockState state,BirdEggs.Species species) {
        int eggs=state.getValue(EGGS);
        if(species!=SPECIES||eggs>=CLUTCH||state.getValue(HATCH)==EggClock.NESTLINGS) return null;
        return eggs==0?state.setValue(EGGS,1).setValue(HATCH,0):state.setValue(EGGS,eggs+1);
    }
    public static boolean fits(BlockState state,BirdEggs.Species species) {return finished(state)&&laid(state,species)!=null;}

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        int eggs=state.getValue(EGGS);
        if(eggs<=0) return InteractionResult.PASS;
        if(level instanceof ServerLevel server) {
            // Nestlings are not eggs: a hand in the cup takes nothing from them.
            if(state.getValue(HATCH)==EggClock.NESTLINGS) return InteractionResult.SUCCESS;
            if(!NestEggInteraction.canEdit(server,pos,player)) return InteractionResult.FAIL;
            int take=player.isShiftKeyDown()?eggs:1;
            // Only pay out eggs that were removed from this clutch.
            if(!level.isLoaded(pos)||level.getBlockState(pos)!=state) return InteractionResult.FAIL;
            if(!level.setBlock(pos,withEggs(state,eggs-take),3)) return InteractionResult.FAIL;
            NestEggInteraction.give(player.getInventory(),BirdEggs.egg(SPECIES),take);
            level.playSound(null,pos,SoundEvents.TURTLE_EGG_CRACK,SoundSource.BLOCKS,.6F,1.4F);
            level.gameEvent(player,net.minecraft.world.level.gameevent.GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player player,
                                                    InteractionHand hand,BlockHitResult hit) {
        if(!stack.is(BirdContent.BIRD_EGG)||!fits(state,BirdEggs.speciesOf(stack)))
            return NestEggInteraction.fallback(hand,stack,player);
        if(level instanceof ServerLevel server) {
            if(!server.isLoaded(pos)||server.getBlockState(pos)!=state
                    ||!NestEggInteraction.canDeposit(server,pos,player,hand,stack)) return InteractionResult.FAIL;
            if(!server.setBlock(pos,laid(state,BirdEggs.speciesOf(stack)),3)) return InteractionResult.FAIL;
            server.playSound(null,pos,SoundEvents.CHICKEN_EGG,SoundSource.BLOCKS,.5F,1.3F);
            if(!player.getAbilities().instabuild) stack.shrink(1);
            level.gameEvent(player,net.minecraft.world.level.gameevent.GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    /** Mined: the loot table drops the cup; eggs (not nestlings) are handed back. */
    @Override protected void spawnAfterBreak(BlockState state,ServerLevel level,BlockPos pos,ItemStack tool,boolean dropExperience,net.minecraft.world.entity.Entity breaker) {
        super.spawnAfterBreak(state,level,pos,tool,dropExperience,breaker);
        if(state.getValue(HATCH)==EggClock.NESTLINGS) return;
        for(int i=0;i<state.getValue(EGGS);i++) popResource(level,pos,BirdEggs.egg(SPECIES));
    }
    /** One stage further along the gluing. */
    public static void build(ServerLevel level,BlockPos pos,BlockState state) {
        int built=state.getValue(BUILT);
        if(built>=BirdNestBlock.STAGES) return;
        level.setBlock(pos,state.setValue(BUILT,built+1),3);
        MaterialSounds.get(level,BlockSoundSets.AZALEA_LEAVES).placeSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.5F,1.1F));
    }

    // ---------------------------------------------------------------------------------------------- the clock
    @Override protected boolean isRandomlyTicking(BlockState state) {return state.getValue(EGGS)>0;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        EggClock.tick(new LevelClock.LevelEnv(level,pos,random,SPECIES),new Site(level,pos,state));
    }

    /** The point in the cup a nestling (or a chick, were one ever born here) stands: on its floor, a jittered spot in the
     *  open half, away from the wall. */
    public static Vec3 chickSpot(BlockPos pos,BlockState state,RandomSource random) {
        var wall=state.getValue(FACING);
        double away=.3+random.nextDouble()*.15,across=(random.nextDouble()-.5)*.4;
        double x=pos.getX()+.5-wall.getStepX()*away+(wall.getStepZ()!=0?across:0);
        double z=pos.getZ()+.5-wall.getStepZ()*away+(wall.getStepX()!=0?across:0);
        return new Vec3(x,pos.getY()+.3,z);
    }

    /** The cup as a clock site. */
    static final class Site implements EggClock.Site {
        private final ServerLevel level;private final BlockPos pos;private BlockState state;
        Site(ServerLevel level,BlockPos pos,BlockState state) {this.level=level;this.pos=pos;this.state=state;}
        @Override public BirdEggs.Species species() {return SPECIES;}
        @Override public BirdNestBlock.Kind kind() {return BirdNestBlock.Kind.WALL;}
        @Override public int eggs() {return state.getValue(EGGS);}
        @Override public int hatch() {return state.getValue(HATCH);}
        @Override public void setHatch(int hatch) {
            state=state.setValue(HATCH,hatch);
            level.setBlock(pos,state,2);
        }
        @Override public void empty() {
            state=withEggs(state,0);
            level.setBlock(pos,state,3);
        }
        @Override public Vec3 chickSpot(int index,RandomSource random) {return WallNestBlock.chickSpot(pos,state,random);}
    }
}
