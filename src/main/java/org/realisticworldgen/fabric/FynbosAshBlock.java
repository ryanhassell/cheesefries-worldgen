package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.shapes.EntityCollisionContext;

/** R392. Ash: what is left on the ground where a fynbos has burnt, and the block that carries the fire itself.
 *
 *  Two jobs, one block, and putting them together is deliberate rather than lazy. A burning column and a burnt column
 *  are the same square metre of ground a minute apart; a separate flame block would have meant a second set of art,
 *  a second set of rules for what it stands on, and — the real cost — a second thing that could be left behind if a
 *  chunk unloaded at the wrong moment. Here, the worst that can happen is a patch of ash that never got its scheduled
 *  tick, which settles the next time anybody looks at it.
 *
 *  BURNING. {@link #BURNING} remains for saved blocks from the retired fire implementation. Such a block can still glow,
 *  smoke and hurt an entity standing in it, but its scheduled tick only extinguishes it. Runtime ticks never ignite or
 *  spread fynbos fire.
 *
 *  WEATHERING. Ash lies in one, two or three layers depending on how much stood there, and a random tick takes a
 *  layer off it: a burn is bare and black for a season and then the ash is gone. When the last layer goes it is the
 *  fire-opened seed's moment — the one time a fynbos seed germinates — so a share of those columns come up as
 *  seedlings instead of bare ground, which is the other half of R392's regeneration and is why a young stand has
 *  plants in it that an old one does not. */
public final class FynbosAshBlock extends Block {
    public static final IntegerProperty LAYERS=IntegerProperty.create("layers",1,3);
    /** Whether the fire is still on this column. */
    public static final BooleanProperty BURNING=BooleanProperty.create("burning");
    private static final VoxelShape[] SHAPE={Block.column(16,0,2),Block.column(16,0,4),Block.column(16,0,6)};

    public FynbosAshBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1).setValue(BURNING,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(LAYERS,BURNING);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPE[state.getValue(LAYERS)-1];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    /** Anything standing in a burning column catches fire. Four seconds is enough to hurt and short enough to run out
     *  of, which is the right answer for a hazard a player walked into on purpose. */
    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,
                                          net.minecraft.world.entity.InsideBlockEffectApplier effects,boolean intersects) {
        if(!state.getValue(BURNING)||entity.fireImmune()) return;
        entity.igniteForSeconds(4);
    }

    /** Retired burning states fail safe: their scheduled tick extinguishes them without touching neighbours. */
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!state.getValue(BURNING)) return;
        level.setBlock(pos,state.setValue(BURNING,false),2);
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {return !state.getValue(BURNING);}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var ground=FynbosCycle.level(level);
        if(ground!=null) FynbosCycle.ash(ground,pos,state,random);
    }

    /** The roar of a burning column, on the client only, as vanilla's own fire makes it. The flame and the smoke are NOT
     *  drawn here: they are {@code VeldFire}'s, an atmosphere effect that bids for the one particle budget every effect in
     *  the air shares (R399), so a fire thins with the rain and the dusk instead of competing with them. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(!state.getValue(BURNING)) return;
        if(random.nextInt(24)==0)
            level.playLocalSound(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5,SoundEvents.FIRE_AMBIENT,SoundSource.BLOCKS,
                    1+random.nextFloat(),random.nextFloat()*.7F+.3F,false);
    }

    /** Light only while it is alight. */
    public static int light(BlockState state) {return state.getValue(BURNING)?11:0;}
    /** A burning column blocks nothing, but the entity context has to be honoured like any other layer block. */
    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return context instanceof EntityCollisionContext?Shapes.empty():getShape(state,level,pos,context);
    }
}
