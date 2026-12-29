package org.realisticworldgen.fabric;

import java.util.function.DoubleSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;

/** NO-25. A passive source with the footprint of a daylight detector. */
public final class GalliumSolarCellBlock extends Block {
    private static final VoxelShape SHAPE = Block.column(16, 0, 6);
    private static final Direction[] SIDES = Direction.values();
    static final int PERIOD = 40;

    GalliumSolarCellBlock(Properties properties) {
        super(properties.isRedstoneConductor(Blocks::never));
        registerDefaultState(stateDefinition.any().setValue(POWER, 0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWER);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override protected boolean useShapeForLightOcclusion(BlockState state) { return true; }

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override protected int ownSignal(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getValue(POWER);
    }

    // SUN_ANGLE is in degrees, zero at noon. Effective sky brightness would dim the input twice.
    static int power(int sky, double degrees, DoubleSupplier occlusion) {
        if (sky <= 0 || !Double.isFinite(degrees)) return 0;
        double light = Math.min(15, sky) * Math.cos(Math.toRadians(degrees));
        if (light < 0.5) return 0;
        double cover = occlusion.getAsDouble();
        if (!Double.isFinite(cover)) return 0;
        return (int) Math.round(light * (1 - Math.clamp(cover, 0, 1)));
    }

    private static int read(ServerLevel level, BlockPos pos) {
        int sky = level.getBrightness(LightLayer.SKY, pos);
        if (sky == 0) return 0;
        float degrees = level.environmentAttributes().getValue(EnvironmentAttributes.SUN_ANGLE, pos);
        return power(sky, degrees, () -> UraniumGlassContent.sunOcclusion(level, pos));
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getLevel() instanceof ServerLevel level && level.dimensionType().hasSkyLight()) {
            var pos = context.getClickedPos();
            if (GalliumSwitchBlock.ready(pos, p -> ThermometerBlock.ready(level, p)))
                return defaultBlockState().setValue(POWER, read(level, pos));
        }
        return defaultBlockState();
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (level instanceof ServerLevel server && !old.is(this)
                && (level.dimensionType().hasSkyLight() || state.getValue(POWER) != 0))
            server.scheduleTick(pos, this, 1 + Math.floorMod(pos.hashCode(), PERIOD));
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!ThermometerBlock.ready(level, pos)) return;
        var current = level.getBlockState(pos);
        if (!current.is(this)) return;
        boolean sky = level.dimensionType().hasSkyLight();
        // Retain the last reading until all inputs and adjacent readers are accessible.
        boolean ready = GalliumSwitchBlock.ready(pos, p -> ThermometerBlock.ready(level, p));
        if (sky || !ready) level.scheduleTick(pos, this, PERIOD);
        if (!ready) return;
        int next = sky ? read(level, pos) : 0;
        if (next == current.getValue(POWER)) return;
        if (level.setBlock(pos, current.setValue(POWER, next), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE)) {
            for (var side : SIDES) {
                var neighbor = pos.relative(side);
                if (!level.isOutsideBuildHeight(neighbor)) level.neighborChanged(neighbor, this, null);
            }
        }
    }
}
