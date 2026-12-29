package org.realisticworldgen.fabric;

import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.realisticworldgen.fabric.season.SurfaceAir;

/** NO-25. A closed contact while solid. Only the phase is saved. */
public final class GalliumSwitchBlock extends Block {
    static final BooleanProperty MELTED = BooleanProperty.create("melted");
    static final int PERIOD = 40;
    private static final Direction[] SIDES = Direction.values();

    GalliumSwitchBlock(Properties properties) {
        super(properties.isRedstoneConductor(Blocks::never));
        registerDefaultState(stateDefinition.any().setValue(MELTED, false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MELTED);
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int ownSignal(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getValue(MELTED) ? 0 : 15;
    }

    static boolean hot(BlockState state) {
        return state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.LAVA)
                || state.is(Blocks.MAGMA_BLOCK)
                || ((state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)) && state.getValue(BlockStateProperties.LIT));
    }

    static boolean melted(boolean previous, double air, boolean openDay, DoubleSupplier occlusion) {
        if (!Double.isFinite(air)) return previous;
        // Only the eight degrees straddling the active threshold need a weather sample.
        double threshold = previous ? 28 : 30;
        if (openDay && air <= threshold && air + 8 >= threshold
                && occlusion.getAsDouble() <= UraniumGlassRules.SUN_OCCLUSION_MAX) air += 8;
        return previous ? air > 28 : air >= 30;
    }

    // Keep the last reading at an unloaded seam. Include the corner used by biome sampling
    // and lateral redstone inputs. In the interior this tests only the switch chunk.
    static boolean ready(BlockPos pos, Predicate<BlockPos> loaded) {
        if (!loaded.test(pos)) return false;
        int x = margin(pos.getX()), z = margin(pos.getZ());
        return (x == 0 || loaded.test(pos.offset(x, 0, 0)))
                && (z == 0 || loaded.test(pos.offset(0, 0, z)))
                && (x == 0 || z == 0 || loaded.test(pos.offset(x, 0, z)));
    }

    private static int margin(int coordinate) {
        int offset = coordinate & 15;
        return offset < 2 ? -2 : offset >= 14 ? 2 : 0;
    }

    private boolean read(ServerLevel level, BlockPos pos, boolean previous) {
        for (var side : SIDES) {
            var neighbor = pos.relative(side);
            if (!level.isOutsideBuildHeight(neighbor) && hot(level.getBlockState(neighbor))) return true;
        }
        // A full cube blocks its own sky light. Sample the top face.
        return melted(previous, SurfaceAir.celsius(level, pos), level.isBrightOutside() && level.canSeeSky(pos.above()),
                () -> UraniumGlassContent.sunOcclusion(level, pos));
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (!(context.getLevel() instanceof ServerLevel level)) return defaultBlockState();
        var pos = context.getClickedPos();
        return defaultBlockState().setValue(MELTED,
                !ready(pos, p -> ThermometerBlock.ready(level, p)) || read(level, pos, false));
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (level instanceof ServerLevel server && !old.is(this))
            server.scheduleTick(pos, this, 1 + Math.floorMod(pos.hashCode(), PERIOD));
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!ThermometerBlock.ready(level, pos)) return;
        var current = level.getBlockState(pos);
        if (!current.is(this)) return;
        level.scheduleTick(pos, this, PERIOD);
        if (!ready(pos, p -> ThermometerBlock.ready(level, p))) return;
        boolean previous = current.getValue(MELTED);
        boolean next = read(level, pos, previous);
        if (previous == next) return;
        if (level.setBlock(pos, current.setValue(MELTED, next), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE)) {
            for (var side : SIDES) {
                var target = pos.relative(side);
                if (!level.isOutsideBuildHeight(target)) level.neighborChanged(target, this, null);
            }
        }
    }
}
