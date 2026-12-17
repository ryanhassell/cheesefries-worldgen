package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/** R378. An act the server says out loud, on the tick it happens, for the client to throw.
 *
 *  Every other animal in R378 is read from its OWN synchronised state -- the bear's doing and phase, the otter's blow
 *  count, the whale's breaths -- and that is the house rule: the client watches the animal and never runs a clock of its
 *  own. One animal cannot carry any such state, because it is not this mod's: a run salmon is VANILLA's salmon with a
 *  goal added to it (R335), and giving vanilla's mob a synchronised field of this mod's would be a second copy of the
 *  mob by the back door. What a hen does at the gravel -- beating the bed every couple of seconds until a nest is cut --
 *  is a goal's private counter and is nowhere a client can see.
 *
 *  So for that, and only that, the server says so: one entity id and one byte, to the players already tracking the
 *  fish and to none that lack the channel. It replaces a block-break event that threw sixty-four of the gravel's own
 *  particles into the INSIDE of a gravel block that was still there, every two seconds for every hen, outside any
 *  budget, where nobody could see them; what the client draws instead is in the atmosphere's own budget and in the water
 *  over the bed ({@code ReddThrows}).
 *
 *  Anything that CAN hang off an animal's own state must, and {@code atmosphereCheck} holds every clientbound payload
 *  the mod registers against a receiver in the client, so an act nobody listens for fails the build. */
public final class AirActs {
    private AirActs() {}
    /** A hen beating the gravel of her redd. */
    public static final byte CUT=1;

    public record Act(int entity,byte kind) implements CustomPacketPayload {
        public static final Type<Act> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"act_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Act> CODEC=StreamCodec.of(
                (b,p)->{b.writeVarInt(p.entity);b.writeByte(p.kind);},
                b->new Act(b.readVarInt(),b.readByte()));
        @Override public Type<Act> type() {return TYPE;}
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Act.TYPE,Act.CODEC);
    }

    /** Tell the players watching this animal that it has just done this. Nothing is sent from a level that is not a
     *  server's, and nothing to a player whose client does not know the channel. */
    public static void say(Entity entity,byte kind) {
        if(!(entity.level() instanceof ServerLevel)) return;
        var act=new Act(entity.getId(),kind);
        for(var player:PlayerLookup.tracking(entity))
            if(ServerPlayNetworking.canSend(player,Act.TYPE)) ServerPlayNetworking.send(player,act);
    }
}
