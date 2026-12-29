package org.realisticworldgen.client.clouds;

import org.realisticworldgen.client.DustWallRenderer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.realisticworldgen.client.AtmosphereFacade;
import org.realisticworldgen.client.CloudFog;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.CloudOptionValues.Status;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.gpu.CloudGpuFrame;
import org.realisticworldgen.client.clouds.gpu.CloudPipelines;
import org.realisticworldgen.client.clouds.gpu.CloudProbe;
import org.realisticworldgen.client.clouds.gpu.CloudProbeScene;
import org.realisticworldgen.client.clouds.gpu.GpuTileBuffers;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The cloud style router (CLOUD-RENDERER.md 1.1, 2.1, 2.5 and 3; CR9 skeleton, CR20 router). The three CloudRenderer
 * hooks ({@code CloudRendererHookMixin}) call it, and it owns the GPU state every style shares: the {@code CloudFrame}
 * uniform ring, the {@link TileStore} of cached tile meshes with its per-frame upload budget, and the spike probe.
 *
 * <p><b>Ownership.</b> {@link #owns()}: the level is a planet level and vanilla's Clouds is not OFF. Then the mod draws
 * the planet's clouds, vanilla's never, and the shadow mask, ground shadows and rays follow the same rule (no shadow from
 * an invisible cloud). Other dimensions keep vanilla clouds.
 *
 * <p><b>Which backend.</b> Each style registers a {@link BackendFactory} ({@link #register}); {@link CloudStyleSwitch}
 * decides, every prepare, which one draws: the Cloud Style option, or style A at Detail Low under vanilla's FAST clouds
 * (3.3); a style that failed falls down the chain of 2.5 with a toast, and the option label shows the style drawn and
 * why ({@link CloudOptions#publish}). A change of the option switches without a restart (3.4): the new backend is created
 * at the next prepare, warmed up behind the old one, and takes over after its first uploads. A style with
 * no registered factory counts as failed, so it falls back like any other.
 *
 * <p><b>Precompile and teardown.</b> Backends start once their pipelines are ready. The slow volumetric march compiles
 * on a worker while the current sky stays visible. A level or source change tears down the backends and shared store.
 * The compiled marches live across disconnects and are closed before the graphics device at game exit.
 *
 * <p>Render thread only, except {@link #requestStyle}, {@link #requestProbe} and {@link #requestProbeOff}, which only
 * post a request. Nothing here throws out of a hook: a failure of the probe or a backend is logged and that part switched
 * off (a backend's style is then held as failed until it is chosen again).
 */
public final class CloudStyleRouter {
    /**
     * The one cloud map of the client (CLOUD-MAP.md 2.1), shared by styles A and B and kept across a style switch: a new
     * source id clears it. Allocated on first use (about 24 MB). Thread-confined to the cloud worker thread: only worker jobs
     * read or write it.
     */
    public static org.realisticworldgen.client.clouds.map.CloudMap cloudMap() {
        return MapHolder.MAP;
    }

    private static final class MapHolder {
        static final org.realisticworldgen.client.clouds.map.CloudMap MAP =
                new org.realisticworldgen.client.clouds.map.CloudMap(0, 0, 0);
    }

    private CloudStyleRouter() {}

    /** Style ids in the frame uniform. */
    public static final int STYLE_A = 0, STYLE_B = 1, STYLE_C = 2;

    /** What every backend gets each frame. Smoothed Cloud Distance in chunks and camera position in world blocks.
     *  {@code viewRotationProjection} maps camera-relative world to clip space. */
    public record Frame(int cloudColor, CloudStatus status, int range, double cameraX, double cameraY, double cameraZ,
                        long gameTime, float partialTicks, double depthFar, Matrix4f viewRotationProjection,
                        TileStore<GpuBuffer> store, CloudGpuFrame uniforms) {}

    /** How a style is made: the pipelines it needs compiled, and the backend itself. */
    public interface BackendFactory {
        /** Every pipeline the backend draws with; all must compile before it is created. */
        List<RenderPipeline> pipelines();

        /** A new backend (render thread, no pass open). */
        CloudBackend create();
    }

    /** A factory from a pipeline list and a constructor. */
    public static BackendFactory factory(List<RenderPipeline> pipelines, Supplier<CloudBackend> create) {
        List<RenderPipeline> list = List.copyOf(pipelines);
        Objects.requireNonNull(create, "create");
        return new BackendFactory() {
            @Override
            public List<RenderPipeline> pipelines() {
                return list;
            }

            @Override
            public CloudBackend create() {
                return create.get();
            }
        };
    }

    private static final TileStore<GpuBuffer> STORE = new TileStore<>();
    private static final GpuTileBuffers GPU = new GpuTileBuffers();
    private static final CloudGpuFrame UNIFORMS = new CloudGpuFrame();
    private static final Map<CloudStyle, BackendFactory> FACTORIES = new EnumMap<>(CloudStyle.class);
    private static SystemToast.SystemToastId toast;
    private static final CloudStyleSwitch<CloudBackend> SWITCH = new CloudStyleSwitch<>(new GameBackends());

    private static volatile LongSupplier sourceKey = () -> 0L;
    private static CloudProbe probe, brokenProbe;
    /** Where the running probe was placed, to put it back after a teardown frees the shared store. */
    private static CloudProbeScene probeScene;
    private static volatile CloudProbeScene probeRequest;
    private static volatile boolean probeOffRequest;
    private static Frame frame;
    /** The frame values written to {@code CloudFrame} this frame (style C builds its march frame from the same numbers). */
    private static volatile CloudFrameValues lastValues;
    private static ClientLevel lastLevel;
    private static boolean clearTilesOnPrepare;
    private static long lastFrameNanos;
    /** Counts level changes, so a new level always changes the switch's context. */
    private static long levelEpoch;
    private static Status published;
    private static CloudStyleSwitch.Device device;
    private static boolean warned, fast;
    private static boolean recheckShaders;
    private static final String SHADER_FAILURE = "its shaders did not compile on this graphics card";
    /** Diagnostics for the real-client fixtures: how often vanilla's cloud hooks reached the router (render thread writes). */
    public static volatile long diagPrepareCalls, diagRenderCalls;

    /**
     * Wires the router to the game once, at client start: the cloud source's id (a change tears the backends down), and
     * the option listeners (choosing a style again retries it).
     */
    public static void init(LongSupplier cloudSourceKey) {
        sourceKey = cloudSourceKey == null ? () -> 0L : cloudSourceKey;
        CloudOptions.onStyleChanged(CloudStyleRouter::requestStyle);
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "cloud_pipelines"),
                (ResourceManagerReloadListener) resources -> shadersReloaded());
        ClientTickEvents.END_CLIENT_TICK.register(client -> CloudPipelines.poll(
                client.isGameLoadFinished() && client.gui.overlay() == null
                && CloudOptions.STYLE.get() == CloudStyle.SOFT_VOLUMETRIC
                && client.options.getCloudStatus() == CloudStatus.FANCY));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            releaseCoverage();
            CloudPipelines.stop();
        });
    }

    private static void shadersReloaded() {
        CloudPipelines.reloaded();
        // A pack can fix a broken shader. Budget and rendering failures still require an explicit retry.
        for (CloudStyle style : CloudStyle.values()) {
            if (SHADER_FAILURE.equals(SWITCH.failure(style))) SWITCH.retry(style);
        }
        recheckShaders = true;
    }

    /** Registers the backend of a style (client start). A style without one falls back as if it failed to compile. */
    public static void register(CloudStyle style, BackendFactory factory) {
        if (style != null) {
            if (factory == null) {
                FACTORIES.remove(style);
            } else {
                FACTORIES.put(style, factory);
            }
        }
    }

    /** The player chose a style (any thread): retried at the next prepare when it had failed. */
    public static void requestStyle(CloudStyle style) {
        SWITCH.retry(style);
    }

    /**
     * Whether the mod's renderer owns the cloud slot: a planet level and vanilla's Clouds not OFF (design 2.1, 3.3). True
     * even before the first data and when no style could start: then nothing draws, never vanilla's clouds.
     */
    public static boolean owns() {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        return level != null && client.options.getCloudStatus() != CloudStatus.OFF && planetLevel(level);
    }

    /** Vanilla's flat clouds never draw on a planet level: the mod's renderer owns the sky there. */
    public static boolean suppressVanilla() {
        return owns();
    }

    /** The Cloud Detail the backends use: Low under vanilla's FAST clouds (3.3), the option otherwise. */
    public static CloudDetail effectiveDetail() {
        return CloudStyleSwitch.effectiveDetail(fast, CloudOptions.DETAIL.get());
    }

    /** Keep the outgoing mesh at its previous detail while the other mesh warms up.
     *  Only the replacement needs a full rebuild for Fast. Both still track the current view. */
    public static CloudDetail meshDetail(CloudBackend backend, CloudDetail previous, CloudDetail requested) {
        CloudStyle next = SWITCH.pendingStyle();
        return previous != null && SWITCH.active() == backend
                && (next == CloudStyle.VANILLA_EVOLVED || next == CloudStyle.PUFFY_VOXEL) ? previous : requested;
    }

    /** A pending warm-up, a fallback chosen by Fast, and a probe must not issue an optional pass. */
    public static boolean coverageActive(CloudBackend backend) {
        return CloudOptions.SMOOTH_TRANSITIONS.get() && frame != null && frame.status() == CloudStatus.FANCY && !probeActive()
                && SWITCH.active() == backend && SWITCH.activeStyle() == CloudStyle.VANILLA_EVOLVED
                && CloudOptions.STYLE.get() == CloudStyle.VANILLA_EVOLVED;
    }

    public static boolean coverageFailed() {
        return CloudPipelines.coverageFailed()
                || SWITCH.active() instanceof org.realisticworldgen.client.clouds.style.a.StyleABackend active
                && active.coverageFailed();
    }

    private static void releaseCoverage() {
        if (SWITCH.active() instanceof org.realisticworldgen.client.clouds.style.a.StyleABackend active) {
            active.releaseCoverage();
        }
    }

    /** The style drawing now, or null. */
    public static CloudStyle activeStyle() {
        return SWITCH.activeStyle();
    }

    private static boolean planetLevel(ClientLevel level) {
        return level.dimensionTypeRegistration().unwrapKey()
                .map(key -> "realistic_worldgen:planet".equals(key.identifier().toString())).orElse(false);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Hooks
    // ---------------------------------------------------------------------------------------------------------------

    private static volatile int lastCloudColor = -1;

    /** Vanilla's cloud colour (RGB, darkened by rain and thunder) of the last frame, or -1 before the first (the tornado mound's deck tint). */
    public static int lastCloudColor() {
        return lastCloudColor;
    }

    public static LowDeck lowDeck(boolean merged) {
        if (clearTilesOnPrepare) return LowDeck.CLEAR;
        var backend = SWITCH.active();
        return backend != null && owns() ? backend.lowDeck(merged) : LowDeck.CLEAR;
    }

    private static void clearFrame() {
        frame = null;
        lastValues = null;
        lastCloudColor = -1;
        lastFrameNanos = 0;
        CloudDistanceFade.set(0);
    }

    /** The destination's sky tick can precede prepare, and clouds may be off entirely. */
    public static void levelChanged(ClientLevel level) {
        if (level == lastLevel) return;
        clearTilesOnPrepare |= lastLevel != null;
        lastLevel = level;
        levelEpoch++;
        clearFrame();
    }

    /** CloudRenderer.prepare HEAD (no render pass open). Returns true when vanilla's prepare must be skipped. */
    public static boolean prepare(int color, CloudStatus status, float bottomY, int range, Vec3 camera, long gameTime, float partialTicks) {
        diagPrepareCalls++;
        ClientLevel level = Minecraft.getInstance().level;
        levelChanged(level);
        frame = null;
        lastCloudColor = color & 0xFFFFFF;
        if (clearTilesOnPrepare) {
            // Keep GPU disposal here even when the level callback arrived first.
            closeProbe();
            STORE.clear(GPU);
            clearTilesOnPrepare = false;
        }
        applyRequests();
        fast = status == CloudStatus.FAST;
        if (level != null) {
            route(level, status);
        }
        boolean drawing = probe != null || owns();
        if (drawing && camera != null) {
            try {
                CloudPipelines.prepareNoise();
                frame = buildFrame(color, status, range, camera, gameTime, partialTicks);
                CloudFrameValues values = frameValues(frame);
                lastValues = values;
                UNIFORMS.write(values);
                if (probe != null) {
                    STORE.markSeen(CloudProbe.PROBE_KEY, gameTime);
                }
                STORE.drain(GPU, TileStore.budgetBytes(effectiveDetail()), gameTime);
                if (probe != null) {
                    guardedProbe(() -> probe.prepare(STORE, UNIFORMS, frame.cameraX(), frame.cameraY(), frame.cameraZ(),
                            frame.viewRotationProjection()));
                }
                if (owns()) {
                    Frame f = frame;
                    // The pending backend warms up (its worker meshes the near ring first) while the active one draws.
                    guardedBackend(SWITCH.pending(), b -> b.prepare(f));
                    guardedBackend(SWITCH.active(), b -> b.prepare(f));
                }
                // After a long Clouds Off interval, let both styles renew their live handles first.
                // A clean map tile need not be meshed again, even after the store's unseen timeout.
                STORE.evictUnseen(GPU, gameTime);
            } catch (RuntimeException e) {
                fail("prepare", e);
                frame = null;
            }
        } else if (STORE.size() > 0 || STORE.pending() > 0) {
            // Nothing draws (the probe gone, no planet): drop uploads no one will draw and free the abandoned meshes
            // once they have gone unseen, instead of holding them until the next disconnect.
            try {
                STORE.idle(GPU, gameTime);
            } catch (RuntimeException e) {
                fail("store idle", e);
            }
        }
        return suppressVanilla();
    }

    /** Runs the style decisions of this frame and acts on them: teardown, toasts, the option label. */
    private static void route(ClientLevel level, CloudStatus status) {
        boolean planet = planetLevel(level);
        long key = 0;
        if (planet) {
            try {
                key = sourceKey.getAsLong();
            } catch (RuntimeException e) {
                key = 0;
            }
        }
        long context = levelEpoch * 0x9E3779B97F4A7C15L ^ key;
        CloudStyle chosen = CloudOptions.STYLE.get();
        try {
            // Resource pack screens can keep rendering even with no client ticks.
            CloudPipelines.poll(false);
            CloudStyle before = SWITCH.activeStyle();
            long capsBefore = SWITCH.timedOut();
            if (recheckShaders) {
                // The vanilla cache has replaced all mesh and composite shaders. Validate outside a render pass.
                // If a private job still owns a snapshot, repeat validation when it retires.
                recheckShaders = CloudPipelines.compiling(CloudPipelines.MARCH)
                        || CloudPipelines.compiling(CloudPipelines.MARCH_REFERENCE);
                GameBackends.recheck(before, SWITCH.active());
                GameBackends.recheck(SWITCH.pendingStyle(), SWITCH.pending());
            }
            GameBackends.preparingStandby = false;
            SWITCH.update(new CloudStyleSwitch.Inputs(planet, status == CloudStatus.FAST, chosen, context,
                    System.nanoTime() / 1_000_000L, device()));
            if (SWITCH.takeTornDown()) {
                STORE.clear(GPU);
                if (probe != null && probeScene != null) {
                    // The store held the probe's mesh too: place it again, so a source change mid-test keeps it.
                    closeProbe();
                    probe = new CloudProbe(probeScene);
                }
            }
            CloudStyle after = SWITCH.activeStyle();
            if (after != null && after != before) {
                RealisticWorldgen.LOGGER.info("Cloud style now {} (chosen {}, hand-over {} ms{})", after.key, chosen.key,
                        SWITCH.lastSwitchMillis(), SWITCH.timedOut() > capsBefore ? ", over 2 s" : "");
            }
            for (CloudStyleSwitch.Notice notice : SWITCH.takeNotices()) {
                tell(notice);
            }
            Status now = planet ? SWITCH.status() : null;
            // On a cold join every fallback can still be waiting. No shader has failed.
            if (planet && SWITCH.active() == null && (GameBackends.preparingStandby || CloudPipelines.standbyBlocked())) {
                now = Status.unchanged(chosen);
            }
            if (!Objects.equals(now, published)) {
                published = now;
                CloudOptions.publish(now);
            }
        } catch (RuntimeException e) {
            fail("style router", e);
        }
    }

    /** CloudRenderer.render HEAD, inside the active cloud pass. Returns true to cancel vanilla. */
    public static boolean render(CloudStatus status, RenderPass pass) {
        diagRenderCalls++;
        Frame f = frame;
        if (f != null) {
            if (probe != null) {
                guardedProbe(() -> probe.render(pass, STORE, UNIFORMS, f.cameraX(), f.cameraY(), f.cameraZ()));
            }
            if (owns()) {
                guardedBackend(SWITCH.active(), b -> b.render(pass, f));
            }
        }
        if (suppressVanilla()) DustWallRenderer.drawAfterCloudsGuarded(pass);
        return suppressVanilla();
    }

    // Off skips prepare. The next visible frame starts at its own slider value.
    // Keep the edge across zero-alpha frames, and leave same-level meshes resident.
    static void finishDistance(CloudStatus status) {
        if (status == CloudStatus.OFF) {
            SWITCH.pauseWarmup(lastFrameNanos / 1_000_000L);
            lastFrameNanos = 0;
            CloudDistanceFade.set(0);
        }
    }

    /** CloudRenderer.endFrame HEAD (never cancelled): rotate every ring buffer. */
    public static void endFrame() {
        try {
            // After a level swap the destination may never run prepare (Clouds Off or zero cloud alpha).
            // Retire the previous level here, outside the render pass, without resetting the new level.
            if (clearTilesOnPrepare) {
                closeLevelResources();
                clearTilesOnPrepare = false;
                return;
            }
            if (lastFrameNanos != 0) {
                finishDistance(Minecraft.getInstance().gameRenderer.gameRenderState().optionsRenderState.cloudStatus);
            }
            UNIFORMS.rotate();
            if (probe != null) {
                probe.endFrame();
            }
        } catch (RuntimeException e) {
            fail("endFrame", e);
        }
        guardedBackend(SWITCH.pending(), CloudBackend::endFrame);
        guardedBackend(SWITCH.active(), CloudBackend::endFrame);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Probe and lifecycle
    // ---------------------------------------------------------------------------------------------------------------

    /** Switches the probe on at a placement (any thread; takes effect at the next prepare). */
    public static void requestProbe(CloudProbeScene scene) {
        probeOffRequest = false;
        probeRequest = scene;
    }

    /** Switches the probe off (any thread; takes effect at the next prepare). */
    public static void requestProbeOff() {
        probeRequest = null;
        probeOffRequest = true;
    }

    public static boolean probeActive() {
        return probe != null || probeRequest != null;
    }

    private static void closeBrokenProbe() {
        if (brokenProbe != null) {
            CloudProbe broken = brokenProbe;
            brokenProbe = null;
            try {
                broken.close();
            } catch (RuntimeException e) {
                fail("probe close", e);
            }
            STORE.release(GPU, CloudProbe.PROBE_KEY);
        }
    }

    private static void applyRequests() {
        closeBrokenProbe();
        if (probeOffRequest) {
            probeOffRequest = false;
            closeProbe();
        }
        CloudProbeScene request = probeRequest;
        if (request != null) {
            probeRequest = null;
            closeProbe();
            CloudPipelines.retryFailed();
            probe = new CloudProbe(request);
            probeScene = request;
        }
    }


    /** Closes the probe and frees only its own mesh: the store is shared with the style backends. */
    private static void closeProbe() {
        if (probe != null) {
            try {
                probe.close();
            } catch (RuntimeException e) {
                fail("probe close", e);
            }
            probe = null;
        }
        STORE.release(GPU, CloudProbe.PROBE_KEY);
    }

    /**
     * Disconnect: free every GPU object and forget every tile (render thread). Every backend is closed; the next planet
     * frame creates the chosen style's backend afresh. Styles that failed stay failed for the game session.
     */
    public static void forget() {
        releaseCoverage();
        clearFrame();
        lastLevel = null;
        clearTilesOnPrepare = false;
        probeRequest = null;
        probeOffRequest = false;
        closeLevelResources();
    }

    private static void closeLevelResources() {
        closeBrokenProbe();
        closeProbe();
        try {
            SWITCH.forget();
        } catch (RuntimeException e) {
            fail("backend close", e);
        }
        STORE.clear(GPU);
        UNIFORMS.close();
        published = null;
        CloudOptions.publish(null);
    }

    /** The {@code CloudFrame} values of the current frame, or null before the first planet frame (render thread). */
    public static CloudFrameValues frameValues() {
        return lastValues;
    }

    /** The shared tile store (render thread). */
    public static TileStore<GpuBuffer> store() {
        return STORE;
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** Creates, asks and closes the real backends for {@link CloudStyleSwitch}. */
    private static final class GameBackends implements CloudStyleSwitch.Backends<CloudBackend> {
        private enum Shaders { READY, COMPILING, FAILED }
        private static boolean preparingStandby;

        @Override
        public CloudStyleSwitch.Created<CloudBackend> create(CloudStyle style) {
            BackendFactory factory = FACTORIES.get(style);
            if (factory == null) {
                return CloudStyleSwitch.Created.failed("it is not in this build yet");
            }
            // A cold Soft request can visit all three factories in the same update. Do not
            // let a fallback synchronously compile the remaining siblings in this frame.
            if (style == CloudStyle.SOFT_VOLUMETRIC) preparingStandby = !CloudPipelines.prepareStandby();
            if (preparingStandby) return CloudStyleSwitch.Created.notYet();
            return switch (check(style, factory)) {
                case READY -> CloudStyleSwitch.Created.of(factory.create());
                case COMPILING -> CloudStyleSwitch.Created.notYet();
                case FAILED -> CloudStyleSwitch.Created.failed(SHADER_FAILURE);
            };
        }

        private static void recheck(CloudStyle style, CloudBackend backend) {
            if (backend != null && check(style, FACTORIES.get(style)) == Shaders.FAILED) {
                SWITCH.fail(backend, SHADER_FAILURE);
            }
        }

        private static Shaders check(CloudStyle style, BackendFactory factory) {
            boolean waiting = false;
            for (RenderPipeline pipeline : factory.pipelines()) {
                if (CloudPipelines.compiled(pipeline) != null) continue;
                if (!CloudPipelines.compiling(pipeline)) {
                    RealisticWorldgen.LOGGER.error("Cloud style {} failed to compile {}", style.key, pipeline.getLocation());
                    return Shaders.FAILED;
                }
                waiting = true;
            }
            return waiting ? Shaders.COMPILING : Shaders.READY;
        }

        @Override
        public boolean nearReady(CloudBackend backend) {
            return backend.nearReady();
        }

        @Override
        public String fallbackReason(CloudBackend backend) {
            return backend.fallbackReason();
        }

        @Override
        public void close(CloudBackend backend) {
            backend.close();
        }

        @Override
        public void retried(CloudStyle style) {
            CloudPipelines.retryFailed();
        }
    }

    /** The device class from the graphics backend, read once (it changes only with a restart). */
    private static CloudStyleSwitch.Device device() {
        if (device == null) {
            CloudStyleSwitch.Device d = CloudStyleSwitch.Device.OTHER;
            try {
                DeviceType type = RenderSystem.getDevice().getDeviceInfo().type();
                d = CloudStyleSwitch.Device.of(type == null ? null : type.name());
            } catch (RuntimeException e) {
                d = CloudStyleSwitch.Device.OTHER;
            }
            device = d;
        }
        return device;
    }

    /** One toast and one log line per fallback. */
    private static void tell(CloudStyleSwitch.Notice notice) {
        String failed = notice.failed() == null ? "?" : notice.failed().key;
        RealisticWorldgen.LOGGER.warn("Cloud style {} could not run ({}); drawing {} instead", failed, notice.detail(),
                notice.effective() == null ? "no clouds" : notice.effective().key);
        try {
            Component name = Component.translatable(notice.failed() == null ? CloudStyle.VANILLA_EVOLVED.lang()
                    : notice.failed().lang());
            Component message = notice.effective() == null
                    ? Component.translatable("options.realistic_worldgen.cloudStyle.toast.none", name)
                    : Component.translatable("options.realistic_worldgen.cloudStyle.toast.fallback", name,
                    Component.translatable(notice.effective().lang()));
            if (toast == null) {
                toast = new SystemToast.SystemToastId(8000L);
            }
            SystemToast.addOrUpdate(Minecraft.getInstance().gui.toastManager(), toast,
                    Component.translatable("options.realistic_worldgen.cloudStyle.toast.title"), message);
        } catch (RuntimeException e) {
            fail("toast", e);
        }
    }

    private static int styleId(CloudStyle style) {
        if (style == null) {
            return STYLE_A;
        }
        return switch (style) {
            case VANILLA_EVOLVED -> STYLE_A;
            case PUFFY_VOXEL -> STYLE_B;
            case SOFT_VOLUMETRIC -> STYLE_C;
        };
    }

    private static Frame buildFrame(int color, CloudStatus status, int range, Vec3 camera, long gameTime, float partialTicks) {
        Minecraft client = Minecraft.getInstance();
        var cameraState = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        double depthFar = cameraState.depthFar > 0 ? cameraState.depthFar
                : FarPlane.depthFar(client.options.getEffectiveRenderDistance(), range);
        Matrix4f viewProjection = client.gameRenderer.mainCamera().getViewRotationProjectionMatrix(new Matrix4f());
        long now = System.nanoTime();
        int cloudRange = CloudDistanceFade.advanceCloudDistance(range, now - lastFrameNanos);
        lastFrameNanos = now;
        return new Frame(color, status, cloudRange, camera.x, camera.y, camera.z, gameTime, partialTicks, depthFar, viewProjection,
                STORE, UNIFORMS);
    }

    private static CloudFrameValues frameValues(Frame f) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        double dayTime = level == null ? 6000 : level.getDefaultClockTime() + f.partialTicks();
        // WX-9: on a planet the cloud light reads the camera sample's sky darkness (rain and overcast), never the sky's rain level,
        // so the sky's rain floor cannot move the clouds; a level without the atmosphere keeps vanilla's rain level, no overcast.
        boolean sampled = level != null && AtmosphereFacade.active(level);
        // AtmosphereView samples the player's eyes, even when a third-person
        // camera sits across the packet boundary. Keep rain and overcast in sync.
        double darkness = sampled && client.player != null
                ? AtmosphereFacade.cloudDarkness(client.player.getX(), client.player.getZ()) : 0;
        double rain = level == null ? 0 : sampled ? CloudPalette.lightRainFromSkyDarkness(darkness) : level.getRainLevel(f.partialTicks());
        double overcast = CloudPalette.overcastFromSkyDarkness(darkness);
        double ground = level == null ? 63 : level.getSeaLevel();
        double seconds = (f.gameTime() + (double) f.partialTicks()) / 20.0;
        CloudFrameValues values = CloudFrameValues.of(new CloudFrameValues.Inputs(dayTime, rain, 0, CloudFog.color(),
                CloudFog.environmentalEnd(), f.cameraY(), ground, f.depthFar(), seconds, styleId(SWITCH.activeStyle()), 8, overcast),
                sampled ? org.realisticworldgen.client.AtmosphereSky.underDeckHaze() : 0);
        values.fadeEnd = (float) CloudDistanceFade.fadeEnd();
        return values;
    }

    private static void guardedProbe(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            fail("probe", e);
            // A pass may be open here, so its GPU objects are freed at the next prepare, where none is.
            brokenProbe = probe;
            probe = null;
        }
    }

    /** Runs a hook of one backend; a backend that throws is dropped, its style held as failed, closed at the next
     *  prepare (a pass may be open here). */
    private static void guardedBackend(CloudBackend backend, java.util.function.Consumer<CloudBackend> work) {
        if (backend == null) {
            return;
        }
        try {
            work.accept(backend);
        } catch (RuntimeException e) {
            fail("backend", e);
            SWITCH.fail(backend, "it failed while drawing (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static void fail(String where, RuntimeException e) {
        if (!warned) {
            warned = true;
            RealisticWorldgen.LOGGER.error("Cloud renderer failed in {}; that part is switched off", where, e);
        } else {
            RealisticWorldgen.LOGGER.warn("Cloud renderer failed in {}: {}", where, e.toString());
        }
    }
}
