package org.realisticworldgen.fabric.season;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.season.SeasonCalendar;

/** {@code season_clock_v1} (SEASONS.md 3.1): the server's season tick at its processed weather tick, the rate, whether it is
 *  catching up and whether season effects are on. About 14 bytes. A client extrapolates between packets.
 *
 *  <p>Sent on join, on a dimension change, on every change, every {@value #IDLE_PERIOD} ticks, every
 *  {@value #CATCHING_UP_PERIOD} ticks while a skip is catching up, when the last pending tick drains,
 *  and on EVERY {@code JUMPED} observation of the weather
 *  clock (advisor edit 7: a sleep, {@code /time add}, a forward {@code /time set} and {@code /season set} all run through
 *  that observation). {@link #shouldSend} is the one rule for the periodic and event sends.</p> */
public final class SeasonClockPackets {
    public static final long IDLE_PERIOD = 1_200L, CATCHING_UP_PERIOD = 200L;

    /** The clock a client holds. {@code rateMilli} is 0 (locked) or 100..4000. */
    public record Payload(long seasonTick, int rateMilli, boolean catchingUp, boolean effectsEnabled) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "season_clock_v1"));
        /** Typed on the plain buffer so a test can run it without a registry; play registration accepts it. */
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeLong(p.seasonTick);
                    b.writeInt(p.rateMilli);
                    b.writeBoolean(p.catchingUp);
                    b.writeBoolean(p.effectsEnabled);
                },
                b -> new Payload(b.readLong(), b.readInt(), b.readBoolean(), b.readBoolean()));

        public Payload {
            if (rateMilli != 0 && (rateMilli < SeasonCalendar.RATE_MIN_MILLI || rateMilli > SeasonCalendar.RATE_MAX_MILLI)) throw new IllegalArgumentException("bad season rate " + rateMilli);
        }

        @Override public Type<Payload> type() {return TYPE;}
    }

    /** A normal night's skip can drain over several ticks without reaching the public catching-up
     *  threshold. Track that interval locally so the client receives the final processed time once. */
    record Sent(SeasonCalendar calendar, boolean catchingUp, boolean effectsEnabled, boolean draining,
                SeasonCalendar.Segment active) {
        Sent(Seasons.Snapshot snapshot, boolean effectsEnabled) {
            this(snapshot.calendar(), snapshot.catchingUp(), effectsEnabled, snapshot.pendingTicks() > 0,
                    snapshot.calendar().segmentAt(snapshot.processedWeatherTick()));
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, Sent> LAST =
            new java.util.concurrent.ConcurrentHashMap<>();

    private SeasonClockPackets() {}

    /** The send rule: a jump or a change sends at once; otherwise every 200 ticks while catching up, else every 1,200. */
    static boolean shouldSend(WeatherClock.Observation observation, boolean changed, boolean catchingUp, long gameTime) {
        if (observation == WeatherClock.Observation.JUMPED || changed) return true;
        return gameTime % (catchingUp ? CATCHING_UP_PERIOD : IDLE_PERIOD) == 0;
    }

    /** The payload for a snapshot. */
    static Payload payload(Seasons.Snapshot snapshot, boolean effectsEnabled) {
        long processed = snapshot.processedWeatherTick();
        return new Payload(snapshot.calendar().seasonTick(processed), snapshot.calendar().rateMilli(processed),
                snapshot.catchingUp(), effectsEnabled);
    }

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Payload.TYPE, Payload.CODEC);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> sendCurrent(handler.player, server));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) ->
                sendCurrent(player, destination.getServer()));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> LAST.clear());
    }

    /** Called by the per-level tick after the snapshot is published: sends to every player on the level when the rule says so. */
    static void tick(ServerLevel level, Seasons.Snapshot snapshot, WeatherClock.Observation observation) {
        if (!Seasons.serviceEnabled()) return;
        boolean effects = SeasonRules.effectsEnabled(level.getServer());
        var now = new Sent(snapshot, effects);
        var before = LAST.put(level.dimension(), now);
        if (!shouldSend(observation, !now.equals(before), snapshot.catchingUp(), level.getGameTime())) return;
        var payload = payload(snapshot, effects);
        for (ServerPlayer player : level.players()) send(player, payload);
    }

    /** A rule change reaches everybody now (the callback value is the new one, so it is passed in). */
    static void broadcastAll(MinecraftServer server, boolean effects) {
        if (!Seasons.serviceEnabled()) return;
        for (ServerLevel level : server.getAllLevels()) {
            var snapshot = Seasons.snapshotOf(level);
            if (snapshot == null) continue;
            var payload = payload(snapshot, effects);
            for (ServerPlayer player : level.players()) send(player, payload);
        }
    }

    private static void sendCurrent(ServerPlayer player, MinecraftServer server) {
        if (!Seasons.serviceEnabled()) return;
        if (!(player.level() instanceof ServerLevel level)) return;
        var snapshot = Seasons.snapshotOf(level);
        if (snapshot != null) send(player, payload(snapshot, SeasonRules.effectsEnabled(server)));
    }

    static void send(ServerPlayer player, Payload payload) {
        if (ServerPlayNetworking.canSend(player, Payload.TYPE)) ServerPlayNetworking.send(player, payload);
    }
}
