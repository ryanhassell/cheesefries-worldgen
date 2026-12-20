package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** DECO-BLOCKS DB-2 (design 2.1). Rock lichen: the dry, unlit crust of lichen on the sky-exposed faces of bare stone, laid face by
 *  face like glow lichen but with no light, no spreading and no bonemeal. It is {@link RockMossBlock}'s dry body (no fluid, refuses
 *  liquid) plus a {@link Tone}: grey-green, and the orange of the lichens that feed on the nitrogen of a seabird colony near the
 *  sea. The block item places the grey tone; orange is world-only (decision D6). */
public final class RockLichenBlock extends MultifaceBlock {
    public enum Tone implements StringRepresentable {
        GREY("grey"),ORANGE("orange");
        private final String name;
        Tone(String name) {this.name=name;}
        @Override public String getSerializedName() {return name;}
    }
    public static final EnumProperty<Tone> TONE=EnumProperty.create("tone",Tone.class);

    public RockLichenBlock(Properties properties) {super(properties);}

    /** The multiface state first (its faces and WATERLOGGED), then the tone; the default state it builds takes the first tone. */
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(TONE);
    }
    @Override protected FluidState getFluidState(BlockState state) {return Fluids.EMPTY.defaultFluidState();}

    @Override public boolean canPlaceLiquid(LivingEntity user,BlockGetter level,BlockPos pos,BlockState state,net.minecraft.world.level.material.FluidState fluid) {
        return false;
    }

    @Override public boolean placeLiquid(LevelAccessor level,BlockPos pos,BlockState state,FluidState fluid) {return false;}
}
