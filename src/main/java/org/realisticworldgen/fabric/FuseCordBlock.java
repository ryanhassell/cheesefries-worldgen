package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

/** MU-16. Each lit piece supplies one short redstone pulse, then spends itself. */
final class FuseCordBlock extends Block {
    static final int DELAY = 8;
    static final ResourceKey<Recipe<?>> RECIPE = ResourceKey.create(Registries.RECIPE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "fuse_cord"));
    private static final VoxelShape OUTLINE = Block.column(16, 0, 1);

    FuseCordBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LIT, false).setValue(NORTH, false)
                .setValue(EAST, false).setValue(SOUTH, false).setValue(WEST, false));
    }

    static void unlock(ServerPlayer player) {
        if (SampleKnowledge.knows(player, "saltpeter")) player.awardRecipesByKey(List.of(RECIPE));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT, NORTH, EAST, SOUTH, WEST);
    }

    private static BooleanProperty arm(Direction side) {
        return switch (side) {
            case NORTH -> NORTH;
            case EAST -> EAST;
            case SOUTH -> SOUTH;
            case WEST -> WEST;
            default -> throw new IllegalArgumentException("Horizontal cord only");
        };
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        var result = state;
        for (var side : Direction.Plane.HORIZONTAL)
            result = result.setValue(arm(rotation.rotate(side)), state.getValue(arm(side)));
        return result;
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        var result = state;
        for (var side : Direction.Plane.HORIZONTAL)
            result = result.setValue(arm(mirror.mirror(side)), state.getValue(arm(side)));
        return result;
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return OUTLINE;
    }

    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        var below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        if (!level.getFluidState(pos).isEmpty()) return null;
        var state = defaultBlockState();
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = pos.relative(side);
            state = state.setValue(arm(side), level.isLoaded(next) && level.getBlockState(next).is(this));
        }
        return state;
    }

    @Override protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks,
            BlockPos pos, Direction side, BlockPos next, BlockState neighbor, RandomSource random) {
        if (side == Direction.DOWN && !canSurvive(state, level, pos)) return Blocks.AIR.defaultBlockState();
        return side.getAxis().isHorizontal() ? state.setValue(arm(side), neighbor.is(this)) : state;
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return side.getAxis().isHorizontal() && state.getValue(LIT) ? 15 : 0;
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
            Player player, InteractionHand hand, BlockHitResult hit) {
        if (!stack.is(Items.FLINT_AND_STEEL)) return super.useItemOn(stack, state, level, pos, player, hand, hit);
        // FAIL would still let the flint item try to place fire beside the cord.
        if (state.getValue(LIT) || !player.mayBuild() || player.isSpectator() || !level.mayInteract(player, pos)
                || player.getItemInHand(hand) != stack) return InteractionResult.CONSUME;
        if (level instanceof ServerLevel server) {
            if (!light(server, pos)) return InteractionResult.CONSUME;
            stack.hurtAndBreak(1, player, hand);
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }
        return InteractionResult.SUCCESS;
    }

    private boolean light(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        var state = level.getBlockState(pos);
        if (!state.is(this) || state.getValue(LIT) || !canSurvive(state, level, pos)) return false;
        // A replaced segment must never inherit the earlier segment's imminent tick.
        if (level.getBlockTicks().hasScheduledTick(pos, this) || level.getBlockTicks().willTickThisTick(pos, this))
            return false;
        if (!level.setBlockAndUpdate(pos, state.setValue(LIT, true))) return false;
        level.scheduleTick(pos, this, DELAY);
        return true;
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!state.getValue(LIT) || !level.removeBlock(pos, false)) return;
        for (var side : Direction.Plane.HORIZONTAL) {
            if (state.getValue(arm(side))) light(level, pos.relative(side));
        }
    }
}
