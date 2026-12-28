package org.realisticworldgen.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.client.clouds.FarPlane;
import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.FunnelDeck;
import org.realisticworldgen.client.clouds.FunnelFoot;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.FunnelGeometryE;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.List;

/**
 * The tornado funnel, wall cloud, debris base, dust skirt and rain wrap (SV-8a, SEVERE-VORTICES-V2 6.1). This is the only
 * class of the funnel that touches the game: the geometry is {@link FunnelGeometry}, the list of vortices {@link VortexFeed}.
 *
 * <p>Route A, the {@link WispRenderer} route: a translucent {@code BANNER_PATTERN} render type per texture, submitted from
 * {@code submitFeatures} TAIL by one line in {@code SurfLevelRendererMixin}. The only difference from the wisps is the sampler:
 * the bands turn and rise only if the texture wraps, so every funnel texture is bound with
 * {@code RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)} (pixel art, REPEAT on both axes).
 *
 * <p>RENDER FACTS (checked against 26.3): the pipeline culls back faces and does not write depth, so every quad is emitted in
 * both windings; it applies the vanilla fog ({@code entity.fsh}), so vertices are compressed to lie inside the render
 * distance's fog ({@link #fogFar}), which keeps the direction and so the screen position and size. Nothing here changes the
 * world and nothing is cancelled.
 *
 * <p>Look option E (nested shells, mound, dust foot, particles) is the default ({@link ParticleSettings#tornadoLook});
 * C (banded freight train), A and B stay switchable.
 */
public final class StormFunnelRenderer {
    private static final String[] LOOK = {"a", "b", "c", "c", "e"};
    private static final String[] E_NAMES = {"e_flat", "e_flat", "e_flat", "e_flat", "e_flat", "e_rain", "e_flat", "e_flat", "e_flat", "e_puff"};
    /** Look E draws far to near: the mound, the shells inward out, the foot, the puffs, the rain wrap. */
    private static final int[] E_ORDER = {FunnelGeometry.WALL, FunnelGeometryE.CORE, FunnelGeometry.BAND, FunnelGeometryE.WISP, FunnelGeometry.ROPE,
            FunnelGeometryE.SHEATH, FunnelGeometry.SKIRT, FunnelGeometry.DEBRIS, FunnelGeometryE.PUFF, FunnelGeometry.RAIN};
    private static final String[] PLAIN = {null, null, "wall_cloud", "debris_base", "dust_skirt", "rain_wrap"};
    private static final List<CloudCell> PARENTS = new ArrayList<>();
    private static final VortexFeed FEED = new VortexFeed();
    private static final FunnelGeometry.Scene SCENE = new FunnelGeometry.Scene();
    private static final FunnelGeometry.Params P = new FunnelGeometry.Params();
    private static final RenderType[][] TYPES = new RenderType[5][FunnelGeometry.LAYERS];
    private static final WeatherSample SAMPLE = new WeatherSample();
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static double[] dist = new double[16], rcs = new double[16];
    private static int[] tiers = new int[16];
    private static ClientLevel level;
    private static long ticked = Long.MIN_VALUE;
    private static double darkness;
    private static double[] flashLift = new double[16];
    private static final FlashWindow FLASHES = new FlashWindow();
    private static int drawLook;
    private static boolean skyOk;
    private static double skyLuma;

    private static String debug = "no frame";

    private StormFunnelRenderer() {}

    // A new level can tick before its first render. Leave queued geometry intact for its draw callback.
    static void forget() {
        level = null;
        ticked = Long.MIN_VALUE;
        FEED.clear();
        PARENTS.clear();
    }

    /** The tornadoes the client knows, nearest first (read-only; for the particle spawner of look E). */
    public static java.util.List<VortexFeed.Item> feedItems() {
        return FEED.items();
    }

    /** One line of what the last frame drew (for the real-frame fixture log; not used by the game). */
    public static String debugLine() {
        return debug;
    }

    /** The far plane the funnel is compressed to: inside the render distance's fog, never beyond the real far plane. */
    static double fogFar(double depthFar, int renderDistanceChunks) {
        return Math.max(FarPlane.MIN_DEPTH_FAR, Math.min(depthFar, 0.9 * Math.max(2, renderDistanceChunks) * 16.0 / FarPlane.LIMIT_FRACTION));
    }

    /**
     * The funnel pipeline WITHOUT vanilla fog (TL-core). The entity shader the banner route uses applies the render-distance fog
     * and, in rain, the 26.3 rain fog (it can end near 100 blocks): a funnel at 1,000 blocks was squeezed to about 173 and then
     * fully fogged, so nothing showed. This is the same pipeline as {@code BANNER_PATTERN} (entity vertex format, quads,
     * translucent, no depth write, back faces culled, reverse-Z compare) with a shader that only samples the texture times the
     * vertex colour. Distance haze is the geometry's job ({@link FunnelGeometry}); {@code -Drwg.tornado.fog=true} restores the old route.
     */
    private static RenderPipeline haze(OitStage stage) {
        var builder = RenderPipeline.builder()
                .withVertexShader(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "core/rwg_tornado"))
                .withFragmentShader(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "core/rwg_tornado"))
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withVertexBinding(0, DefaultVertexFormat.ENTITY)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withLocation(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "pipeline/tornado_no_fog"
                        + (stage == null ? "" : "_" + stage.name().toLowerCase(java.util.Locale.ROOT))));
        if (stage == null) {
            builder.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false));
        } else {
            builder.withSnippet(switch (stage) {
                case DEPTH_BOUNDS -> RenderPipelines.OIT_DEPTH_BOUNDS_SNIPPET;
                case TRANSMITTANCE -> RenderPipelines.OIT_TRANSMITTANCE_SNIPPET;
                case ACCUMULATE -> RenderPipelines.OIT_ACCUMULATE_SNIPPET;
            });
        }
        return builder.build();
    }

    private static final RenderPipeline NO_FOG = haze(null);
    static RenderPipeline hazePipeline(OitStage stage) {
        return stage == null ? NO_FOG : OitHaze.STAGES[stage.ordinal()];
    }

    private static final class OitHaze {
        static final RenderPipeline[] STAGES = java.util.Arrays.stream(OitStage.values())
                .map(StormFunnelRenderer::haze).toArray(RenderPipeline[]::new);
    }

    /**
     * The same pipeline with depth WRITE and a cutout shader (TL-r3): the solid layers of look E (neck, ropes, cores, sheaths, the mound) enter the
     * main depth, so the cloud pass that runs after them is not blended over a funnel that stands in front of the deck.
     */
    private static final RenderPipeline NO_FOG_CUT = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "pipeline/tornado_no_fog_cut"))
            .withVertexShader(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "core/rwg_tornado"))
            .withFragmentShader(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "core/rwg_tornado_cut"))
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withVertexBinding(0, DefaultVertexFormat.ENTITY)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true))
            .build();
    private static final boolean VANILLA_FOG = Boolean.getBoolean("rwg.tornado.fog");

    /** The layers of look E that write depth (the solid ones); the haze layers (dust, wisps, puffs, rain) stay blended without a depth write. */
    static boolean writesDepth(int look, int layer) {
        return look == 4 && FunnelDeck.writesDepth(layer);
    }

    private static RenderType type(int look, int layer) {
        var cached = TYPES[look][layer];
        if (cached != null) return cached;
        String name = look == 4 ? E_NAMES[layer] : switch (layer) {
            case FunnelGeometry.BAND -> "funnel_band_" + LOOK[look];
            case FunnelGeometry.ROPE -> "funnel_rope_" + LOOK[look];
            default -> PLAIN[layer];
        };
        var id = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "textures/weather/tornado/" + name + ".png");
        // REPEAT and NEAREST: the funnel bands turn and rise by scrolling UVs past [0,1].
        var builder = VANILLA_FOG ? RenderSetup.builder(SurfRenderer::sheetPipeline)
                : writesDepth(look, layer) ? RenderSetup.nonOitBuilder(NO_FOG_CUT).withForcedSolidModelPhase()
                : RenderSetup.builder(StormFunnelRenderer::hazePipeline);
        builder.withTexture("Sampler0", id, () -> RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST));
        if (VANILLA_FOG) builder.useLightmap();
        var type = RenderType.create("realistic_worldgen_tornado_" + name, builder.sortOnUpload().createRenderSetup());
        TYPES[look][layer] = type;
        return type;
    }

    /** FlashEvent times follow the weather clock, which can diverge from game time after sleep or a time jump. */
    static final class FlashWindow {
        @FunctionalInterface
        interface Source {
            void flashes(long from, long to, List<FlashEvent> out);
        }

        private final List<FlashEvent> events = new ArrayList<>();
        private double weatherTick;

        void sample(double weatherTick, Source source) {
            events.clear();
            if (!(weatherTick >= 0 && weatherTick < Long.MAX_VALUE)) return;
            this.weatherTick = weatherTick;
            long tick = (long) Math.floor(weatherTick);
            source.flashes(Math.max(0, tick - 4), tick + 1, events);
        }

        double lift(double x, double z) {
            double lift = 0;
            for (var f : events) {
                double d = Math.hypot(f.x() - x, f.z() - z);
                lift = Math.max(lift, 0.9 * Math.exp(-(weatherTick - f.tick()) / 1.5) * Math.max(0, 1 - d / 8_000.0));
            }
            return lift;
        }
    }

    /** Once per client tick, from the first frame of the tick: the feed, the ground under each axis and the rain at it. */
    private static void refresh(ClientLevel world, double camX, double camY, double camZ) {
        double reach = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0;
        if (level != world) {
            forget();
            level = world;
        }
        long now = world.getGameTime();
        if (now == ticked) return;
        ticked = now;
        PARENTS.clear();
        if (!AtmosphereView.ready()) {
            FEED.clear();
            return;
        }
        var pair = AtmosphereView.pair();
        double weatherTick = AtmosphereView.weatherTick(0);
        FEED.update(now, pair.a(), pair.b(), camX, camZ, weatherTick, WeatherSampler::vortices);
        if (FEED.items().isEmpty()) return;
        // At most one snapshot per tick, only for a distant tornado. Use the source's
        // wrapped positions, never backend upload state (a replacement may be in flight).
        for (int i = 0; i < FEED.items().size(); i++) {
            var it = FEED.items().get(i);
            if (it.kind != FunnelGeometry.KIND_TORNADO || it.distance <= FunnelDeck.KEEP_DISTANCE) continue;
            if (CloudStyleRouter.owns() && CloudDistanceFade.fadeEnd() > 0
                    && CloudStyleRouter.activeStyle() != null && !CloudStyleRouter.probeActive()
                    && CloudSources.active() instanceof AtmosphereCloudSource source && source.ready()) {
                source.cells(camX, camZ, AtmosphereCloudSource.CELL_RADIUS, PARENTS);
            }
            break;
        }
        darkness = AtmosphereView.sampleAt(camX, Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getY() : 64,
                camZ, 0, SAMPLE).skyDarkness;
        int sampled = 0, deckStack = 0;
        // where the chunks are not loaded the ground under a far funnel is a guess: the ground under the camera (a funnel foot
        // 126 blocks under the horizon was drawn when the guess was baseY - 125)
        double camGround = groundHeight(world, camX, camZ, Double.NaN);
        FLASHES.sample(weatherTick, AtmosphereView::flashes);
        if (flashLift.length < FEED.items().size()) flashLift = new double[FEED.items().size() * 2];
        int fi = 0;
        for (var it : FEED.items()) {
            flashLift[fi++] = FLASHES.lift(it.ax, it.az);
            groundUnder(world, it, camX, camY, camZ, camGround, reach);
            if (deckStack < 4) {
                deckStack++;
                it.deckBaseY = FunnelDeck.follow(it.deckBaseY, deckBaseAt(it));
            } else {
                it.deckBaseY = Double.NaN;
            }
            it.followCollar();
            if (it.distance < 700) {
                POS.set(it.ax, it.groundY - 1, it.az);
                if (world.hasChunkAt(POS)) {
                    var state = world.getBlockState(POS);
                    if (!state.isAir()) it.groundRgb = state.getMapColor(world, POS).col;
                }
                double canopy = 0;
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * 2 * i / 8, r = 2.25 * it.rc;
                    double px = it.ax + r * Math.cos(a), pz = it.az + r * Math.sin(a);
                    // a foot projected onto the drawn terrain edge (src != 0) carries its debris and skirt rings with it: they stand on footY, never on
                    // the un-projected ground estimate (r3 left them 30 blocks above the funnel tip, a bowl floating over the sky)
                    it.ground8[i] = FunnelFoot.ringGround(it.groundSrc, groundHeight(world, px, pz, it.footY));
                    int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
                    if (it.groundSrc == 0 && world.getChunkSource().hasChunk(bx >> 4, bz >> 4)) {
                        canopy = Math.max(canopy, Heights.free(world, Heightmap.Types.MOTION_BLOCKING, bx, bz) - it.ground8[i]);
                    }
                }
                it.canopy = Math.max(0, Math.min(40, canopy));
            } else {
                java.util.Arrays.fill(it.ground8, Double.NaN);
                it.canopy = 0;
            }
            if (sampled++ < 4) {
                var at = AtmosphereView.sampleAt(it.ax, it.groundY + 2, it.az, 0, SAMPLE);
                it.skyDark = at.skyDarkness;
                it.rain = it.distance < FunnelGeometry.BAND_TILE * 50 ? at.rainMmPerTick : 0;
            } else if (it.distance >= FunnelGeometry.BAND_TILE * 50) {
                it.rain = 0;
            }
        }
    }

    private static final LayerStack DECK = new LayerStack();

    /**
     * The lowest cloud-map deck base over the axis, read from the active cloud source on the render thread (the same call the cloud
     * snapshot makes every 20 ticks), NaN without a source or a deck. The funnel ends under it ({@link FunnelDeck}).
     */
    private static double deckBaseAt(VortexFeed.Item it) {
        try {
            var source = CloudSources.active();
            if (source == null) return Double.NaN;
            DECK.clear(it.groundY);
            source.layers(it.ax, it.az, it.groundY, DECK);
            return FunnelDeck.mapDeckBase(DECK);
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    /**
     * The ground under the axis. A loaded axis chunk is the truth; a far funnel (its chunk is not loaded) stands on the nearest loaded chunk
     * toward the camera, in 16 block steps (the terrain edge it appears to stand behind), then on the camera's ground, then a guess. The
     * drawn foot of that far funnel is projected onto the drawn terrain edge along the view ray ({@link FunnelFoot}), so no sky shows under it.
     */
    private static void groundUnder(ClientLevel world, VortexFeed.Item it, double camX, double camY, double camZ, double camGround, double reach) {
        double axis = it.distance < 700 ? groundHeight(world, it.ax, it.az, Double.NaN) : Double.NaN;
        var r = FunnelFoot.resolve(camX, camY, camZ, it.ax, it.az, it.rc, reach, axis, (x, z) -> groundHeight(world, x, z, Double.NaN));
        if (r.src() != 3) {
            it.groundY = r.groundY();
            it.groundSrc = r.src();
            it.footY = r.footY();
            return;
        }
        if (!Double.isNaN(camGround)) {
            it.groundY = camGround;
            it.groundSrc = 2;
        } else {
            if (Double.isNaN(it.groundY)) it.groundY = it.baseY - 125;
            it.groundSrc = 3;
        }
        it.footY = it.groundY;
    }

    private static double groundHeight(ClientLevel world, double x, double z, double fallback) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        if (!world.getChunkSource().hasChunk(bx >> 4, bz >> 4)) return fallback;
        int h = Heights.free(world, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        // a chunk that is there but still empty reports the world floor (-62): that is no ground, keep the guess
        return h <= world.getMinY() + 2 ? fallback : h;
    }

    /** Called from the level renderer once a frame: builds every visible tornado's quads and queues one draw per layer. */
    public static void submit(LevelRenderState render, SubmitNodeCollector out) {
        var minecraft = Minecraft.getInstance();
        var world = minecraft.level;
        if (world == null || !ParticleSettings.tornadoFunnelEnabled()) return;
        var camera = render.cameraRenderState.pos;
        refresh(world, camera.x(), camera.y(), camera.z());
        var items = FEED.items();
        int n = items.size();
        if (n == 0) return;
        if (dist.length < n) {
            dist = new double[n * 2]; rcs = new double[n * 2]; tiers = new int[n * 2];
        }
        float partial = render.worldPartialTicks;
        for (int i = 0; i < n; i++) {
            var it = items.get(i);
            dist[i] = Math.hypot(lerp(it.prevAx, it.ax, partial) - camera.x(), lerp(it.prevAz, it.az, partial) - camera.z());
            rcs[i] = it.rc;
        }
        boolean lookE = ParticleSettings.tornadoLook() == 4;
        if (lookE) FunnelGeometryE.assignTiers(dist, n, tiers);
        else FunnelGeometry.assignTiers(dist, rcs, n, tiers);
        long t0 = System.nanoTime();
        double pxRad = 4.0 * Math.toRadians(minecraft.options.fov().get()) / Math.max(480, minecraft.getWindow().getHeight());
        long dayTime = world.getDefaultClockTime();
        skyOk = false;
        if (render.skyRenderState != null && render.skyRenderState.skyColor != null) {
            var sc = render.skyRenderState.skyColor;
            skyLuma = 0.2126 * sc.x() + 0.7152 * sc.y() + 0.0722 * sc.z();
            skyOk = true;
        }
        double depthFar = render.cameraRenderState.depthFar > 0 ? render.cameraRenderState.depthFar
                : FarPlane.depthFar(minecraft.options.getEffectiveRenderDistance(), 128);
        if (VANILLA_FOG) depthFar = fogFar(depthFar, minecraft.options.getEffectiveRenderDistance());
        double night = Math.max(0, Math.min(1, world.getSkyDarken() / 11F));
        double fade = AtmosphereView.healthFade();
        double range = CloudStyleRouter.owns() ? CloudDistanceFade.fadeEnd() : 0;
        double end = PARENTS.isEmpty() ? 0 : range;
        double collarEnd = CloudStyleRouter.probeActive() ? 0 : VortexFeed.collarEnd(CloudStyleRouter.activeStyle(), range);
        SCENE.clear();
        for (int i = 0; i < n && SCENE.total < FunnelGeometry.MAX_QUADS; i++) {
            if (tiers[i] > 3) continue;
            var it = items.get(i);
            var p = P;
            p.cx = lerp(it.prevAx, it.ax, partial);
            p.cz = lerp(it.prevAz, it.az, partial);
            // Only the loaded axis tells us the funnel is crossing a ridge inside its parent cloud.
            FunnelGeometryE.fillShape(p, it.footY, it.groundY, it.baseY, it.deckBaseY, it.groundSrc);
            p.rc = it.rc;
            p.windFactor = it.windFactor();
            p.reach = it.reach;
            if (lookE) it.applyRoot(p, partial);
            p.stage = it.stage;
            p.kind = it.kind;
            p.vx = it.vx;
            p.vz = it.vz;
            p.vmax = it.vmax;
            p.sense = it.sense;
            p.spin = lerp(it.prevSpin, it.spin, partial);
            p.time = (world.getGameTime() + partial) / 20.0;
            p.tier = tiers[i];
            p.camX = camera.x();
            p.camY = camera.y();
            p.camZ = camera.z();
            p.depthFar = depthFar;
            double coverage = FunnelDeck.distantCoverage(p, dist[i], end, PARENTS);
            p.alpha = it.alpha * fade * coverage;
            p.rain = it.rain;
            p.darkness = darkness;
            p.night = night;
            p.flash = i < flashLift.length ? flashLift[i] : 0;
            p.groundRgb = it.groundRgb;
            int cloud = org.realisticworldgen.client.clouds.CloudStyleRouter.lastCloudColor();
            p.cloudRgb = cloud >= 0 ? cloud : (int) (0.8 * (CloudFog.color() >> 16 & 255)) << 16 | (int) (0.8 * (CloudFog.color() >> 8 & 255)) << 8 | (int) (0.8 * (CloudFog.color() & 255));
            p.id = it.id;
            p.canopy = it.canopy;
            p.pxRad = pxRad;
            if (lookE) lightE(p, world, it, dayTime, camera.y());
            System.arraycopy(it.ground8, 0, p.ground8, 0, 8);
            if (lookE && p.tier < 3) FunnelGeometryE.build(p, SCENE, it.collar(partial, dist[i], collarEnd));
            else if (lookE) FunnelGeometryE.build(p, SCENE, coverage < 1);
            else FunnelGeometry.build(p, SCENE);
        }
        long buildNs = System.nanoTime() - t0;
        if (lookE) {
            var q = SCENE.layers;
            debug = String.format(java.util.Locale.ROOT, "LOOK-E funnels %d d0 %.0f tier %d quads %d [mound/flat %d body %d core %d wisp %d sheath %d rope %d dust %d skirt %d puff %d rain %d] buildMs %.2f hazeW %.2f fogEnd %.0f backdropLuma %.3f funnelLuma %.3f gap %.3f guard %.2f particles %d ef %d H %.0f rc %.0f vmax %.0f canopy %.0f Hv %.0f rcv %.0f aspect %.2f WALL_ATTACHED n/a (no parent-cell query; mound standalone) groundY %.0f gsrc %d simBaseY %.0f deckBaseY %.0f topY %.0f footY %.0f",
                    n, dist[0], tiers[0], SCENE.total, q[FunnelGeometry.WALL].quads, q[FunnelGeometry.BAND].quads, q[FunnelGeometryE.CORE].quads,
                    q[FunnelGeometryE.WISP].quads, q[FunnelGeometryE.SHEATH].quads, q[FunnelGeometry.ROPE].quads, q[FunnelGeometry.DEBRIS].quads,
                    q[FunnelGeometry.SKIRT].quads, q[FunnelGeometryE.PUFF].quads, q[FunnelGeometry.RAIN].quads, buildNs / 1e6, P.hazeW,
                    CloudFog.environmentalEnd(), FunnelGeometryE.lastBackdrop, FunnelGeometryE.lastLuma,
                    Math.abs(FunnelGeometryE.lastLuma - FunnelGeometryE.lastBackdrop), FunnelGeometryE.lastGuard,
                    TornadoParticles.live(), FunnelGeometryE.ef(items.get(0).vmax), items.get(0).baseY - items.get(0).groundY, items.get(0).rc,
                    items.get(0).vmax, items.get(0).canopy, P.baseY - P.groundY, FunnelGeometryE.rcv(P),
                    (P.baseY - P.groundY) * 0.85 / (2 * 1.265 * FunnelGeometryE.rcv(P)),
                    items.get(0).groundY, items.get(0).groundSrc, items.get(0).baseY, items.get(0).deckBaseY, P.baseY, items.get(0).footY);
        } else debug = String.format(java.util.Locale.ROOT, "funnels %d d0 %.0f tier0 %d quads %d walls %d band %d darkness %.2f night %.2f rain0 %.3f baseY %.0f groundY %.0f rc %.0f fogFar %.0f",
                n, dist[0], tiers[0], SCENE.total, SCENE.layers[FunnelGeometry.WALL].quads, SCENE.layers[FunnelGeometry.BAND].quads,
                darkness, night, items.get(0).rain, items.get(0).baseY, items.get(0).groundY, items.get(0).rc, depthFar);
        if (SCENE.total == 0) return;
        drawLook = ParticleSettings.tornadoLook();
        boolean debris = ParticleSettings.tornadoDebrisEnabled();
        for (int li = 0; li < FunnelGeometry.LAYERS; li++) {
            int layer = drawLook == 4 ? E_ORDER[li] : li;
            if (SCENE.layers[layer].quads == 0) continue;
            if (!debris && (layer == FunnelGeometry.DEBRIS || layer == FunnelGeometry.SKIRT)) continue;
            SurfRenderer.overWater(out, new PoseStack(), type(drawLook, layer), DRAW[layer]);
        }
    }

    /** The palette light, the haze toward the fog colour and the backdrop luma for one tornado (look E). */
    private static void lightE(FunnelGeometry.Params p, ClientLevel world, VortexFeed.Item it, long dayTime, double camY) {
        double t = dayTime % 24000L;
        double elev = CloudPalette.sunElevationDeg(t);
        double rainFrac = Math.max(0, Math.min(1, it.rain / FunnelGeometry.RAIN_REF));
        var light = CloudPalette.light(elev, CloudPalette.skyLightFactor(t), rainFrac);
        double[] lt = p.lt;
        lt[0] = light.keyR(); lt[1] = light.keyG(); lt[2] = light.keyB();
        lt[3] = light.ambientR(); lt[4] = light.ambientG(); lt[5] = light.ambientB();
        lt[6] = light.bounceR(); lt[7] = light.bounceG(); lt[8] = light.bounceB();
        lt[9] = light.rimStrength();
        // under a storm deck the funnel is lit by the deck's own light: the sky darkness at the axis dims the key most
        double storm = Math.max(0, Math.min(1, it.skyDark));
        for (int c = 0; c < 3; c++) {
            lt[c] *= 1 - 0.85 * storm;
            lt[3 + c] *= 1 - 0.55 * storm;
            lt[6 + c] *= 1 - 0.5 * storm;
        }
        boolean morning = t >= 18000 || t < 6000;
        double sgn = morning ? 1 : -1;
        // the key is the sun by day and the moon (opposite the sun) at night
        boolean sun = elev > -2;
        double e = Math.toRadians(Math.abs(elev));
        double kx = (sun ? 1 : -1) * sgn * Math.cos(e), ky = Math.max(0.05, Math.sin(e)), kz = 0.2;
        double kl = Math.sqrt(kx * kx + ky * ky + kz * kz);
        lt[10] = kx / kl; lt[11] = ky / kl; lt[12] = kz / kl;
        double d = Math.hypot(p.cx - p.camX, p.cz - p.camZ);
        double mid = p.groundY + 0.5 * Math.max(20, p.baseY - p.groundY);
        double trueDist = Math.sqrt(d * d + (mid - p.camY) * (mid - p.camY));
        p.hazeW = HazeModel.weight(trueDist, p.camY, mid, p.groundY, rainFrac, CloudFog.environmentalEnd());
        int fog = CloudFog.color();
        p.hazeRgb = fog;
        double backdrop = 0.2126 * (fog >> 16 & 255) / 255.0 + 0.7152 * (fog >> 8 & 255) / 255.0 + 0.0722 * (fog & 255) / 255.0;
        double upDeg = Math.toDegrees(Math.atan2(mid - camY, Math.max(1, d)));
        if (upDeg >= 8 && skyOk) backdrop = skyLuma;
        p.backdrop = backdrop;
        p.guardDelta = elev > 6 ? 0.20 : elev > -6 ? 0.12 : 0.15;
    }

    private static double lerp(double a, double b, float t) {
        return a + (b - a) * t;
    }

    private static final SubmitNodeCollector.CustomGeometryRenderer[] DRAW = new SubmitNodeCollector.CustomGeometryRenderer[FunnelGeometry.LAYERS];

    static {
        for (int layer = 0; layer < FunnelGeometry.LAYERS; layer++) {
            final int l = layer;
            DRAW[layer] = (pose, buffer) -> {
                var mesh = SCENE.layers[l];
                for (int q = 0; q < mesh.quads; q++) {
                    int i = q * 4;
                    // Both windings of every quad: the pipeline culls back faces and the viewer may be on either side.
                    for (int k = 0; k < 4; k++) vertex(buffer, pose, mesh, i + k);
                    for (int k = 3; k >= 0; k--) vertex(buffer, pose, mesh, i + k);
                }
            };
        }
    }

    private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, FunnelGeometry.Mesh m, int i) {
        buffer.addVertex(pose, m.x[i], m.y[i], m.z[i]).setColor(m.argb[i]).setUv(m.u[i], m.v[i]).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0, 1, 0);
    }
}
