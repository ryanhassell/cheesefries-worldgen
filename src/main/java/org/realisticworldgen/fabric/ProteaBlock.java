package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R392. A king protea: the plant a player remembers a fynbos by, and the one that makes an overgrown stand visibly
 *  taller than a mature one.
 *
 *  It is a COLUMN of two or three blocks rather than one, and that is the requirement rather than decoration. A mature
 *  protea is {@link Part#BASE} with {@link Part#HEAD} on it, two blocks, head-high on a player. An old one has put a
 *  {@link Part#STEM} between them -- bare grey wood with the leaves shed off it -- so it stands three blocks and a
 *  player can see through the stand at chest height where a mature one would be solid. That is senescence drawn: the
 *  plant gets taller and emptier at the same time, which is exactly why an unburnt fynbos is a poorer place than a
 *  burnt one.
 *
 *  THE PLANT'S OWN AGE IS WHERE IT STANDS, not a counter: a two-block protea is a young-to-mature one and a
 *  three-block protea is an old one. A seedling is a base on its own; a slow random tick on the base puts the head on it,
 *  and a slower one lifts the head and puts a stem under it ({@link FynbosCycle#protea}). Nothing anywhere remembers
 *  when it was planted.
 *
 *  Fire kills a protea outright -- it is a seeder, not a sprouter: the cones hold their seed for years and let it go
 *  in the heat of the burn, which is why a young stand has protea seedlings in it and an unburnt one has none. So
 *  {@link FynbosCycle#burn} takes the whole column and leaves ash, with no rootstock, and the protea comes back as one
 *  of the seedlings the ash lets go ({@link FynbosCycle#PROTEA_SEED}). */
public final class ProteaBlock extends Block {
    public enum Part implements StringRepresentable {
        BASE,STEM,HEAD;
        @Override public String getSerializedName() {return name().toLowerCase(java.util.Locale.ROOT);}
    }
    public static final EnumProperty<Part> PART=EnumProperty.create("part",Part.class);
    private static final VoxelShape STOUT=Block.column(13,0,16),HEAD=Block.column(15,0,15);

    public ProteaBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART,Part.BASE));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(PART);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(PART)==Part.HEAD?HEAD:STOUT;
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}

    /** A base roots in the ground the ground layer roots in; a stem and a head stand on the protea below them, so a
     *  plant whose foot is taken falls whole rather than leaving a flower in the air. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=level.getBlockState(pos.below());
        if(state.getValue(PART)==Part.BASE) return FynbosPlantBlock.roots(below);
        return below.getBlock()==this&&below.getValue(PART)!=Part.HEAD;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {return state.getValue(PART)==Part.BASE;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var ground=FynbosCycle.level(level);
        if(ground!=null) FynbosCycle.protea(ground,pos,random);
    }
}
