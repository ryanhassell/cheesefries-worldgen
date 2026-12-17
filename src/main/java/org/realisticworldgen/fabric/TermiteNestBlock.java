package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.Block;

/** TM-5, TERMITE-OVERHAUL 3A.2. THE NEST: one block in the flank of a big termite mound, at the foot, where its mouth can be
 *  seen. It holds three termites as a number ({@link TermiteNestBlockEntity}) and it does nothing else: NO ticker, NO random tick.
 *  It is a full block with no 3D model. TM-Z3 (user, 2026-11-04): the mouth is on ONE side only, because two mouths side by side on
 *  a thin chimney read as a face. {@link #FACING} is the side the mouth opens on; the other three sides, the top and the bottom are
 *  the plain nest tile. The generator sets it to the side the nest's door search chose ({@link TermiteNestBlockEntity#door}), so it
 *  opens to air; a nest with no open side keeps the hashed side and stays a valid block.
 *
 *  It is deliberately not a {@link TermiteCombBlock}: a comb seals an air face with a scar on a random tick, which would crust a
 *  nest's mouth over. It is in the mound's family ({@link TermiteLife#family}) so a neighbouring hole counts it as wall, but it is
 *  never food: the animals' feeding tests name the wall, comb and scar blocks and this is none of them. Taken with silk touch, it
 *  carries its count in the item, as a beehive carries its bees. */
public final class TermiteNestBlock extends BaseEntityBlock {
    /** The side the mouth is on: horizontal, the way OUT. */
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;

    public TermiteNestBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING);}
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}

    /** A nest put down by a player opens toward the player if that cell is open, else on its own door ({@link TermiteNestBlockEntity#door}),
     *  else toward the player (sealed in: the mouth is on a wall, the block stays valid). */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level=context.getLevel();var pos=context.getClickedPos();
        Direction toward=context.getHorizontalDirection().getOpposite();
        if(TermiteNestBlockEntity.doorway(level.getBlockState(pos.relative(toward)))) return defaultBlockState().setValue(FACING,toward);
        Direction door=TermiteNestBlockEntity.door(level,pos);
        return defaultBlockState().setValue(FACING,door!=null?door:toward);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {return new TermiteNestBlockEntity(pos,state);}

    /** A nest put down from an item restarts its refill clock here, so one carried to another world starts no future clock. */
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity by,ItemStack stack) {
        super.setPlacedBy(level,pos,state,by,stack);
        if(!level.isClientSide()&&level.getBlockEntity(pos) instanceof TermiteNestBlockEntity nest) nest.placedFromItem(level.getGameTime());
    }
}
