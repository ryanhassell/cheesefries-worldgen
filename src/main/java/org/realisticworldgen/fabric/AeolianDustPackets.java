package org.realisticworldgen.fabric;
import org.realisticworldgen.planet.AeolianDustBridge;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;import net.minecraft.network.RegistryFriendlyByteBuf;import net.minecraft.network.codec.StreamCodec;import net.minecraft.network.protocol.common.custom.CustomPacketPayload;import net.minecraft.resources.Identifier;
public final class AeolianDustPackets{
 public static final int FRESH_TICKS=240;
 public record State(String dimension,long tick,double x,double z,float windX,float windZ,float entrainedKg,float airborneKg)implements CustomPacketPayload{
  public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"aeolian_dust_v1"));
  public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{b.writeUtf(p.dimension,128);b.writeVarLong(p.tick);b.writeDouble(p.x);b.writeDouble(p.z);b.writeFloat(p.windX);b.writeFloat(p.windZ);b.writeFloat(p.entrainedKg);b.writeFloat(p.airborneKg);},b->new State(b.readUtf(128),b.readVarLong(),b.readDouble(),b.readDouble(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat()));
  public State{if(dimension==null||dimension.isBlank()||tick<0||!Double.isFinite(x)||!Double.isFinite(z)||!Float.isFinite(windX)||!Float.isFinite(windZ)||!Float.isFinite(entrainedKg)||!Float.isFinite(airborneKg)||entrainedKg<=0||airborneKg<AeolianDustBridge.ACTIVE_AIRBORNE_KG)throw new IllegalArgumentException("invalid aeolian dust cue");}
  public boolean fresh(String dimension,long now){return this.dimension.equals(dimension)&&now>=tick&&now-tick<=FRESH_TICKS;}
  @Override public Type<State> type(){return TYPE;}
 }
 private AeolianDustPackets(){}public static void register(){PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);}
}
