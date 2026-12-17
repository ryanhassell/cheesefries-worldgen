package org.realisticworldgen.client.season;

import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import org.realisticworldgen.planet.season.GroundTint;
import org.realisticworldgen.planet.season.SeasonLocal;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The seasonal ground tint (SEASONS 4.9 E10, SN-15a): a {@link BlockTintSource} for the grass block, short and tall grass,
 * fern, large fern and the bush that REBUILDS vanilla's own source (the biome grass colour; Fabric's register replaces
 * vanilla's entry) and steps it toward straw while the week is deadly cold, and toward the savanna khaki through a dry
 * season. The colour is the pure {@link GroundTint#tint(SeasonLocal.Local, int)} of the bucket-centre local state, so two
 * meshes of one position agree; {@link SeasonRemesh} rebuilds the sections when {@link GroundTint#groundKey} moves.
 *
 * <p>The snowy grass block, a client with no season window and a block with no land cell keep their vanilla look; the
 * item colour is vanilla's.
 */
public final class SeasonalGroundTint {
    private SeasonalGroundTint() {}

    /** Vanilla's source for one block, wrapped. */
    private static final class Source implements BlockTintSource {
        private final BlockTintSource vanilla;
        private final boolean snowyGate;

        Source(BlockTintSource vanilla, boolean snowyGate) {
            this.vanilla = vanilla;
            this.snowyGate = snowyGate;
        }

        @Override public int color(BlockState state) {
            return vanilla.color(state);
        }

        @Override public int colorInWorld(BlockState state, BlockAndTintGetter region, BlockPos pos) {
            return season(state, region, pos, vanilla.colorInWorld(state, region, pos));
        }

        @Override public int colorAsTerrainParticle(BlockState state, BlockAndTintGetter region, BlockPos pos) {
            return season(state, region, pos, vanilla.colorAsTerrainParticle(state, region, pos));
        }

        @Override public Set<Property<?>> relevantProperties() {
            Set<Property<?>> out = new HashSet<>(vanilla.relevantProperties());
            if (snowyGate) out.add(BlockStateProperties.SNOWY);
            return out;
        }

        private int season(BlockState state, BlockAndTintGetter region, BlockPos pos, int vanillaArgb) {
            if (snowyGate && state.getValue(BlockStateProperties.SNOWY)) return vanillaArgb;
            if (SeasonClientField.snapshot() == null) return vanillaArgb;
            var level = Minecraft.getInstance().level;
            if (level == null) return vanillaArgb;
            SeasonLocal.Local local = SeasonClientField.sample(level.dimension().identifier(), pos);
            if (local == null) return vanillaArgb;
            return (vanillaArgb & 0xFF000000) | GroundTint.tint(local, vanillaArgb & 0xFFFFFF);
        }
    }

    /** Registers the tint sources of the grass family (called from {@link SeasonClient#register()}). */
    public static void register() {
        BlockColorRegistry.register(List.of(new Source(BlockTintSources.grassBlock(), true)), Blocks.GRASS_BLOCK);
        BlockColorRegistry.register(List.of(new Source(BlockTintSources.grass(), false)),
                Blocks.SHORT_GRASS, Blocks.FERN, Blocks.BUSH);
        BlockColorRegistry.register(List.of(new Source(BlockTintSources.doubleTallGrass(), false)),
                Blocks.TALL_GRASS, Blocks.LARGE_FERN);
    }
}
