package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderingRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.color.block.BlockTintSources;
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
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverCurrentRuntime;
import org.realisticworldgen.mixin.RenderSectionRegionAccessor;
import org.realisticworldgen.planet.RiverFlowLaw.SpeedClass;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RAPIDS-SPEED RS-3: draws river water with its speed-class sprite. A Fabric {@link FluidRenderHandler} on
 * {@code Fluids.WATER} and {@code Fluids.FLOWING_WATER}, built like {@link LavaLookRender}: one vanilla {@link FluidRenderer}
 * per class, over a copy of vanilla's water {@link FluidModel} whose still and flowing sprites are the class sprite and whose
 * tint comes from the biome. The optional layer can accent breaking water at the surface. The handler hands the class
 * renderer to the default vanilla path. Water outside a river column, any view that is not a chunk-mesh region, and any
 * exception get vanilla's renderer unchanged. Source and flowing water of a current column alike get the class sprite.
 *
 * <p>Registering a handler for WATER makes the Fabric registry bake the model given here in place of vanilla's water model
 * (javap of {@code FluidStateModelSetMixin}), so {@link #register()} passes vanilla's own water model (javap of
 * {@code FluidStateModelSet.<clinit>}: still, flow, overlay, {@code BlockTintSources.water()}); nothing off-river changes.
 *
 * <p>Runs on chunk-mesh threads: it reads only the immutable {@link RiverCurrentView} snapshot through
 * {@link RiverCurrentRuntime}. The class is dithered per cell by {@link RiverWaterLook#cellClass}.
 */
public final class RiverWaterRender {
    private RiverWaterRender() {}

    static final boolean SLOW_SPRITES = true;
    private static final int CLASSES = SpeedClass.values().length;

    /** The class renderers for one resource load; replaced when the game's fluid model set is (a resource reload). */
    private record Built(FluidStateModelSet source, FluidRenderer[] byClass) {}
    private static volatile Built built;
    private static final Logger LOGGER = LoggerFactory.getLogger("realistic_worldgen");

    private static final Set<String> SAID = ConcurrentHashMap.newKeySet();
    private static void once(String key, String message, Throwable t) {
        if(SAID.add(key)) {if(t == null) LOGGER.info("[river-water] {}", message); else LOGGER.warn("[river-water] {}", message, t);}
    }

    public static void register() {
        var vanilla = new FluidModel.Unbaked(new Material(Identifier.withDefaultNamespace("block/water_still")),
                new Material(Identifier.withDefaultNamespace("block/water_flow")),
                new Material(Identifier.withDefaultNamespace("block/water_overlay")), BlockTintSources.water());
        FluidRenderingRegistry.register(Fluids.WATER, Fluids.FLOWING_WATER, vanilla, new Handler());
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
                once("throw:" + e.getClass().getName(), "river look failed; drawing vanilla water", e);
            }
            FluidRenderHandler.super.renderFluid(chosen, pos, view, output, state, fluid);
        }
    }

    /**
     * The class renderer for this water cell, or null for vanilla. A cell draws its column's class when it is in a received
     * current column's water range (or the cell just above it), source or flowing: rapids are mostly flowing water on steps
     * and chutes, and a flowing cell keeps vanilla's own flow direction (the fluid renderer rotates the sprite by it).
     * Only an active foam band also reads the fluid above from the mesh view.
     */
    static FluidRenderer look(BlockAndTintGetter view, BlockPos pos, FluidState fluid) {
        if(view == null || pos == null || fluid == null) return null;
        // The section's own level when the view is a render region; otherwise the client's level (a wrapped view must not
        // silently turn every river vanilla).
        net.minecraft.client.multiplayer.ClientLevel level;
        if(view instanceof RenderSectionRegionAccessor region) level = region.realistic_worldgen$level();
        else {
            once("view:" + view.getClass().getName(), "fluid view is " + view.getClass().getName() + ", not a render region; using the client level", null);
            var mc = Minecraft.getInstance();
            level = mc == null ? null : mc.level;
        }
        if(level == null) {once("nolevel", "no client level for the fluid view; drawing vanilla water", null); return null;}
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        int[] range = RiverCurrentRuntime.clientColumnRange(level, x, z);
        if(range == null || !RiverWaterLook.carriesCurrent(range[0], range[1], y)) return null;
        // the received velocity is defined for [minY, maxY]; the cell above the range reads the top cell of the column
        Vec3 v = RiverCurrentRuntime.velocity(level, y > range[1] ? pos.atY(range[1]) : pos);
        if(v == null) return null;
        int cls = RiverWaterLook.classFor(range, y, Math.hypot(v.x, v.z), x, z);
        if(cls < 0) return null;
        var b = built(Minecraft.getInstance());
        if(b == null) {once("unbuilt", "river sprites could not be built; drawing vanilla water", null); return null;}
        once("drawn", "drawing river water sprites (first cell at " + x + " " + y + " " + z + ", class " + cls + ")", null);
        int band = 0;
        if (y >= range[1]) {
            int rapid = RiverCurrentRuntime.clientRapidByte(level, x, z);
            if (rapid != 0) {
                band = RiverWaterLook.surfaceBand(WeatherVisuals.current().foamBand(rapid, x, z),
                        () -> view.getFluidState(pos.above()).is(net.minecraft.tags.FluidTags.WATER));
            }
        }
        return b.byClass[cls + CLASSES * band];
    }

    private record SurfaceTint(BlockTintSource base, int band) implements BlockTintSource {
        @Override public int color(BlockState state) {return base.color(state);}
        @Override public int colorInWorld(BlockState state, BlockAndTintGetter view, BlockPos pos) {
            return WeatherVisuals.current().tint(base.colorInWorld(state, view, pos), band);
        }
    }

    private static Built built(Minecraft mc) {
        var set = mc.getModelManager().getFluidStateModelSet();
        var b = built;
        if(b != null && b.source == set) return b;
        synchronized(RiverWaterRender.class) {
            b = built;
            if(b != null && b.source == set) return b;
            var atlas = mc.getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS);
            var water = set.get(Fluids.WATER.defaultFluidState());
            var renderers = new FluidRenderer[CLASSES * 4];
            for(int band = 0; band < 4; band++) for(int i = 0; i < CLASSES; i++) {
                var sprite = new Material.Baked(atlas.getSprite(Identifier.parse(RiverWaterLook.sprite(true, i, SLOW_SPRITES))), false);
                var tint = band > 0 ? new SurfaceTint(water.tintSource(), band) : water.tintSource();
                var model = new FluidModel(water.layer(), sprite, sprite, water.overlayMaterial(), tint);
                Map<Fluid, FluidModel> map = new IdentityHashMap<>();
                map.put(Fluids.WATER, model);
                map.put(Fluids.FLOWING_WATER, model);
                renderers[i + CLASSES * band] = new FluidRenderer(new FluidStateModelSet(map, model));
            }
            built = b = new Built(set, renderers);
            return b;
        }
    }
}
