package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.FabricServerConfigurationPacketListenerImpl;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.world.level.block.Block;

import java.util.function.Consumer;

/**
 * Refuses a client whose build does not match the server, at join (SEVERE-VORTICES-V2 4.2). Adding {@code torn} to every leaf shifts
 * the global block state ids without adding a registry entry; Fabric registry sync compares registry ids, not state counts, so a
 * client on another build would pass sync and then decode chunk palettes with shifted ids (garbled blocks, not a refused join). The
 * same goes for any other change to the weather wire format (the landspout kind 4 of SV-19).
 *
 * <p>The comparison covers the mod version and installed add-ons, {@code Block.BLOCK_STATE_REGISTRY.size()}, and {@link #PROTOCOL}.
 * Increment the protocol for wire or block-state changes even if the registry size stays the same.
 *
 * <p>Flow, in the configuration phase: the server adds a {@link Task} that sends {@link Hello}; the client compares, disconnects
 * with a readable message on a mismatch, or answers {@link Reply}; the server compares again and either completes the task or
 * disconnects. The join waits for the answer.
 */
public final class BuildHandshake {
    /** Hand-bumped wire and state-list generation. 11 adds banded agate, geode rind and directional, waterloggable rock crystal. */
    public static final int PROTOCOL=11;
    public static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"build_handshake");
    private BuildHandshake() {}

    /** What one side of the connection is running. */
    public record Info(String version,int blockStates,int protocol) {
        public static final StreamCodec<FriendlyByteBuf,Info> CODEC=StreamCodec.of(
                (buf,info)->{buf.writeUtf(info.version,64);buf.writeVarInt(info.blockStates);buf.writeVarInt(info.protocol);},
                buf->new Info(buf.readUtf(64),buf.readVarInt(),buf.readVarInt()));
    }

    /** Versions of optional add-ons can change independently with the same base pair.
     *  Preserve the existing bounded string so an older peer gets a readable refusal. */
    static String versions(java.util.function.Function<String,String> version) {
        var text=new StringBuilder();
        for(String name:java.util.List.of("worldgen","core","biomes","mobs")) {
            String value=version.apply("cheesefries_"+name);
            if(!text.isEmpty())text.append(' ');
            text.append(name).append('=').append(value==null?"absent":value);
        }
        if(text.length()<=64)return text.toString();
        try {
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch(java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
    public static Info local() {
        var loader=net.fabricmc.loader.api.FabricLoader.getInstance();
        String builds=versions(id->loader.getModContainer(id)
                .map(c->c.getMetadata().getVersion().getFriendlyString()).orElse(null));
        return new Info(builds,Block.BLOCK_STATE_REGISTRY.size(),PROTOCOL);
    }

    /** Null when the two builds match, else the message to show the player. */
    public static String refusal(Info server,Info client) {
        if(server.equals(client))return null;
        return "Realistic Worldgen build mismatch: the server runs version "+server.version()+" (protocol "+server.protocol()+", "
                +server.blockStates()+" block states) and this client runs version "+client.version()+" (protocol "+client.protocol()+", "
                +client.blockStates()+" block states). Install the same Realistic Worldgen build and Cheesefries' add-ons on both sides.";
    }

    /** Server to client, configuration phase. */
    public record Hello(Info info) implements CustomPacketPayload {
        public static final Type<Hello> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"build_hello"));
        public static final StreamCodec<FriendlyByteBuf,Hello> CODEC=Info.CODEC.map(Hello::new,Hello::info);
        @Override public Type<Hello> type() {return TYPE;}
    }

    /** Client to server, configuration phase: the client's own numbers, sent only when it accepted the server's. */
    public record Reply(Info info) implements CustomPacketPayload {
        public static final Type<Reply> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"build_reply"));
        public static final StreamCodec<FriendlyByteBuf,Reply> CODEC=Info.CODEC.map(Reply::new,Reply::info);
        @Override public Type<Reply> type() {return TYPE;}
    }

    /** Holds the join until the client has answered. */
    static final class Task implements ConfigurationTask {
        static final Type TYPE=new Type(ID.toString());
        private final Info server;
        Task(Info server) {this.server=server;}
        @Override public void start(Consumer<Packet<?>> sender) {sender.accept(ServerConfigurationNetworking.createClientboundPacket(new Hello(server)));}
        @Override public Type type() {return TYPE;}
    }

    /** Both sides call this from the common initialiser; the client adds its receiver in {@code BuildHandshakeClient}. */
    public static void register() {
        PayloadTypeRegistry.clientboundConfiguration().register(Hello.TYPE,Hello.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(Reply.TYPE,Reply.CODEC);
        ServerConfigurationConnectionEvents.CONFIGURE.register((listener,server)->{
            if(ServerConfigurationNetworking.canSend(listener,Hello.TYPE))
                ((FabricServerConfigurationPacketListenerImpl)listener).addTask(new Task(local()));
            else listener.disconnect(Component.literal("This server requires matching Cheesefries' Core, World Generator and installed add-ons."));
        });
        ServerConfigurationNetworking.registerGlobalReceiver(Reply.TYPE,(reply,context)->{
            var message=refusal(local(),reply.info());
            if(message!=null)context.packetListener().disconnect(Component.literal(message));
            else ((FabricServerConfigurationPacketListenerImpl)context.packetListener()).completeTask(Task.TYPE);
        });
    }
}
