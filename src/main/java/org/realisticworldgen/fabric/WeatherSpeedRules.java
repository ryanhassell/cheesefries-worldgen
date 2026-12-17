package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;

/**
 * The weather-speed game rule: {@code realistic_worldgen:weather_speed}, an integer percent (default 33, range 5 to 300) of
 * the speed at which weather TRAVELS across the world compared with the wind that carries it (see {@link AtmosMotion}: what is
 * scaled and what keeps the real wind).
 *
 * <p><b>Sides.</b> The server reads the rule from {@code MinecraftServer.getGameRules()}; the atmosphere service puts it in
 * every {@code StepInput}. The sampler and the cloud drift (server and client alike) read {@link AtmosMotion#scale()}, which
 * the server writes when it starts and whenever the rule changes, and a client writes from the {@link Payload} the server sends
 * on join, on a dimension change and on every change (the same pattern as {@link RiverFlowRules}). A client falls back to the
 * rule's default on disconnect.</p>
 */
public final class WeatherSpeedRules {
    public static final String PATH = "weather_speed";
    public static final int DEFAULT = AtmosMotion.DEFAULT_PERCENT, MIN = AtmosMotion.MIN_PERCENT, MAX = AtmosMotion.MAX_PERCENT;

    /** The rule's value as a client holds it. */
    public record Payload(int percent) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "weather_speed_v1"));
        /** Typed on the plain buffer so a test can run it without a registry; play registration accepts it. */
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of(
                (b, p) -> b.writeVarInt(p.percent), b -> new Payload(b.readVarInt()));

        public Payload {
            percent = clamp(percent);
        }

        @Override public Type<Payload> type() {return TYPE;}
    }

    /** The registered rule (null until {@link #register()} ran, or when Fabric's rule mixin is absent: the default applies). */
    public static volatile GameRule<Integer> RULE;

    private WeatherSpeedRules() {}

    public static int clamp(int percent) {
        return Math.max(MIN, Math.min(MAX, percent));
    }

    /** The builder of the rule (default 33, range 5 to 300, category MISC). */
    static GameRuleBuilder.IntegerRuleBuilder builder() {
        return GameRuleBuilder.forInteger(DEFAULT).range(MIN, MAX).category(GameRuleCategory.MISC);
    }

    public static Identifier id() {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, PATH);
    }

    // ---------------------------------------------------------------- reads

    /** The rule on this server in percent, held to 5 to 300 (33 when it is not registered). */
    public static int percent(MinecraftServer server) {
        GameRule<Integer> rule = RULE;
        return rule == null || server == null ? DEFAULT : clamp(server.getGameRules().get(rule));
    }

    /** The rule on this server as the scale the atmosphere uses. */
    public static double scale(MinecraftServer server) {
        return AtmosMotion.fromPercent(percent(server));
    }

    // ---------------------------------------------------------------- client state

    /** Called by the client receiver (and by tests). */
    public static void acceptClient(Payload payload) {
        AtmosMotion.setPercent(payload == null ? DEFAULT : payload.percent());
    }

    /** Called on disconnect: the next world must not inherit this world's rule. */
    public static void forgetClient() {
        AtmosMotion.setPercent(DEFAULT);
    }

    // ---------------------------------------------------------------- server

    static void register() {
        try {
            RULE = builder().buildAndRegister(id());
        } catch (ClassCastException noFabricRuleMixin) {
            RULE = null;
            org.slf4j.LoggerFactory.getLogger("realistic_worldgen").error(
                    "weather_speed game rule not registered: Fabric's game-rule mixin is not applied (the default applies)",
                    noFabricRuleMixin);
        }
        // Until a server says otherwise (a client before its first payload), the rule's default applies.
        AtmosMotion.setPercent(DEFAULT);
        PayloadTypeRegistry.clientboundPlay().register(Payload.TYPE, Payload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(server -> AtmosMotion.setPercent(percent(server)));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> send(handler.player, percent(server)));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register(
                (player, origin, destination) -> send(player, percent(destination.getServer())));
        if (RULE != null) {
            GameRuleEvents.changeCallback(RULE).register((value, server) -> {
                int percent = clamp(value);
                AtmosMotion.setPercent(percent);
                for (ServerPlayer player : server.getPlayerList().getPlayers()) send(player, percent);
            });
        }
    }

    static void send(ServerPlayer player, int percent) {
        if (ServerPlayNetworking.canSend(player, Payload.TYPE)) ServerPlayNetworking.send(player, new Payload(percent));
    }
}
