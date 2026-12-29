package org.realisticworldgen.fabric;

import java.util.Set;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;

/** The public state drives the model. Only the server stores the actual instrument. */
public final class TelescopeStand extends BaseEntityBlock {
    public static final BooleanProperty MOUNTED = BooleanProperty.create("mounted");
    private static final VoxelShape FOOT = Shapes.or(box(3, 0, 3, 13, 3, 13),
            box(6, 3, 6, 10, 11, 10), box(5, 11, 5, 11, 16, 11));
    private static final VoxelShape NS = Shapes.or(FOOT, box(5, 11, 1, 11, 18, 15));
    private static final VoxelShape EW = Shapes.or(FOOT, box(1, 11, 5, 15, 18, 11));
    private static BlockEntityType<Mount> type;

    TelescopeStand(Identifier id) {
        super(BlockBehaviour.Properties.ofFullCopy(Blocks.CARTOGRAPHY_TABLE)
                .strength(1.2f).noOcclusion().setId(ResourceKey.create(Registries.BLOCK, id)));
        registerDefaultState(defaultBlockState().setValue(MOUNTED, false).setValue(HORIZONTAL_FACING, Direction.NORTH));
    }

    void registerMount(Identifier id) {
        type = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id, new BlockEntityType<>(Mount::new, Set.of(this)));
        // Vanilla bypasses block use when sneaking with either hand occupied.
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (hand != InteractionHand.MAIN_HAND || !player.isSecondaryUseActive() || player.isSpectator())
                return InteractionResult.PASS;
            BlockPos pos = hit.getBlockPos();
            BlockState state = level.getBlockState(pos);
            if (!state.is(this) || !state.getValue(MOUNTED)) return InteractionResult.PASS;
            return retrieve(state, level, pos, player);
        });
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_FACING, MOUNTED);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection());
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(HORIZONTAL_FACING, rotation.rotate(state.getValue(HORIZONTAL_FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(HORIZONTAL_FACING)));
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        if (!state.getValue(MOUNTED)) return FOOT;
        return state.getValue(HORIZONTAL_FACING).getAxis() == Direction.Axis.X ? EW : NS;
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new Mount(pos, state);
    }

    @Override protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                                     Player player, InteractionHand hand, BlockHitResult hit) {
        if (state.getValue(MOUNTED) || !(held.getItem() instanceof CartographyContent.TelescopeItem))
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        if (!player.mayBuild() || !level.mayInteract(player, pos)) return InteractionResult.FAIL;
        if (!level.isClientSide()) {
            if (!(level.getBlockEntity(pos) instanceof Mount mount) || !mount.scope.isEmpty())
                return InteractionResult.FAIL;
            mount.scope = held.consumeAndReturn(1, player);
            mount.setChanged();
            level.setBlock(pos, state.setValue(MOUNTED, true), UPDATE_ALL);
        }
        return InteractionResult.SUCCESS;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (!state.getValue(MOUNTED)) return InteractionResult.PASS;
        if (player.isSecondaryUseActive()) return retrieve(state, level, pos, player);
        if (!player.getMainHandItem().isEmpty()) return InteractionResult.CONSUME;
        if (level.isClientSide() && player.isLocalPlayer()) CartographyContent.aim.accept(pos.immutable());
        return InteractionResult.CONSUME;
    }

    private static InteractionResult retrieve(BlockState state, Level level, BlockPos pos, Player player) {
        if (!player.mayBuild() || !level.mayInteract(player, pos) || !player.isWithinBlockInteractionRange(pos, 0.0))
            return InteractionResult.FAIL;
        if (!level.isClientSide()) {
            if (!(level.getBlockEntity(pos) instanceof Mount mount)) return InteractionResult.FAIL;
            ItemStack scope = mount.take();
            level.setBlock(pos, state.setValue(MOUNTED, false), UPDATE_ALL);
            if (!scope.isEmpty()) {
                if (player.getMainHandItem().isEmpty()) player.setItemInHand(InteractionHand.MAIN_HAND, scope);
                // A manual return is inventory overflow, independent of the block loot rule.
                else player.getInventory().placeItemBackInInventory(scope, Prediction.SERVER_ONLY);
            }
        }
        return InteractionResult.SUCCESS;
    }

    static final class Mount extends BlockEntity {
        private ItemStack scope = ItemStack.EMPTY;

        Mount(BlockPos pos, BlockState state) {
            super(TelescopeStand.type, pos, state);
        }

        ItemStack take() {
            ItemStack previous = scope;
            scope = ItemStack.EMPTY;
            setChanged();
            return previous;
        }

        @Override protected void loadAdditional(ValueInput in) {
            super.loadAdditional(in);
            scope = in.read("scope", ItemStack.CODEC)
                    .filter(s -> s.getItem() instanceof CartographyContent.TelescopeItem)
                    .map(s -> s.copyWithCount(1)).orElse(ItemStack.EMPTY);
        }

        @Override protected void saveAdditional(ValueOutput out) {
            super.saveAdditional(out);
            if (!scope.isEmpty()) out.store("scope", ItemStack.CODEC, scope);
        }

        @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
            if (level != null && !level.isClientSide() && !scope.isEmpty()) popResource(level, worldPosition, take());
            super.preRemoveSideEffects(pos, state);
        }
    }
}
