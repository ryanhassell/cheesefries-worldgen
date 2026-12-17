package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R392. A restio or an erica: the two plants that make up the ground layer of a fynbos, and between them nearly all
 *  of what a player walks through. One class, two registrations, because the two differ in exactly two things -- what
 *  they look like, which is their models, and what a fire leaves of them, which is {@link #sprouter}.
 *
 *  {@link #AGE} IS THE FIRE CYCLE, WRITTEN INTO THE WORLD. R392 asks for young, mature and overgrown stages a player
 *  can tell apart, and asks for them to be readable from the block world rather than from a counter somewhere: so they
 *  ARE the block world. Age 0 is a plant two or three years out of a burn, 1 is the closed stand of the next decade, 2
 *  is the overgrown thicket after that, and each is a different model, a different height and a different colour. The
 *  plant advances its own age on a random tick ({@link FynbosCycle#GROW_ODDS}), so young ground grows through all three
 *  states on its own with nothing keeping track of it. Break the plants and the record is gone, which
 *  is correct: the record was the plants.
 *
 *  A grown plant also thickens the stand beside it, onto ground the rule says is fynbos only, and an overgrown one lays
 *  leaf litter -- the fuel an unburnt fynbos piles up. All of that is {@link FynbosCycle#plant}, which an in-memory test
 *  runs too; this block only hands it the level. */
public class FynbosPlantBlock extends Block {
    /** How long since this plant last burnt: 0 young, 1 mature, 2 overgrown. */
    public static final IntegerProperty AGE=IntegerProperty.create("age",0,2);
    public static final int OLDEST=2;
    private static final VoxelShape SHAPE=Block.column(14,0,14);

    /** Whether this plant survives a fire underground and comes back from its own rootstock. Half the Cape flora does
     *  and the other half is killed outright and returns only from seed the fire opened; the ericas here are the
     *  sprouters and the restios the seeders, so a fresh burn carries both a scatter of stumps with green on them and
     *  a scatter of seedlings coming up out of the ash, which is what a real one looks like. */
    public final boolean sprouter;

    public FynbosPlantBlock(Properties properties,boolean sprouter) {
        super(properties);this.sprouter=sprouter;
        registerDefaultState(stateDefinition.any().setValue(AGE,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(AGE);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}

    /** Ground a fynbos plant roots in: the leached grey podzol and the bleached sand the surface pass lays on a
     *  shrubland, the coarse grit under them, a burl, and everything vanilla's own plants accept. Never on the ash of a
     *  fresh burn -- a seedling comes up where the ash WAS, as it weathers away, which is {@link FynbosCycle#ash}. */
    public static boolean roots(BlockState below) {
        // The fynbos's own ground first, by identity, which is also what the surface pass lays and so the common case;
        // the tag probes only after it.
        return below.is(Blocks.PODZOL)||below.is(Blocks.COARSE_DIRT)||below.is(FynbosContent.ROOTSTOCK)
                ||below.is(BlockTags.SAND)||below.is(BlockTags.SUPPORTS_VEGETATION);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {return roots(level.getBlockState(pos.below()));}
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var ground=FynbosCycle.level(level);
        if(ground!=null) FynbosCycle.plant(ground,pos,state,random);
    }
}
