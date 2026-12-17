package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import org.realisticworldgen.planet.WhaleFalls;

/** R319, R225. THE BONE FIELD: what is left of a whale, lying on the deep floor for as long as the world lasts.
 *
 *  A vertebra and a rib are the same block turned different ways, which is what the {@link #AXIS_FACING} is for: a
 *  spine runs along the floor and the ribs stand off it, so one block laid on three axes draws the whole skeleton. It
 *  is deliberately NOT vanilla's bone block, which is a bleached pillar from a desert fossil and reads as a decoration;
 *  this is under forty metres of water, half sunk in black sediment, and stained by what has been living on it.
 *
 *  <h2>It grows the thing that exists nowhere else</h2>
 *  R319's last clause -- "a bone field with its own life on it that exists nowhere else" -- is
 *  {@link BoneWormsBlock}, and this block is where it comes from: a bone under water grows worms on its upward face on
 *  the random tick, at odds worked out from {@link WhaleFalls#ENRICHED_DAYS} the same way the flesh's decay is. Nothing
 *  else in the world grows them and nothing else can: the worm block's own survival rule is that it is standing on
 *  whale bone.
 *
 *  <h2>What a player gets</h2>
 *  Bones, from mining it -- which is not whaling, because there is nothing left here to kill, and which is the only
 *  renewable bone supply in the game that is not a skeleton. The point of the field is not the bones, though; it is
 *  that a bone field is a landmark on a sea floor that has none, and that the isopods of R293 are on it. */
public final class WhaleBoneBlock extends Block {
    /** Which way this bone lies: a spine along the floor, a rib standing up out of it. */
    public static final EnumProperty<Direction> AXIS_FACING=BlockStateProperties.FACING;
    /** One in this many random ticks grows worms on a bone that is standing in water with room above it. */
    public static final int WORM_ODDS=Math.max(1,(int)Math.round(WhaleFalls.ENRICHED_DAYS*24000.0*3/4096));

    public WhaleBoneBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(AXIS_FACING,Direction.UP));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(AXIS_FACING);}
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(random.nextInt(WORM_ODDS)!=0) return;
        var above=pos.above();
        if(!level.getBlockState(above).isAir()&&!level.getBlockState(above).canBeReplaced()) return;
        // Into STANDING water only: the worms are laid waterlogged, and laid into a running block they would make a source.
        if(!level.getFluidState(above).isSourceOfType(net.minecraft.world.level.material.Fluids.WATER)) return;
        level.setBlock(above,WhaleFallBlocks.BONE_WORMS.defaultBlockState()
                .setValue(BoneWormsBlock.WATERLOGGED,true),2);
    }
}
