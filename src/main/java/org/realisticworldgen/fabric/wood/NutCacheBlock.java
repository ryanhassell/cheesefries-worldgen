package org.realisticworldgen.fabric.wood;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.fabric.bird.BirdSeason;

/** R306. A SQUIRREL'S CACHE: one nut, pushed into the ground and patted over, and the one thing in this mod that plants
 *  a wood.
 *
 *  R306 is a scatter-hoarder's year in three sentences, and all three are this block:
 *  <ol>
 *  <li>"It buries nuts one at a time across a wide scatter of ground". One block is one nut, put in by the squirrel with
 *      its forepaws, a small patch of turned earth with the top of the nut showing -- findable by a player who looks at the
 *      ground under nut trees in autumn, and gone from sight under a fall of snow.</li>
 *  <li>"In winter it digs them up again -- but not all of them". The squirrel remembers where it put them, and forgets
 *      some. This block does not remember anything: it simply stays until it is dug up.</li>
 *  <li>"The ones it forgets come up as saplings, so a wood that carries squirrels seeds itself where they cached." A
 *      cache still in the ground comes up in SPRING as the tree its nut came from -- an acorn as an oak, a cone's seed as
 *      a spruce -- and one that does not come up rots away. So a wood with squirrels in it grows saplings in the places
 *      squirrels chose, which is exactly where real oaks come from.</li>
 *  </ol>
 *
 *  "Its caches are findable and can be robbed": breaking it or reaching in with an empty hand gives the nut, and any
 *  squirrel that comes across one that is not its own digs it up and eats it.
 *
 *  The growing is a RANDOM TICK, asked of the season once, and nothing else: no squirrel has to be alive, loaded or even
 *  still in the world for the wood it planted to grow. */
public final class NutCacheBlock extends Block {
    public static final EnumProperty<Wood.Nut> NUT=EnumProperty.create("nut",Wood.Nut.class);
    private static final VoxelShape SHAPE=Block.box(4,0,4,12,2,12);
    /** Of the random ticks a buried nut gets in spring, how many it comes up on; and the same outside spring, which is
     *  much smaller and not zero, because a nut cached early does sometimes come up the same year. A random tick reaches a
     *  given block about once every seventy seconds, so a spring cache comes up within a quarter of an hour and one
     *  cached in autumn waits for the spring. */
    static final int SPROUT_IN_SPRING=10,SPROUT_OTHERWISE=400;
    /** Of the caches that meet spring and do not come up, how many rot away each tick of it. A cache that outlived its
     *  season would be a nut preserved for ever, which the ground does not do. */
    static final int ROT_IN_SPRING=24;

    public NutCacheBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(NUT,Wood.Nut.ACORN));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(NUT);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {return soil(level,pos.below());}
    /** Ground a squirrel digs a cache into and a sapling will stand on: earth, not rock or sand. */
    public static boolean soil(LevelReader level,BlockPos pos) {
        var state=level.getBlockState(pos);
        return (state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS))&&state.isFaceSturdy(level,pos,Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}

    /** SPRING: the nut comes up as its tree, or rots. Outside spring, rarely, it comes up anyway. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        boolean spring=BirdSeason.season(level,pos)==BirdSeason.Season.SPRING;
        if(random.nextInt(spring?SPROUT_IN_SPRING:SPROUT_OTHERWISE)==0) {
            var sapling=state.getValue(NUT).sapling().defaultBlockState();
            if(sapling.canSurvive(level,pos)) {
                if(level.setBlock(pos,sapling,3)) level.gameEvent(null,GameEvent.BLOCK_PLACE,pos);
                return;
            }
        }
        if(spring&&random.nextInt(ROT_IN_SPRING)==0) level.removeBlock(pos,false);
    }

    /** Robbing it by hand. */
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        if(!level.isClientSide()) {
            // Only the same cache, successfully removed, can pay out its one nut.
            if(!level.isLoaded(pos)||level.getBlockState(pos)!=state||!level.removeBlock(pos,false))
                return InteractionResult.FAIL;
            popResource(level,pos,new ItemStack(item(state.getValue(NUT))));
            MaterialSounds.get(level,BlockSoundSets.ROOTED_DIRT).breakSound().ifPresent(sound->
                    level.playSound(null,pos,sound,SoundSource.BLOCKS,.5F,1.3F));
            level.gameEvent(player,GameEvent.BLOCK_DESTROY,pos);
        }
        return InteractionResult.SUCCESS;
    }
    public static net.minecraft.world.item.Item item(Wood.Nut nut) {
        return nut==Wood.Nut.ACORN?WoodlandContent.ACORN:WoodlandContent.SPRUCE_CONE;
    }
    /** Push a nut into the ground at a place, if the place will take one. What a caching squirrel does. */
    public static boolean bury(ServerLevel level,BlockPos pos,Wood.Nut nut) {
        if(!level.getGameRules().get(GameRules.MOB_GRIEFING)||!level.isLoaded(pos)) return false;
        var here=level.getBlockState(pos);
        if(!here.isAir()||!here.getFluidState().isEmpty()||!soil(level,pos.below())) return false;
        if(!level.setBlock(pos,WoodlandContent.NUT_CACHE.defaultBlockState().setValue(NUT,nut),3)) return false;
        MaterialSounds.get(level,BlockSoundSets.ROOTED_DIRT).placeSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.45F,1.4F));
        return true;
    }
}
