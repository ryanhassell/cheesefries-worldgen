package org.realisticworldgen.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.AtmospherePackets;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.SystemView;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WindowCodec;
import org.slf4j.Logger;

import java.util.List;
import java.util.function.Consumer;

/**
 * The client's live atmosphere (phase-2 plan P2-3): the Minecraft glue around the pure {@link AtmosphereTimeline}. It
 * receives the {@code atmosphere_window_v2} and {@code atmosphere_point_v1} packets (always, whatever the authority mode
 * currently is: window packets can arrive before the authority packet on a flip), forgets on disconnect, on a dimension
 * change and on a new source id (the timeline), advances once per client tick with the camera and feet and the client
 * heightmap's ground, and publishes one immutable {@link AtmosphereNow} per tick, readable from any thread.
 *
 * <p>Nothing here shows a snapshot: every consumer reads between the held frames (interpolated, or extrapolated up to 200
 * ticks when a frame is late) at the weather tick of the tick or render frame it asks about. The timeline methods
 * ({@link #sampleAt}, {@link #forEachCell}, {@link #systems}, {@link #far}, {@link #pair}, {@link #flashes},
 * {@link #weatherTick}) belong to the client thread; {@link #player()} and {@link #ready()} are safe anywhere.
 *
 * <p>Never expires to vanilla: with no frame yet the view is not {@link #ready()} (a consumer draws nothing, rain 0, sky as
 * clear). A view that has frames keeps showing them while the server is healthy, however thin the packet traffic is; it
 * fades every output to a clear sky over 1,200 ticks when the point packet's health code is FAILED or PAUSED_UNTIL_RESTART,
 * or when no window or point packet has arrived for more than 1,200 ticks of server-confirmed level game time, and a healthy
 * packet afterwards restores it through a 200-tick ramp (see {@link AtmosphereHealthFade}; a stalled server does not fade).
 */
public final class AtmosphereView {
    private AtmosphereView() {}

    private static final Logger LOG = LogUtils.getLogger();
    private static final AtmosphereTimeline TIMELINE = new AtmosphereTimeline();
    private static final CameraRain CAMERA_RAIN = new CameraRain();
    private static volatile AtmosphereNow now = AtmosphereNow.EMPTY;
    // The timeline can still serve covered sites while the camera is past the packet edge.
    private static volatile AtmosphereNow localSky = AtmosphereNow.EMPTY;
    private static Object owner;
    private static long lastLogTick = Long.MIN_VALUE;
    private static int dropped;
    private static final AtmosphereLagLog LAG_LOG = new AtmosphereLagLog();
    private static final AtmosphereHealthFade HEALTH = new AtmosphereHealthFade();
    /** Health of the last published view and the extra fade still needed after the timeline's stale fade. */
    private static volatile double fade = 1;
    private static double precipitationFade = 1;

    // ---- receive ----

    /** A window packet (client thread). A malformed one is dropped; one log line per 1,200 ticks. */
    public static void receiveWindow(AtmospherePackets.Window packet, ClientLevel level) {
        receiveWindow(packet, level, AtmosMotion.scale());
    }

    public static void receiveWindow(AtmospherePackets.MotionWindow packet, ClientLevel level) {
        receiveWindow(packet.window(), level, AtmosMotion.fromPercent(packet.percent()));
    }

    public static void receiveWindow(AtmospherePackets.WindWindow packet, ClientLevel level) {
        receiveWindow(level, packet::decode);
    }

    private static void receiveWindow(AtmospherePackets.Window packet, ClientLevel level, double frameScale) {
        receiveWindow(level, () -> WindowCodec.decode(packet.data(), frameScale));
    }

    private static void receiveWindow(ClientLevel level, java.util.function.Supplier<WindowCodec.Window> decode) {
        try {
            WindowCodec.Window w = decode.get();
            levelChanged(level);
            HEALTH.acceptWindow(TIMELINE, level.getGameTime(), w);
        } catch (IllegalArgumentException e) {
            drop(level, "window", e);
        }
    }

    /** A point packet (client thread). */
    public static void receivePoint(AtmospherePackets.Point packet, ClientLevel level) {
        try {
            WindowCodec.Point p = WindowCodec.decodePoint(packet.data());
            levelChanged(level);
            HEALTH.acceptPoint(TIMELINE, level.getGameTime(), p);
        } catch (IllegalArgumentException e) {
            drop(level, "point", e);
        }
    }

    private static void drop(ClientLevel level, String what, IllegalArgumentException e) {
        dropped++;
        long t = level.getGameTime();
        if (lastLogTick == Long.MIN_VALUE || t - lastLogTick >= 1_200 || t < lastLogTick) {
            LOG.warn("Dropped {} atmosphere {} packet(s); last: {}", dropped, what, e.getMessage());
            lastLogTick = t;
            dropped = 0;
        }
    }

    // A portal round trip can replace the level without an intervening tick or clock packet.
    // Keep an early destination window if its packet beats the level callback.
    static void levelChanged(Object level) {
        if (owner == level) return;
        forget();
        // A portal can skip the non-planet tick that normally clears the sky.
        // Drop level references here too, without rearming the connection guard.
        AtmosphereSky.forget();
        AtmosphereFacade.forget();
        DistantStormView.forget();
        LocalWeatherView.retainLevel(level);
        AeolianDustView.retainLevel(level);
        owner = level;
    }

    /** Forgets everything: on disconnect (next to {@code LocalWeatherView.forget()}). */
    public static void forget() {
        TIMELINE.forget();
        CAMERA_RAIN.clear();
        HEALTH.reset();
        fade = precipitationFade = 1;
        localSky = AtmosphereNow.EMPTY;
        now = AtmosphereNow.EMPTY;
        owner = null;
        lastLogTick = Long.MIN_VALUE;
        dropped = 0;
        LAG_LOG.reset();
    }

    // ---- the tick ----

    /** Vanilla confirmed this game time, even if the local prediction matched it exactly. */
    public static void serverTime(ClientLevel level, long game) {
        ClientAtmosphereGuard.run("AtmosphereView.serverTime", () -> {
            levelChanged(level);
            HEALTH.observe(game);
        });
    }

    /** Once per client level tick. */
    public static void tick(ClientLevel level) {
        levelChanged(level);
        var player = Minecraft.getInstance().player;
        if (player == null) {
            CAMERA_RAIN.clear();
            localSky = AtmosphereNow.EMPTY;
            return;
        }
        Vec3 eye = player.getEyePosition();
        double cx = eye.x, cz = eye.z;
        double ground = groundAt(level, cx, cz);
        AtmosphereTimeline.Probe camera = new AtmosphereTimeline.Probe(cx, eye.y, cz, ground);
        double fx = player.getX(), fz = player.getZ();
        AtmosphereTimeline.Probe feet = new AtmosphereTimeline.Probe(fx, player.getY(), fz,
                fx == cx && fz == cz ? ground : groundAt(level, fx, fz));
        long game = level.getGameTime();
        double f = HEALTH.factor(game);
        fade = f;
        var raw = TIMELINE.advance(game, camera, feet);
        precipitationFade = HEALTH.remainingPrecipitation(f, raw.staleFactor());
        var state = AtmosphereHealthFade.apply(raw, f, precipitationFade);
        publish(state, level, player, cx, eye.y, cz, CameraRain.covered(state, cx, cz));
        if (game % 20 == 0) {
            WeatherFrame newest = TIMELINE.pair().b();
            if (newest != null) {
                String line = LAG_LOG.line(game, TIMELINE.weatherTick(0) - newest.tick());
                if (line != null) LOG.info(line);
            }
        }
    }

    /** CL-17: how many weather ticks the view is behind the newest frame it holds (NaN before a pair arrives). */
    public static double lagTicks() {
        WeatherFrame newest = TIMELINE.pair().b();
        return newest == null ? Double.NaN : TIMELINE.weatherTick(0) - newest.tick();
    }

    /** The calm-when-unhealthy factor 0..1 already applied to every output of this view; never multiply by it again. */
    public static double healthFade() {
        return fade;
    }

    /** The client heightmap's ground height at a column, or NaN (the frame's mean surface) where no chunk is loaded. */
    static double groundAt(ClientLevel level, double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        if (!level.getChunkSource().hasChunk(bx >> 4, bz >> 4)) return Double.NaN;
        return Heights.free(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
    }

    // ---- the API of P2-4, P2-5, P2-9 and P2-10 ----

    /** True once a frame and a clock anchor are held. Safe on any thread. */
    public static boolean ready() {
        return !ClientAtmosphereGuard.disabled() && now.ready();
    }

    /** The newest per-tick state: camera and feet scalars with correction and blend applied, cells and flashes. Any thread. */
    public static AtmosphereNow player() {
        return ClientAtmosphereGuard.disabled() ? AtmosphereNow.EMPTY : now;
    }

    /** Liquid display only. All callers on the client thread share the last completed camera tick. */
    static boolean rainVisible(ClientLevel level) {
        return ready() && CAMERA_RAIN.visible(level);
    }

    /** True for a covered sample at this site, including dry air and hail without liquid rain. */
    static boolean localPrecipitation(Air.State s) {
        var view = player();
        if (!view.ready() || !CAMERA_RAIN.localTo(s, view.alpha() > 0 ? view.frameB() : view.frameA())) return false;
        // Even one step can leave a contributing window before the next camera publication.
        // Only the level-free test publisher can supply a covered sample without frames.
        if (view.frameA() == null && view.frameB() == null) return s.level == null;
        return CameraRain.covered(view, s.x, s.z);
    }

    /** Hand-built, locally covered test samples have no level, player or packet frames. */
    static void publishForTest(AtmosphereNow state) {
        publish(state, null, null, 0, 0, 0, true);
    }

    /** Packet fixtures use the live window check at the published eye, before Air moves again. */
    static void publishForTest(AtmosphereNow state, double x, double y, double z) {
        publish(state, null, null, x, y, z, CameraRain.covered(state, x, z));
    }

    /** Sky and fog need coverage, even for a dry overcast. Reuse the tick's check, not the liquid latch. */
    static AtmosphereNow localSky() {
        return ClientAtmosphereGuard.disabled() ? AtmosphereNow.EMPTY : localSky;
    }

    private static void publish(AtmosphereNow state, Object level, Object viewer, double x, double y, double z, boolean covered) {
        CAMERA_RAIN.update(state, level, viewer, x, y, z, covered);
        localSky = covered ? state : AtmosphereNow.EMPTY;
        now = state;
    }

    /** The source id of the held frames, 0 before the first. */
    public static long sourceId() {
        return now.sourceId();
    }

    /** Bumped on forget, a new source and every jump. */
    public static long generation() {
        return now.generation();
    }

    /** The weather tick of a render frame (client thread). */
    public static double weatherTick(double partial) {
        return TIMELINE.weatherTick(partial);
    }

    /** The weight of the held pre-jump state, 1 to 0 over 100 ticks. */
    public static double jumpBlend() {
        return now.jumpBlend();
    }

    /** The live sample at any point and render-frame time (client thread); each call counts against the caller's budget. */
    public static WeatherSample sampleAt(double x, double y, double z, double partial, WeatherSample out) {
        return faded(TIMELINE.sampleAt(x, y, z, partial, out));
    }

    /** The advecting grid wind at a point (m/s, x then z), without terrain factor or gust rings: what the cover moves with. */
    public static void steeringAt(double x, double z, double partial, double[] outXZ) {
        TIMELINE.steeringAt(x, z, partial, outXZ);
        double f = fade;
        if (f < 1 && outXZ != null && outXZ.length >= 2) {
            outXZ[0] *= f;
            outXZ[1] *= f;
        }
    }

    /** {@link #sampleAt(double, double, double, double, WeatherSample)} with the caller's ground height. */
    public static WeatherSample sampleAt(double x, double y, double z, double groundY, double partial, WeatherSample out) {
        return faded(TIMELINE.sampleAt(x, y, z, groundY, partial, out));
    }

    /** The cells within 26 km of the camera at a render-frame time (client thread). */
    public static void forEachCell(double partial, Consumer<CellView> each) {
        double f = fade;
        if (f >= 1) {
            TIMELINE.forEachCell(partial, each);
        } else if (f > 0) {
            TIMELINE.forEachCell(partial, c -> each.accept(AtmosphereHealthFade.scale(c, f)));
        }
    }

    /** The synoptic systems within {@code radius} blocks of the camera at a render-frame time (client thread). */
    public static void systems(double partial, double radius, List<SystemView> out) {
        if (fade > 0) TIMELINE.systems(partial, radius, out);
    }

    /** The far window between the pair's frames, advected by the near mean wind (client thread). */
    public static AtmosphereTimeline.FarView far(double partial) {
        return fade > 0 ? TIMELINE.far(partial) : null;
    }

    /** Frame A, frame B and the position between them (client thread). */
    public static AtmosphereTimeline.Pair pair() {
        return TIMELINE.pair();
    }

    /** The flashes with a tick in {@code [fromTick, toTick)} within 26 km of the camera (client thread; P2-9, P2-10). */
    public static void flashes(long fromTick, long toTick, List<FlashEvent> out) {
        if (fade > 0) TIMELINE.flashes(fromTick, toTick, out);
    }

    private static WeatherSample faded(WeatherSample s) {
        if (s != null) AtmosphereHealthFade.scale(s, fade, precipitationFade);
        return s;
    }

    /** The newest held near frame, or null (client thread). */
    public static WeatherFrame newest() {
        return TIMELINE.pair().b();
    }
}
