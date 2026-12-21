package org.realisticworldgen.fabric;

import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R397, R225. THE REDD: the nest a salmon cut, and what became of it.
 *
 *  R397 asks for the thing a player finds rather than the thing that happened: "a pale oval of cleaned, turned gravel
 *  in the bed of a headwater reach, unmistakable against the silted gravel round it, with the eggs lying in it --
 *  orange, visible in clear shallow water, and A FEW OF THEM SHOWING BETWEEN THE STONES rather than a heap on top,
 *  because a redd is DUG, not laid."
 *
 *  So this is not frogspawn. Frogspawn is a raft laid on the surface; a redd is a hole beaten in the bed with the fish
 *  on her side, the eggs dropped into it and the gravel she moved pushed back over them. Two things follow, and they
 *  are the whole of the block:
 *
 *  <ul>
 *  <li>IT IS THE BED. It replaces a block of gravel rather than sitting on one, and it is not a full cube: a
 *      {@link Part#PIT} stands {@link #PIT_TOP} high and a {@link Part#TAIL} {@link #TAIL_TOP}, so a nest reads from
 *      the bank as a hollow with a mound just below it -- which is exactly what a redd looks like from a bank, and is
 *      the only part of it visible from any distance at all.</li>
 *  <li>IT IS TWO BLOCKS AT LEAST. {@link Redds#cut} lays the pit at the head and the mound DOWN THE FLOW from it, so
 *      the nest is oriented by its own river. The eggs are in the mound, because that is where the fish put them.</li>
 *  </ul>
 *
 *  <h2>Its life</h2>
 *  {@link Stage} is the whole of it and it runs one way: FRESH (the eggs orange and new) to EYED (the eyes showing
 *  through the shell, which is the stage a real egg survives being moved at) to ALEVIN (hatched, still in the gravel,
 *  still carrying the yolk) to EMPTY (the fry have gone and what is left is the turned gravel). Every step is a random
 *  tick, so a nest costs nothing at all until a player is standing near it, and a player who marks one and comes back
 *  finds it changed -- which is R397's own test of the feature.
 *
 *  SILTED is not on that line and cannot be left. R397: a redd in still or muddy water does not hatch. That failure
 *  has to be SEEN rather than waited out, so it is its own stage with its own face -- the gravel packed grey, the eggs
 *  gone opaque and white, which is exactly what a dead salmon egg does -- and it never comes back.
 *
 *  <h2>Taking it</h2>
 *  The eggs are food and the best bait in the game ({@link WorldgenContent#SALMON_ROE}), and R397 asks that taking
 *  them "feel like taking something". It does: breaking the mound throws the silt up, collapses the pit above it
 *  ({@link Redds#collapse}) and ends the nest, so the fry that would have come out of it do not. A player can have the
 *  roe or the fish, and not both. */
public final class ReddBlock extends Block implements SimpleWaterloggedBlock {

    /** Which half of the nest this is. The hollow the fish beat, and the mound of the gravel she moved. */
    public enum Part implements StringRepresentable {
        PIT("pit"),TAIL("tail");
        private final String name;
        Part(String name) {this.name=name;}
        @Override public String getSerializedName() {return name;}
    }

    /** What is in the mound. One way only, except that anything may be smothered. */
    public enum Stage implements StringRepresentable {
        FRESH("fresh"),EYED("eyed"),ALEVIN("alevin"),EMPTY("empty"),SILTED("silted");
        private final String name;
        Stage(String name) {this.name=name;}
        @Override public String getSerializedName() {return name;}
        /** Whether there is anything in the gravel worth eating or worth hatching. */
        public boolean alive() {return this==FRESH||this==EYED||this==ALEVIN;}
    }

    public static final EnumProperty<Part> PART=EnumProperty.create("part",Part.class);
    public static final EnumProperty<Stage> STAGE=EnumProperty.create("stage",Stage.class);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;

    /** How high each half stands, in sixteenths. The pit is a hollow in the bed and the mound stands nearly proud of
     *  it: three sixteenths between them, which at a metre a block is a redd's own relief and reads from the bank. */
    public static final int PIT_TOP=12,TAIL_TOP=15;
    private static final VoxelShape PIT_SHAPE=Block.column(16,0,PIT_TOP),TAIL_SHAPE=Block.column(16,0,TAIL_TOP);

    /** One random tick in this many moves a nest on a stage. At vanilla's random tick speed a block is ticked about once
     *  every sixty-eight seconds, so this is about TEN MINUTES a stage in a loaded chunk -- half an hour from fresh eggs
     *  to fry -- and nothing at all when nobody is near, so a nest is something a player MARKS and COMES BACK TO rather
     *  than something they watch. Each block of a mound keeps its own clock, so a nest hatches a block at a time. */
    public static final int STEP_ODDS=9;
    /** And one in this many takes a spent or a dead nest back to plain gravel: about half an hour loaded. Slower than a
     *  stage, because the mark of a run outlasts the run, which is the whole reason R397 wants it in the bed. */
    public static final int FADE_ODDS=26;
    /** How many fry come out of one mound. A real redd is thousands of eggs and a handful of survivors; these are the
     *  survivors, because the game counts entities and the river does not. */
    public static final int FRY_FEWEST=2,FRY_MOST=4;

    public ReddBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART,Part.TAIL)
                .setValue(STAGE,Stage.FRESH).setValue(WATERLOGGED,true));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(PART,STAGE,WATERLOGGED);
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(PART)==Part.PIT?PIT_SHAPE:TAIL_SHAPE;
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}

    /** It is a bed block, so it waterlogs and is placed waterlogged: a redd out of water is not a redd. */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var fluid=context.getLevel().getFluidState(context.getClickedPos());
        return defaultBlockState().setValue(WATERLOGGED,fluid.isSourceOfType(Fluids.WATER));
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    /** Nothing floats. Mine the bed out from under a nest and the gravel it was cut in is what is left, which then
     *  falls the way any gravel does. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return !level.getBlockState(pos.below()).isAir();
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(!state.canSurvive(level,pos)) return Blocks.GRAVEL.defaultBlockState();
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    // ---------------------------------------------------------------- the life

    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var stage=state.getValue(STAGE);
        if(state.getValue(PART)==Part.PIT) {pit(state,level,pos,random);return;}
        // A spent nest and a dead one both go back to gravel in the end, and only then.
        if(!stage.alive()) {
            if(random.nextInt(FADE_ODDS)==0) level.setBlock(pos,Blocks.GRAVEL.defaultBlockState(),3);
            return;
        }
        // Silt kills it, and it is asked BEFORE the stage moves on, so a nest that was smothered this morning never
        // reaches the next stage at all. R397: "a redd in still or muddy water does not hatch".
        if(Redds.smothered(level,pos)) {
            level.setBlock(pos,state.setValue(STAGE,Stage.SILTED),3);
            MaterialSounds.get(level,BlockSoundSets.MUD).placeSound().ifPresent(sound->
                    level.playSound(null,pos,sound,SoundSource.BLOCKS,.35F,.7F));
            return;
        }
        if(random.nextInt(STEP_ODDS)!=0) return;
        switch(stage) {
            case FRESH->level.setBlock(pos,state.setValue(STAGE,Stage.EYED),3);
            case EYED->level.setBlock(pos,state.setValue(STAGE,Stage.ALEVIN),3);
            case ALEVIN->{
                level.setBlock(pos,state.setValue(STAGE,Stage.EMPTY),3);
                hatch(level,pos,random);
            }
            default->{}
        }
    }

    /** THE PIT FOLLOWS ITS MOUND. It holds no eggs, so it has no life of its own to run -- and a first version gave it
     *  the spent nest's, which faded it back to gravel in about the time the eggs below it take to hatch, so half the
     *  nests a player came back to were a mound with no hollow above it, and no pit ever silted. Now: while the mound
     *  beside it has live eggs the pit stays, and goes SILTED when the water over the nest is smothered, so a dead nest
     *  is dead at both ends; once the mound is spent or dead, the pit fades on the same odds it does. */
    private static void pit(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        boolean live=false;
        for(var direction:Direction.Plane.HORIZONTAL) for(int dy=-1;dy<=1&&!live;dy++) {
            var near=level.getBlockState(pos.offset(direction.getStepX(),dy,direction.getStepZ()));
            live=holdsEggs(near);
        }
        if(live) {
            if(state.getValue(STAGE)!=Stage.SILTED&&Redds.smothered(level,pos))
                level.setBlock(pos,state.setValue(STAGE,Stage.SILTED),3);
            return;
        }
        if(random.nextInt(FADE_ODDS)==0) level.setBlock(pos,Blocks.GRAVEL.defaultBlockState(),3);
    }

    /** What comes out of the gravel. R397 asks for FRY -- "fry that hang in the shallow slack water at the bank before
     *  dropping downstream" -- and R335 forbids a second copy of a mob, so these are vanilla's own salmon at its own
     *  SMALL size, tagged as fry and carrying {@link org.realisticworldgen.fabric.mob.FryGoal}, which is what makes
     *  them behave like fry rather than like adults with the scale turned down. */
    private static void hatch(ServerLevel level,BlockPos pos,RandomSource random) {
        int many=FRY_FEWEST+random.nextInt(FRY_MOST-FRY_FEWEST+1);
        for(int i=0;i<many;i++) {
            var fry=EntityTypes.SALMON.create(level,EntitySpawnReason.TRIGGERED);
            if(fry==null) return;
            fry.snapTo(pos.getX()+.2+random.nextDouble()*.6,pos.getY()+1.1,
                    pos.getZ()+.2+random.nextDouble()*.6,random.nextFloat()*360,0);
            org.realisticworldgen.fabric.mob.FryGoal.makeFry(fry);
            level.addFreshEntity(fry);
        }
        level.levelEvent(2001,pos,Block.getId(Blocks.GRAVEL.defaultBlockState()));
    }

    // ---------------------------------------------------------------- what it is to everything else

    /** Whether this block still has eggs in it: a mound, not a pit, and not spent or dead. What a predator asks and
     *  what the loot table drops on. */
    public static boolean holdsEggs(BlockState state) {
        return state.is(WorldgenContent.REDD)&&state.getValue(PART)==Part.TAIL&&state.getValue(STAGE).alive();
    }

    /** A bear or a heron has turned it over. The eggs are gone and the nest is finished -- the pit above it collapses
     *  too, because a redd a predator has worked is not half a redd. */
    public static void turnOver(ServerLevel level,BlockPos pos) {
        tryTurnOver(level,pos);
    }

    static boolean tryTurnOver(ServerLevel level,BlockPos pos) {
        if(!level.getGameRules().get(GameRules.MOB_GRIEFING)||!level.isLoaded(pos)) return false;
        var state=level.getBlockState(pos);
        if(!holdsEggs(state)||!level.setBlock(pos,state.setValue(STAGE,Stage.EMPTY),3)) return false;
        Redds.collapse(level,pos);
        level.levelEvent(2001,pos,Block.getId(Blocks.GRAVEL.defaultBlockState()));
        MaterialSounds.get(level,BlockSoundSets.GRAVEL).breakSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.5F,.9F));
        return true;
    }

    /** Read the gravel without disturbing it. Leave both item interactions (including an offhand bucket) alone. */
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        if(!player.isAlive()||player.isSpectator()||!player.getMainHandItem().isEmpty()||!player.getOffhandItem().isEmpty())
            return InteractionResult.PASS;
        if(level instanceof ServerLevel server)
            player.sendOverlayMessage(inspection(state.getValue(PART),state.getValue(STAGE),()->Redds.guarded(server,pos)));
        return InteractionResult.SUCCESS;
    }

    /** The hollow has its own clock and never holds roe. Each mound block can hatch independently.
     *  Ask the same question as a predator only when the clicked gravel still holds a brood. */
    static Component inspection(Part part,Stage stage,BooleanSupplier guarded) {
        String key="message.realistic_worldgen.redd.";
        if(part==Part.PIT) return Component.translatable(key+"pit");
        var reading=Component.translatable(key+stage.getSerializedName());
        return stage.alive()&&guarded.getAsBoolean()?Component.translatable(key+"guarded",reading):reading;
    }

    /** R397: "breaking one must feel like taking something". It does. The silt goes up, the pit at the head of the
     *  nest collapses with it, and the fry that were in the gravel are not born. The roe is in the loot table; this is
     *  the cost of it. */
    @Override public BlockState playerWillDestroy(Level level,BlockPos pos,BlockState state,Player player) {
        if(level instanceof ServerLevel server&&state.getValue(PART)==Part.TAIL) {
            if(state.getValue(STAGE).alive())
                server.sendParticles(new net.minecraft.core.particles.BlockParticleOption(
                                net.minecraft.core.particles.ParticleTypes.BLOCK,Blocks.MUD.defaultBlockState()),
                        pos.getX()+.5,pos.getY()+1.1,pos.getZ()+.5,14,.35,.2,.35,.01);
            Redds.collapse(server,pos);
        }
        return super.playerWillDestroy(level,pos,state,player);
    }

    /** The silt lifting off a dying nest, and the one thing that says from the bank that it IS dying rather than
     *  simply slow. Client side, and only where a player is already looking at the block. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(state.getValue(STAGE)!=Stage.SILTED||random.nextInt(5)!=0) return;
        Redds.siltPlume(level,pos,random);
    }
}
