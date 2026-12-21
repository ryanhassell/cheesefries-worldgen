package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;

final class GlobeBlock extends Block {
    private static final VoxelShape BODY=Shapes.or(box(3,0,3,13,3,13),box(3,3,3,13,16,13));
    GlobeBlock(Identifier id) {
        super(BlockBehaviour.Properties.ofFullCopy(Blocks.CARTOGRAPHY_TABLE).strength(1.2f)
                .noOcclusion().setId(ResourceKey.create(Registries.BLOCK,id)));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,ctx.getHorizontalDirection().getOpposite());
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        var facing=BlockStateProperties.HORIZONTAL_FACING;
        return state.setValue(facing,rotation.rotate(state.getValue(facing)));
    }
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {
        return rotate(state,mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter world,BlockPos pos,CollisionContext ctx) {
        return BODY;
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        if(level.isClientSide()&&player.isLocalPlayer()) CartographyContent.open.accept(false);
        return InteractionResult.SUCCESS;
    }
}
