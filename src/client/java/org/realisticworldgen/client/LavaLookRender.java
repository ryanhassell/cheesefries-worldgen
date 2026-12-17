package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderingRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.mixin.RenderSectionRegionAccessor;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * VOLCANOES-V2 2.9, card VO-30: the cooling-lava look on VANILLA lava. A Fabric {@link FluidRenderHandler} on
 * {@code Fluids.LAVA} and {@code Fluids.FLOWING_LAVA} that draws a lava cell with the look-A sprites when {@link LavaLook#cooling}
 * says so and exactly as vanilla otherwise. There is no new block or fluid: light, damage and flow are untouched.
 *
 * <p>26.3 has no per-cell sprite getter (a fluid's sprites are one baked {@link FluidModel}), so the look is a second vanilla
 * {@link FluidRenderer} per variant whose model set maps lava to a copy of vanilla's lava model with only the still and flowing
 * sprites replaced (layer, tint and overlay stay vanilla's). The handler hands that renderer to the default vanilla path.
 *
 * <p>Runs on chunk-mesh threads: it reads the biome through the section region's level, and only the immutable
 * {@link VolcanoStates} snapshot. A null view or position, or a view that is not a chunk-mesh region (item rendering), gets vanilla.
 */
public final class LavaLookRender {
    private LavaLookRender() {}

    private static final Identifier[] SPRITES = new Identifier[LavaLook.VARIANTS];
    static {
        for(int i = 0; i < SPRITES.length; i++) SPRITES[i] = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "block/cooling_lava_a_" + i);
    }

    /** The cooling renderers for one resource load; replaced when the game's fluid model set is (a resource reload). */
    private record Built(FluidStateModelSet source, FluidRenderer[] byVariant) {}
    private static volatile Built built;

    public static void register() {
        // The registry wants a model with the handler: vanilla lava's own, rebuilt, so nothing about the vanilla look changes.
        var vanilla = new FluidModel.Unbaked(new Material(Identifier.withDefaultNamespace("block/lava_still")),
                new Material(Identifier.withDefaultNamespace("block/lava_flow")), null, null);
        FluidRenderingRegistry.register(Fluids.LAVA, Fluids.FLOWING_LAVA, vanilla, new Handler());
    }

    private static final class Handler implements FluidRenderHandler {
        @Override public void renderFluid(FluidRenderer renderer, BlockPos pos, BlockAndTintGetter view,
                                          FluidRenderer.Output output, BlockState state, FluidState fluid) {
            FluidRenderer chosen = renderer;
            try {
                var look = look(view, pos, fluid);
                if(look != null) chosen = look;
            } catch(RuntimeException e) {
                chosen = renderer; // a look that cannot be built is vanilla, never a broken chunk
            }
            FluidRenderHandler.super.renderFluid(chosen, pos, view, output, state, fluid);
        }
    }

    /** On the client thread: mark the chunk sections around each changed edifice for rebuild, so the look follows its state. */
    public static void markDirty(java.util.List<org.realisticworldgen.fabric.VolcanoStatesPayload.Entry> changed) {
        var mc = Minecraft.getInstance();
        var level = mc.level;
        if(level == null) return;
        for(var e : changed) {
            int reach = LavaLook.dirtyReach(e);
            level.setSectionRangeDirty((e.x() - reach) >> 4, level.getMinSectionY(), (e.z() - reach) >> 4,
                    (e.x() + reach) >> 4, level.getMaxSectionY(), (e.z() + reach) >> 4);
        }
    }

    /** The cooling renderer for this lava cell, or null for vanilla. */
    static FluidRenderer look(BlockAndTintGetter view, BlockPos pos, FluidState fluid) {
        if(view == null || pos == null || fluid == null) return null;
        if(!(view instanceof RenderSectionRegionAccessor region)) return null;
        var level = region.realistic_worldgen$level();
        if(level == null) return null;
        var key = level.getBiome(pos).unwrapKey();
        boolean volcanic = key.isPresent() && LavaLook.isVolcanicBiome(key.get().identifier().toString());
        if(!volcanic) return null;
        boolean source = fluid.isSource();
        double flow = source ? 0 : fluid.getFlow(view, pos).length();
        var states = VolcanoStates.of(level.dimension().identifier().toString());
        double vent = LavaLook.ventDistance(states, pos.getX() + .5, pos.getZ() + .5);
        if(!LavaLook.cooling(true, vent, source, flow)) return null;
        var b = built(Minecraft.getInstance());
        return b == null ? null : b.byVariant[LavaLook.variant(pos.getX(), pos.getY(), pos.getZ())];
    }

    private static Built built(Minecraft mc) {
        var set = mc.getModelManager().getFluidStateModelSet();
        var b = built;
        if(b != null && b.source == set) return b;
        synchronized(LavaLookRender.class) {
            b = built;
            if(b != null && b.source == set) return b;
            var atlas = mc.getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS);
            var lava = set.get(Fluids.LAVA.defaultFluidState());
            var renderers = new FluidRenderer[LavaLook.VARIANTS];
            for(int i = 0; i < renderers.length; i++) {
                var sprite = new Material.Baked(atlas.getSprite(SPRITES[i]), false);
                var model = new FluidModel(lava.layer(), sprite, sprite, lava.overlayMaterial(), lava.tintSource());
                Map<Fluid, FluidModel> map = new IdentityHashMap<>();
                map.put(Fluids.LAVA, model);
                map.put(Fluids.FLOWING_LAVA, model);
                renderers[i] = new FluidRenderer(new FluidStateModelSet(map, model));
            }
            built = b = new Built(set, renderers);
            return b;
        }
    }
}
