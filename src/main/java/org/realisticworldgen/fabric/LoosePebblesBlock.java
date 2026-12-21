package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.VoxelShape;

/** DECO-BLOCKS DB-2 (design 2.3). One to four loose pebbles on a gravel bar, a stony shore, a moraine or a scree foot: the
 *  small stones a penguin carries to its nest. A flat scatter a player walks over, instantly broken, waterlogged where laid in
 *  water, stacking to four by placement (the {@link SeaShellsBlock} pattern, in {@link CountedLitterBlock}). The world lays them
 *  dry only (DB-5); the waterlogged states exist for the player. */
public final class LoosePebblesBlock extends CountedLitterBlock {
    public static final IntegerProperty PEBBLES=IntegerProperty.create("pebbles",1,MAX);
    /** A pebble deep, then a hair more: four are still under an ankle. */
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,2),Block.column(16,0,2),Block.column(16,0,3)};

    public LoosePebblesBlock(Properties properties) {super(properties,SHAPES);}
    @Override IntegerProperty count() {return PEBBLES;}

    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                     Player player,InteractionHand hand,BlockHitResult hit) {
        if(StreakTesting.use(stack,state,pos,player,hand)) return InteractionResult.SUCCESS;
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }
}
