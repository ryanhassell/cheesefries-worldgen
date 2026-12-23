package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Weather-owned visible surface snow.
 *
 * <p>The distinct block identity marks natural snow placed during generation and snow projected from weather SWE.
 * Player-placed vanilla snow remains separate. The bounded server projection changes weather layers only while their
 * positions remain in the persisted marker ledger; unmarked natural cover thaws after sustained warmth.</p>
 *
 * <p>SX-7: the block props like vanilla {@code minecraft:snow}: layered collision (players and mobs stand ON deep snow),
 * default occlusion, {@code forceSolidOff}, shovel-gated drops (the {@code surface_snow} loot table is vanilla's snow
 * table), view blocking at 8 layers. One declared exception: <b>no {@code randomTicks}</b>. Vanilla's random tick melts a
 * layer next to a light source; for ledger-tracked snow that would remove a layer the projection then puts back (a
 * flicker), so the weather thaw alone owns melting. If a layer growing under an entity lifts it, that is vanilla
 * snowfall's behaviour too; the fallback is never {@code noCollision}.</p>
 */
public final class SurfaceSnowBlock extends SnowLayerBlock {
    public SurfaceSnowBlock(Properties properties) {super(properties);}
    /** Hosts vanilla's snow layer refuses (the {@code cannot_support_snow_layer} tag: ice, packed ice, barrier). Named explicitly as
     *  well, so the rule holds where tags are not bound (worldgen bootstrap, unit tests) and for blue ice. */
    public static boolean refusesSnow(BlockState host) {
        return host.is(BlockTags.CANNOT_SUPPORT_SNOW_LAYER)||host.is(Blocks.ICE)||host.is(Blocks.PACKED_ICE)
                ||host.is(Blocks.BLUE_ICE)||host.is(Blocks.BARRIER);
    }
    // A snow layer would conceal the cracks and intercept stepOn. Seasonal
    // brittle ice has water beneath it and retains its usual snow behaviour.
    static boolean brittleRoof(BlockState host,BlockGetter level,BlockPos snow) {
        return host.is(Blocks.BRITTLE_ICE)&&level.getBlockState(snow.below(2)).isAir();
    }
    /** THE survival rule for weather snow, used by the placer before it writes and by the block afterwards: one rule, so snow
     *  is never written where the next neighbour update would break it. Vanilla's test, with the ice family named. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var host=level.getBlockState(pos.below());
        return !refusesSnow(host)&&!brittleRoof(host,level,pos)&&super.canSurvive(state,level,pos);
    }
    /** This block has no item, so its item reads as air, and an empty hand IS air: vanilla's snow test then asks the
     *  context whether the clicked block is replaceable, which a DirectionalPlaceContext (a falling block landing)
     *  answers by asking this block again, forever. An empty hand only replaces the thinnest layer, as vanilla snow. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().isEmpty()?state.getValue(LAYERS)==1:super.canBeReplaced(state,context);
    }
}
