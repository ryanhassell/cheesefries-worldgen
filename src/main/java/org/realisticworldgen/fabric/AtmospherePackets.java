package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;
import org.realisticworldgen.planet.atmosphere.FarWindow;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.WindowCodec;
import org.realisticworldgen.planet.atmosphere.WindowSchedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The server side of the live atmosphere's client feed (phase-2 plan P2-2, section 1): the {@code atmosphere_window_v2}
 * packets (near window, far window, cells, systems, clock anchor) and the {@code atmosphere_point_v1} packets (clock
 * anchor, the four terrain-surface values at the player, the server's own sample there) for every player of a level whose
 * <em>effective authority is the atmosphere</em>. A level in legacy mode sends none of it, so legacy stays what it was.
 *
 * <p>When a frame is sent and to whom is {@link WindowSchedule}'s business (staggered by the player's UUID, the whole
 * published triple at join and after a teleport); what goes in a packet is {@link WindowCodec}'s. This class only reads the
 * level's {@link AtmosphereService.AtmosphereSnapshot}, builds the window around the player's atmos cell, sends and
 * forgets players that disconnect. It sends the run-ahead frame {@code k + 2} the moment the worker commits it, so the
 * client always holds the next pair at least 40 ticks before it is needed. Every send is guarded by
 * {@link ServerPlayNetworking#canSend}: a vanilla client, or a modded client without the receiver, gets nothing. Nothing here
 * changes the physics or the saved atmosphere.
 *
 * <p>Which levels are served is {@link AtmosphereGate#served}: every planet level whose engine has run. The older
 * {@link #setAuthorityGate} hook is kept only for the code that still installs it and no longer decides what this tick sends.
 *
 * <p>The v2 window allows 128 storms. {@link ServerPlayNetworking#canSend} shields clients with the old 64-cell
 * decoder. The header layout and the separate point channel remain unchanged.
 */
public final class AtmospherePackets {
    private static final int MAX_PACKET = 16_384;

    /** The window packet: the bytes {@link WindowCodec#encode} wrote. */
    public record Window(byte[] data) implements CustomPacketPayload {
        public static final Type<Window> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_window_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Window> CODEC = StreamCodec.of(
                (b, p) -> b.writeByteArray(p.data), b -> new Window(b.readByteArray(MAX_PACKET)));

        public Window {
            if (data == null || data.length < WindowCodec.HEADER_BYTES || data.length > MAX_PACKET) {
                throw new IllegalArgumentException("invalid atmosphere window packet");
            }
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        @Override
        public Type<Window> type() {
            return TYPE;
        }
    }

    /** Attach the rule that generated this frame, including frames computed before a speed change.
     * The v2 payload and codec stay byte-identical for peers without this channel. */
    public record MotionWindow(int percent, Window window) implements CustomPacketPayload {
        public static final Type<MotionWindow> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_window_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, MotionWindow> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeShort(p.percent);
                    Window.CODEC.encode(b, p.window);
                },
                b -> new MotionWindow(b.readUnsignedShort(), Window.CODEC.decode(b)));

        public MotionWindow {
            if (window == null || percent < AtmosMotion.MIN_PERCENT || percent > AtmosMotion.MAX_PERCENT) {
                throw new IllegalArgumentException("invalid atmosphere window speed");
            }
        }

        @Override
        public Type<MotionWindow> type() {
            return TYPE;
        }
    }

    static CustomPacketPayload forPeer(Window window, boolean supportsMotion, double frameScale) {
        return supportsMotion ? new MotionWindow((int) Math.round(100 * frameScale), window) : window;
    }

    /** V4 adds a physical velocity for each visible vortex. It reuses the v3 envelope. */
    public record WindWindow(MotionWindow motion) implements CustomPacketPayload {
        public static final Type<WindWindow> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_window_v4"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WindWindow> CODEC = StreamCodec.of(
                (b, p) -> MotionWindow.CODEC.encode(b, p.motion),
                b -> new WindWindow(MotionWindow.CODEC.decode(b)));

        public WindowCodec.Window decode() {
            return WindowCodec.decodeWind(motion.window().data(), AtmosMotion.fromPercent(motion.percent()));
        }

        @Override
        public Type<WindWindow> type() {
            return TYPE;
        }
    }

    static CustomPacketPayload windowForPeer(WeatherFrame full, WeatherFrame near, FarWindow far,
                                              WindowCodec.Clock clock, boolean motion, boolean wind) {
        if (wind) {
            byte[] data = WindowCodec.encodeWind(full, near, far, clock);
            if (data != null) {
                int percent = (int) Math.round(100 * near.motionScale());
                return new WindWindow(new MotionWindow(percent, new Window(data)));
            }
        }
        return forPeer(new Window(WindowCodec.encode(near, far, clock)), motion, near.motionScale());
    }

    /** The point packet: the bytes {@link WindowCodec#encodePoint} wrote. */
    public record Point(byte[] data) implements CustomPacketPayload {
        public static final Type<Point> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atmosphere_point_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Point> CODEC = StreamCodec.of(
                (b, p) -> b.writeByteArray(p.data), b -> new Point(b.readByteArray(WindowCodec.POINT_BYTES)));

        public Point {
            if (data == null || data.length != WindowCodec.POINT_BYTES) {
                throw new IllegalArgumentException("invalid atmosphere point packet");
            }
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        @Override
        public Type<Point> type() {
            return TYPE;
        }
    }

    private static volatile Predicate<ServerLevel> authorityGate = level -> false;
    private static final Map<UUID, WindowSchedule.State> PLAYERS = new HashMap<>();
    private static long lastLogGameTick = Long.MIN_VALUE;

    private AtmospherePackets() {}

    /** Sets the old authority hook (P2-1). The default answers false; the packet tick no longer consults it. */
    public static void setAuthorityGate(Predicate<ServerLevel> gate) {
        authorityGate = gate == null ? level -> false : gate;
    }

    /** Whether the old authority hook answers yes for the level. Not read by the packet tick any more ({@link AtmosphereGate#served} is). */
    public static boolean atmosphereAuthority(ServerLevel level) {
        try {
            return level != null && authorityGate.test(level);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Window.TYPE, Window.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(MotionWindow.TYPE, MotionWindow.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(WindWindow.TYPE, WindWindow.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Point.TYPE, Point.CODEC);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> PLAYERS.remove(handler.player.getUUID()));
        // A respawn or a world change must send the triple again (plan section 1): forget the player's send state.
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> PLAYERS.remove(newPlayer.getUUID()));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) ->
                PLAYERS.remove(player.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> clear());
        ServerTickEvents.END_LEVEL_TICK.register(level -> WeatherTickGuard.run(level, "AtmospherePackets",
                level.getGameTime(), () -> tick(level)));
    }

    private static void tick(ServerLevel level) {
        if (level.players().isEmpty()) return;
        var snapshot = AtmosphereService.snapshot(level);
        boolean served = served(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator,
                AtmosphereGate.served(level), snapshot);
        // A level that is not served drops its players' send state (dimension round trip, authority flip).
        WindowSchedule.dropUnserved(PLAYERS, () -> level.players().stream().map(ServerPlayer::getUUID).iterator(), served);
        if (!served || !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        if (snapshot == null || snapshot.frameAhead() == null || snapshot.frameA() == null || snapshot.frameB() == null) return;
        long game = level.getGameTime();
        var advance = WeatherClockService.observe(level);
        long target = advance.targetWeatherTick();
        var clock = clockOf(game, target);
        WeatherFrame ahead = snapshot.frameAhead();
        WeatherSampler.Surface surface = null;
        for (ServerPlayer player : level.players()) {
            boolean supportsMotion = ServerPlayNetworking.canSend(player, MotionWindow.TYPE);
            boolean canWindow = supportsMotion || ServerPlayNetworking.canSend(player, Window.TYPE);
            boolean canPoint = ServerPlayNetworking.canSend(player, Point.TYPE);
            if (!canWindow && !canPoint) continue;
            UUID id = player.getUUID();
            int hash = id.hashCode();
            try {
                if (canWindow) {
                    var state = PLAYERS.computeIfAbsent(id, k -> new WindowSchedule.State());
                    boolean prime = primeExpired(canPoint, state, snapshot, game);
                    var plan = WindowSchedule.plan(state, level.dimension().identifier().toString(), ahead.sourceId(),
                            ahead.step(), game, WindowSchedule.stagger(hash), player.getX(), player.getZ());
                    if (plan.send()) {
                        state.deliver(() -> {
                            if (prime) {
                                var terrain = AtmosphereWeatherAdapter.surface(generator.model());
                                ServerPlayNetworking.send(player, new Point(WindowCodec.encodePoint(
                                        point(level, snapshot, terrain, player, clock, true))));
                            }
                            sendFrames(player, snapshot, state, plan, clock, supportsMotion);
                        });
                        if (prime) continue; // Includes this tick's point if it was already due.
                    }
                }
                if (canPoint && WindowSchedule.pointDue(game, hash)) {
                    if (surface == null) surface = WeatherSampler.surfaceOf(generator.model());
                    ServerPlayNetworking.send(player, new Point(WindowCodec.encodePoint(
                            point(level, snapshot, surface, player, clock, false))));
                }
            } catch (RuntimeException e) {
                // One log line per 1,200 ticks; the held frames on the client stay (rule 5).
                if (lastLogGameTick == Long.MIN_VALUE || game - lastLogGameTick >= 1_200) {
                    lastLogGameTick = game;
                    RealisticWorldgen.LOGGER.warn("[atmosphere] packet to {} failed: {}", player.getScoreboardName(), e.toString());
                }
            }
        }
    }

    /**
     * The clock anchor of a packet. The rate is always 1 in v1 (the client ignores it): an estimate per tick measured 1,000
     * after a sleep and made the client extrapolate up to 20,000 weather ticks wrong. A jump (sleep, {@code /time add},
     * catch-up) travels only through the {@code (game, target)} pair.
     */
    static WindowCodec.Clock clockOf(long game, long target) {
        return new WindowCodec.Clock(game, target, 1f);
    }

    /**
     * Whether a level gets packets: a planet level the atmosphere serves ({@link AtmosphereGate#served}), and (LW-23) also one whose
     * engine is FAILED or PAUSED_UNTIL_RESTART, whatever the served flag says: the client learns the health code and the
     * stale age from the point packet and fades to a clear sky.
     */
    static boolean served(boolean planetGenerator, boolean atmosphereAuthority, AtmosphereService.AtmosphereSnapshot s) {
        return planetGenerator && (atmosphereAuthority || (s != null && s.fadesEverything()));
    }

    // The stored frames predate a pause. On a fresh join a stalled first point would let
    // the intro ramp show an already expired shower. Queue its age before the first frame.
    static boolean primeExpired(boolean canPoint, WindowSchedule.State state,
                                AtmosphereService.AtmosphereSnapshot snapshot, long game) {
        return canPoint && state.sentStep() == Long.MIN_VALUE && snapshot.stale()
                && staleTicks(snapshot, game) >= AtmosphereWeatherAdapter.STALE_FADE_TICKS;
    }

    /** Ticks since the snapshot went stale, clamped to the u16 of the point packet; 0 when it is not stale. */
    static int staleTicks(AtmosphereService.AtmosphereSnapshot s, long game) {
        if (s == null) return 0;
        // A failure with no recorded tick (it came before the server thread offered any) is calm at once.
        if (s.fadesEverything() && s.staleSinceGameTick() == Long.MIN_VALUE) return WindowCodec.MAX_STALE_TICKS;
        return staleTicks(s.stale(), s.staleSinceGameTick(), game);
    }

    /** The pure rule of {@link #staleTicks(AtmosphereService.AtmosphereSnapshot, long)}. */
    static int staleTicks(boolean stale, long staleSince, long game) {
        if (!stale || staleSince == Long.MIN_VALUE) return 0;
        return (int) Math.max(0L, Math.min(WindowCodec.MAX_STALE_TICKS, game - staleSince));
    }

    /** Forgets every player's send state (server stopping), so a new server in the same JVM starts from nothing. */
    static void clear() {
        PLAYERS.clear();
    }

    private static void sendFrames(ServerPlayer player, AtmosphereService.AtmosphereSnapshot s, WindowSchedule.State state,
                                   WindowSchedule.Plan plan, WindowCodec.Clock clock, boolean supportsMotion) {
        WeatherFrame ahead = s.frameAhead();
        // Only negotiate the optional extension on scheduled updates, not every tick.
        boolean supportsWind = supportsMotion && ServerPlayNetworking.canSend(player, WindWindow.TYPE);
        // The published triple, oldest first, one per distinct step of this source that the plan still needs.
        List<WeatherFrame> frames = new ArrayList<>(3);
        for (WeatherFrame f : new WeatherFrame[] {s.frameA(), s.frameB(), ahead}) {
            if (f.sourceId() != ahead.sourceId() || f.step() < plan.minStep()) continue;
            if (frames.stream().noneMatch(g -> g.step() == f.step())) frames.add(f);
        }
        frames.sort(java.util.Comparator.comparingLong(WeatherFrame::step));
        int cx = ahead.globalColumnOf(player.getX()), cz = ahead.globalRowOf(player.getZ());
        for (WeatherFrame f : frames) {
            WeatherFrame near = state.packetWindow(f, cx, cz);
            FarWindow far = plan.far() ? FarWindow.of(f, cx, cz) : null;
            ServerPlayNetworking.send(player, windowForPeer(f, near, far, clock, supportsMotion, supportsWind));
            state.sentWindow(near);
        }
    }

    private static WindowCodec.Point point(ServerLevel level, AtmosphereService.AtmosphereSnapshot s,
                                           WeatherSampler.Surface surface, ServerPlayer player, WindowCodec.Clock clock, boolean joining) {
        double x = player.getX(), y = player.getY(), z = player.getZ();
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        double ground = !joining || level.hasChunk(bx >> 4, bz >> 4)
                ? Heights.free(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) : Double.NaN;
        return pointAt(s, surface, clock, x, y, z, ground);
    }

    static WindowCodec.Point pointAt(AtmosphereService.AtmosphereSnapshot s, WeatherSampler.Surface surface,
                                     WindowCodec.Clock clock, double x, double y, double z, double ground) {
        // A point still carries health and the real clock when the surface sample must hold at an endpoint.
        WeatherSample sample = AtmosphereWeatherAdapter.sampleAt(s, x, y, z, ground, clock.targetWeatherTick(), surface);
        double heading = Math.atan2(sample.windZ, sample.windX);
        float factor = 1f, moisture = 0.5f, water = 0f, sky = 1f;
        boolean valid = false;
        try {
            factor = (float) surface.windFactor(x, z, heading, ground);
            moisture = (float) surface.groundMoisture(x, z);
            water = (float) surface.nearbyWater(x, z);
            sky = (float) surface.skyView(x, z);
            valid = Float.isFinite(factor) && Float.isFinite(moisture) && Float.isFinite(water) && Float.isFinite(sky);
        } catch (RuntimeException e) {
            // Neutral values, flagged invalid: the client's Surface then stays neutral too.
        }
        return new WindowCodec.Point((int) s.frameAhead().sourceId(), s.health().code, staleTicks(s, clock.serverGameTime()),
                clock, valid, factor, moisture, water, sky, true, sample.rainIntensity, sample.windX, sample.windZ,
                (int) Math.floor(x), (int) Math.floor(z));
    }
}
