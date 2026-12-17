package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * VOLCANOES-V2 2.5, card VO-12: one small earthquake, server to client. The server decides WHEN (the quake stream of a restless
 * volcano, {@code planet.VolcanoWarnings.Stream.QUAKE}) and HOW STRONG at this player's distance; the client only shakes the
 * camera for {@link Quake#ticks()} ticks at {@link Quake#strength()} (0 to 1). Nothing in the world moves or changes.
 */
public final class VolcanoQuakePayload {
    private VolcanoQuakePayload() {}

    /** The longest shake a packet may ask for (10 seconds) and the shortest worth sending (half a second). */
    public static final int MAX_TICKS = 200, MIN_TICKS = 10;

    public record Quake(int ticks, float strength) implements CustomPacketPayload {
        public static final Type<Quake> TYPE = new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "volcano_quake"));
        public static final StreamCodec<FriendlyByteBuf, Quake> CODEC = StreamCodec.of(
                (b, p) -> {b.writeVarInt(p.ticks); b.writeFloat(p.strength);},
                b -> {
                    int ticks = b.readVarInt();
                    float strength = b.readFloat();
                    if(ticks < 1 || ticks > MAX_TICKS || !(strength >= 0 && strength <= 1)) throw new IllegalArgumentException("Invalid volcano quake");
                    return new Quake(ticks, strength);
                });
        public Quake {
            if(ticks < 1 || ticks > MAX_TICKS || !(strength >= 0 && strength <= 1)) throw new IllegalArgumentException("invalid quake " + ticks + " " + strength);
        }
        @Override public Type<Quake> type() {return TYPE;}
    }

    /** Registers the server-to-client payload type (call once, on both sides' common init). */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Quake.TYPE, Quake.CODEC);
    }
}
