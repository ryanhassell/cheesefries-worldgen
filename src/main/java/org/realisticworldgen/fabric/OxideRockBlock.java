package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import org.realisticworldgen.planet.Deposits.Ore;

import java.util.Locale;

/** Preserve a weathering texture on the surface sample itself. The old block id, model,
 *  hardness and ordinary drop stay the same. Old chunks and volcanic rock default to plain. */
final class OxideRockBlock extends Block {
    enum Boxwork implements StringRepresentable {
        PLAIN, CUBIC, SPONGY, BANDED, PRISMATIC, FLAKY, WIRY;

        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}

        static Boxwork of(Ore sample) {
            return switch(sample) {
                case LEAD -> CUBIC;
                case ZINC -> SPONGY;
                case IRON -> BANDED;
                case TIN -> PRISMATIC;
                case GOLD -> FLAKY;
                case SILVER -> WIRY;
                default -> PLAIN;
            };
        }
    }

    static final EnumProperty<Boxwork> BOXWORK=EnumProperty.create("boxwork",Boxwork.class);

    OxideRockBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(BOXWORK,Boxwork.PLAIN));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(BOXWORK);
    }

    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                     Player player,InteractionHand hand,BlockHitResult hit) {
        if(StreakTesting.use(stack,state,pos,player,hand)) return InteractionResult.SUCCESS;
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }
}
