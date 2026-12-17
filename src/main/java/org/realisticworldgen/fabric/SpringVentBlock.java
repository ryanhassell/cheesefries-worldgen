package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.state.BlockState;

/** RR-8c. THE SPRING VENT: the bed of a spring pool at the place the groundwater comes up, a dark mouth in clean sand with
 *  the boil of lifted grains round it. Water rising through a sand bed is the one sight a real spring pool has that a
 *  puddle does not, and the game already draws it: a bubble column.
 *
 *  <p>THE CHOSEN OPTION. The vent IS an upward bubble-column source, and it is one through the vanilla block TAG alone,
 *  with no mixin. {@code BubbleColumnBlock.getColumnState} returns {@code bubble_column[drag=false]} when the state below
 *  is in {@code minecraft:enables_bubble_column_push_up}, and the column's own {@code canSurvive} checks the same tag; the
 *  mod's copy of that tag (data/minecraft/tags/block/enables_bubble_column_push_up.json, {@code replace: false}) adds this
 *  block next to vanilla's soul sand. So the vanilla bubbles, the vanilla upward ambient sound and the gentle lift all
 *  come for free, and there is no soul sand in the overworld.
 *
 *  <p>WHY IT HEALS ITSELF. Generated water gets no block update, so a column that the generator did not place would
 *  never appear, and one that vanilla cleared would never come back. The generator ({@code RiverHeadDecoration}, RR-10)
 *  places the {@code bubble_column[drag=false]} state directly above the vent, and this block's random tick calls
 *  {@link BubbleColumnBlock#updateColumn} on the block above to put it back. A vent is NEVER placed on land: the
 *  decoration places it only under a water source, and {@code SpringVentTests} scans the bytecode for every reference.
 *
 *  <p>FALLBACK, taken only if an in-game check shows the column dying: random-tick bubble particles and the vanilla
 *  bubble ambient sound, no entity lift. Not taken. */
public final class SpringVentBlock extends Block {
    /** Ticks between a change above the vent and the column being rebuilt, as soul sand did before the tag. */
    public static final int HEAL_DELAY=20;

    public SpringVentBlock(Properties properties) {super(properties);}

    /** The block above the vent is the first block of the column. */
    static BlockPos columnStart(BlockPos vent) {return vent.above();}

    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(direction==Direction.UP&&neighbour.is(Blocks.WATER)) ticks.scheduleTick(pos,this,HEAL_DELAY);
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        BubbleColumnBlock.updateColumn(Blocks.BUBBLE_COLUMN,level,columnStart(pos),state);
    }
    /** Heals a column that vanilla cleared or that the generator could not place (generated water gets no update). */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        BubbleColumnBlock.updateColumn(Blocks.BUBBLE_COLUMN,level,columnStart(pos),state);
    }
}
