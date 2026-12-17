package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.planet.WeatherEventState;

/** Event recognition paired with the same weather tick as the local wind/precipitation sample. */
public final class WeatherEventPackets {
    public record State(String dimension,long weatherTick,WeatherEventState event,boolean commanded) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"weather_event_v1"));
        public State {
            if(dimension==null||dimension.isBlank()||dimension.length()>128||weatherTick<0||event==null)
                throw new IllegalArgumentException("invalid weather event packet");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeVarLong(p.weatherTick);b.writeEnum(p.event.kind());
            b.writeFloat((float)p.event.intensity());b.writeFloat((float)p.event.hailDiameterMm());
            b.writeBoolean(p.event.thunder());b.writeFloat((float)p.event.windMetresPerSecond());b.writeBoolean(p.commanded);
        },b->new State(b.readUtf(128),b.readVarLong(),new WeatherEventState(b.readEnum(WeatherEventState.Kind.class),
                b.readFloat(),b.readFloat(),b.readBoolean(),b.readFloat()),b.readBoolean()));
        @Override public Type<State> type(){return TYPE;}
    }
    private WeatherEventPackets() {}
    static void register(){PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);}
}
