package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** Owner-only authoritative force state for smooth client-side exceptional-wind integration. */
public final class WeatherWindPackets {
    public record State(String dimension,long weatherTick,long sequence,float windXMps,float windZMps,float exposure)
            implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"weather_wind_force_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeVarLong(p.weatherTick);b.writeVarLong(p.sequence);
            b.writeFloat(p.windXMps);b.writeFloat(p.windZMps);b.writeFloat(p.exposure);
        },b->new State(b.readUtf(128),b.readVarLong(),b.readVarLong(),b.readFloat(),b.readFloat(),b.readFloat()));
        public State {
            double speed=Math.hypot(windXMps,windZMps);
            if(dimension==null||dimension.isBlank()||dimension.length()>128||weatherTick<0||sequence<0
                    ||!Float.isFinite(windXMps)||!Float.isFinite(windZMps)||speed>100.0001
                    ||!Float.isFinite(exposure)||exposure<0||exposure>1
                    ||exposure==0&&(windXMps!=0||windZMps!=0))
                throw new IllegalArgumentException("invalid weather wind force packet");
        }
        @Override public Type<State> type(){return TYPE;}
    }

    private WeatherWindPackets() {}
    public static void register(){PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);}
    public static void send(ServerPlayer player,long weatherTick,long sequence,double windXMps,double windZMps,double exposure) {
        if(player==null)throw new IllegalArgumentException("missing weather wind recipient");
        if(ServerPlayNetworking.canSend(player,State.TYPE))ServerPlayNetworking.send(player,new State(
                player.level().dimension().identifier().toString(),weatherTick,sequence,
                (float)windXMps,(float)windZMps,(float)exposure));
    }
    public static void clear(ServerPlayer player,long weatherTick,long sequence){send(player,weatherTick,sequence,0,0,0);}
}
