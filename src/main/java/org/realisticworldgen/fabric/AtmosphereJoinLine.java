package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The join line (LW-2): one chat line carrying {@link AtmosphereGate#reason} goes to ALL players of every planet level whose
 * reason is a fault (failed, switched off, not started, cube; never the transient "starting"). It is sent at once to every
 * player online on the level and queued, so a player who joins or changes into the level later gets it too, once per server
 * session and level. The integrated server fires {@code SERVER_STARTED} before the player joins, so a log line or an
 * operator-only message would never reach the player.
 *
 * <p>{@link #queue(ServerLevel)} is called by every path that fails or skips a level ({@link AtmosphereService}), and
 * {@link #poll} runs every server tick for every planet level, on join, on a change of level and on respawn
 * ({@link #register}). The book is pure (players are {@link UUID}s, delivery a callback), so the tests
 * drive it without a server.
 */
public final class AtmosphereJoinLine {
    /** Where one line goes. */
    @FunctionalInterface
    public interface Sink {
        void send(UUID player, String text);
    }

    private final Map<String, String> queued = new HashMap<>();
    private final Map<String, Set<UUID>> told = new HashMap<>();

    /** The chat text for a reason: the cube text is fixed; every other reason is carried as is. */
    public static String text(String reason) {
        if (AtmosphereGate.CUBE.equals(reason)) return "This cube planet has no simulated weather yet.";
        return "Realistic weather: " + reason;
    }

    /** Queues the line of a level (a later reason for the same level replaces the text; nobody is told twice). */
    public synchronized void queue(String level, String reason) {
        if (AtmosphereGate.fault(reason)) queued.put(level, reason);
        else if (reason == null) queued.remove(level);
    }

    /** Whether a line is queued for the level. */
    public synchronized boolean queued(String level) {
        return queued.containsKey(level);
    }

    /** Sends the queued line of {@code level} to every listed player who has not had it; returns how many were told. */
    public synchronized int deliver(String level, Collection<UUID> online, Sink sink) {
        String reason = queued.get(level);
        if (reason == null) return 0;
        Set<UUID> have = told.computeIfAbsent(level, k -> new HashSet<>());
        int sent = 0;
        for (UUID player : online) {
            if (have.add(player)) {
                sink.send(player, text(reason));
                sent++;
            }
        }
        return sent;
    }

    /** Forgets everything (server stopping: the next session starts clean). */
    public synchronized void clear() {
        queued.clear();
        told.clear();
    }

    // ---- the server glue ---------------------------------------------------------------------------------------------

    private static final AtmosphereJoinLine BOOK = new AtmosphereJoinLine();

    /** Queues {@code reason} for the level (a fail or skip path that knows its reason), without sending. */
    static void queue(ServerLevel level, String reason) {
        BOOK.queue(level.dimension().identifier().toString(), reason);
    }

    /** Queues the level's current fault, if any, without sending (the start paths, where nobody is online yet). */
    static void queue(ServerLevel level) {
        BOOK.queue(level.dimension().identifier().toString(), AtmosphereGate.reason(level));
    }

    /** Queues the level's current fault and tells the players of the level who have not been told. Server thread. */
    static void poll(ServerLevel level) {
        if (!AtmosphereGate.planet(level)) return;
        String key = level.dimension().identifier().toString();
        BOOK.queue(key, AtmosphereGate.reason(level));
        if (!BOOK.queued(key)) return;
        var players = new HashMap<UUID, ServerPlayer>();
        for (ServerPlayer player : level.players()) players.put(player.getUUID(), player);
        BOOK.deliver(key, players.keySet(), (id, line) -> {
            ServerPlayer player = players.get(id);
            if (player != null) player.sendSystemMessage(Component.literal(line));
        });
    }

    static void clearAll() {
        BOOK.clear();
    }

    private static void announceTo(ServerPlayer player) {
        poll(player.level());
    }

    /** Hooks the join line to the server: every tick, on join, on a change of level, on respawn, and the clean slate on stop. */
    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerLevel level : server.getAllLevels()) poll(level);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> announceTo(handler.player));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> announceTo(player));
        ServerPlayerEvents.AFTER_RESPAWN.register((old, player, alive) -> announceTo(player));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> clearAll());
    }
}
