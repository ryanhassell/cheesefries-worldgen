package org.realisticworldgen.fabric;

import net.minecraft.util.Mth;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LilyPadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** White and pink water lilies stay in flower. Keep both OPEN states readable for existing worlds. */
public final class FloweringLilyPadBlock extends LilyPadBlock {
    /** Compatibility property. Both values draw the same open flower. */
    public static final BooleanProperty OPEN=BooleanProperty.create("open");
    /** Whether the petals are pink rather than white. */
    public static final BooleanProperty PINK=BooleanProperty.create("pink");

    public FloweringLilyPadBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(OPEN,Boolean.TRUE).setValue(PINK,Boolean.FALSE));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(OPEN,PINK);}

    /** Retain the position-based mix of pink and white flowers. */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        if(state==null) return null;
        var pos=context.getClickedPos();
        return state.setValue(OPEN,true)
                .setValue(PINK,(Mth.getSeed(pos.getX(),0,pos.getZ())>>>17&7)<2);
    }
}
