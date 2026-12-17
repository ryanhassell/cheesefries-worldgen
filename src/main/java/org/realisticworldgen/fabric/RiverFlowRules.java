package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRuleCategory;

/**
 * The two river game rules (design 3.4 item 5) and their sync to clients.
 *
 * <p>{@code realistic_worldgen:river_current_strength} (double, default 1.0, range 0 to 3) scales the push only, never
 * visuals or particles; {@code realistic_worldgen:river_danger} (boolean, default true) switches the weaker stroke,
 * pull-under, dunks and rock bumps together. Both are registered with Fabric's {@code GameRuleBuilder}
 * ({@code buildAndRegister(Identifier)}, javap-confirmed in fabric-game-rule-api-v1 4.0.10) from {@link RiverLifeContent}.</p>
 *
 * <p><b>Sides.</b> The server reads the rules from {@code ServerLevel.getGameRules()} (global in 26.3: it forwards to
 * {@code MinecraftServer.getGameRules()}). A client has no game rules of the server, so it keeps the last
 * {@link Payload} ({@code river_flow_rules_v1}) the server sent: on join, on a dimension change and whenever either rule
 * changes ({@code GameRuleEvents.changeCallback}); the payload is dropped on disconnect and the defaults apply until the
 * next join. Thread safety: the client state is one volatile reference to an immutable record.</p>
 */
public final class RiverFlowRules {
    public static final String STRENGTH_PATH="river_current_strength",DANGER_PATH="river_danger";
    public static final double DEFAULT_STRENGTH=1.0,MIN_STRENGTH=0.0,MAX_STRENGTH=3.0;
    public static final boolean DEFAULT_DANGER=true;

    /** The rules as a client holds them. {@code strength} is always finite and inside [0, 3]. */
    public record Payload(double strength,boolean danger) implements CustomPacketPayload {
        public static final Type<Payload> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"river_flow_rules_v1"));
        /** Typed on the plain buffer so a test can run it without a registry; play registration accepts it. */
        public static final StreamCodec<FriendlyByteBuf,Payload> CODEC=StreamCodec.of(
                (b,p)->{b.writeDouble(p.strength);b.writeBoolean(p.danger);},
                b->new Payload(b.readDouble(),b.readBoolean()));
        public Payload {
            if(!Double.isFinite(strength))throw new IllegalArgumentException("river_current_strength must be finite");
            strength=clampStrength(strength);
        }
        @Override public Type<Payload> type() {return TYPE;}
    }

    public static final Payload DEFAULTS=new Payload(DEFAULT_STRENGTH,DEFAULT_DANGER);
    private static volatile Payload client=DEFAULTS;

    private RiverFlowRules() {}

    public static double clampStrength(double v) {
        return Double.isNaN(v)?DEFAULT_STRENGTH:Math.max(MIN_STRENGTH,Math.min(MAX_STRENGTH,v));
    }

    /** The strength rule's builder (default 1.0, range 0 to 3, category PLAYER); registered by RiverLifeContent. */
    static GameRuleBuilder.DoubleRuleBuilder strengthRule() {
        return GameRuleBuilder.forDouble(DEFAULT_STRENGTH).range(MIN_STRENGTH,MAX_STRENGTH).category(GameRuleCategory.PLAYER);
    }

    /** The danger rule's builder (default true, category PLAYER); registered by RiverLifeContent. */
    static GameRuleBuilder.BooleanRuleBuilder dangerRule() {
        return GameRuleBuilder.forBoolean(DEFAULT_DANGER).category(GameRuleCategory.PLAYER);
    }

    // ---------------------------------------------------------------- reads

    /** Strength on this side: the game rule on a server level, the last payload on a client level. */
    public static double strength(Level level) {
        return level instanceof ServerLevel server?serverStrength(server.getServer()):client.strength;
    }

    /** Danger on this side: the game rule on a server level, the last payload on a client level. */
    public static boolean danger(Level level) {
        return level instanceof ServerLevel server?serverDanger(server.getServer()):client.danger;
    }

    static double serverStrength(MinecraftServer server) {
        var rule=RiverLifeContent.RIVER_CURRENT_STRENGTH;
        return rule==null?DEFAULT_STRENGTH:clampStrength(server.getGameRules().get(rule));
    }

    static boolean serverDanger(MinecraftServer server) {
        var rule=RiverLifeContent.RIVER_DANGER;
        return rule==null?DEFAULT_DANGER:server.getGameRules().get(rule);
    }

    static Payload current(MinecraftServer server) {
        return new Payload(serverStrength(server),serverDanger(server));
    }

    // ---------------------------------------------------------------- client state

    /** The last payload this client received (the defaults before the first one). */
    public static Payload clientState() {return client;}

    /** Called by the client receiver (and by tests). */
    public static void acceptClient(Payload payload) {client=payload==null?DEFAULTS:payload;}

    /** Called on disconnect: the next world must not inherit this world's rules. */
    public static void forgetClient() {client=DEFAULTS;}

    // ---------------------------------------------------------------- server sends

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Payload.TYPE,Payload.CODEC);
        ServerPlayConnectionEvents.JOIN.register((handler,sender,server)->send(handler.player,current(server)));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player,origin,destination)->send(player,current(destination.getServer())));
        // The callback value is the new one; the other rule is read, so a half-applied change cannot send a stale value.
        if(RiverLifeContent.RIVER_CURRENT_STRENGTH!=null)
            GameRuleEvents.changeCallback(RiverLifeContent.RIVER_CURRENT_STRENGTH).register((value,server)->
                    broadcast(server,new Payload(clampStrength(value),serverDanger(server))));
        if(RiverLifeContent.RIVER_DANGER!=null)
            GameRuleEvents.changeCallback(RiverLifeContent.RIVER_DANGER).register((value,server)->
                    broadcast(server,new Payload(serverStrength(server),value)));
    }

    static void send(ServerPlayer player,Payload payload) {
        if(ServerPlayNetworking.canSend(player,Payload.TYPE))ServerPlayNetworking.send(player,payload);
    }

    static void broadcast(MinecraftServer server,Payload payload) {
        for(ServerPlayer player:server.getPlayerList().getPlayers())send(player,payload);
    }
}
