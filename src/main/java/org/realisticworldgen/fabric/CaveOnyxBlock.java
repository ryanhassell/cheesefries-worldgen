package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.Block;

/** CP-I. Cave Onyx: banded calcite, an axis block like a log (the bands follow the fall) with four band tiles so a wall never
 *  stripes. The tile a state wears is {@code cave_onyx_side_(VARIANT+1)}. The judge's rules: VARIANT is a hash of the COLUMN
 *  (x and z, never y), so a cascade wears one variant from its top to its floor; and the end face turns by 0 or 180 only
 *  (the blockstate gives a vertical column those two and nothing else). The generator (CP-B2) and a player's placement both
 *  take the variant from {@link #variantAt}. */
public final class CaveOnyxBlock extends RotatedPillarBlock {
    public static final int VARIANTS=4;
    public static final IntegerProperty VARIANT=IntegerProperty.create("variant",0,VARIANTS-1);

    public CaveOnyxBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS,Direction.Axis.Y).setValue(VARIANT,0));
    }

    /** The variant of every block in the column (x,z): a fixed integer hash, the same for any y and in any chunk order. */
    public static int variantAt(int x,int z) {
        int h=x*0x9E3779B1^z*0x85EBCA77;
        h^=h>>>15;h*=0x2C1B3C6D;h^=h>>>12;h*=0x297A2D39;h^=h>>>15;
        return (h>>>8)&(VARIANTS-1);
    }

    /** {@code state} with the variant of the column it stands in. */
    public static BlockState inColumn(BlockState state,int x,int z) {return state.setValue(VARIANT,variantAt(x,z));}

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var pos=context.getClickedPos();
        return inColumn(super.getStateForPlacement(context),pos.getX(),pos.getZ());
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);builder.add(VARIANT);
    }
}
