package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.planet.Pressure;
import org.realisticworldgen.planet.CaveAirflow;
import org.realisticworldgen.planet.SolverCarve;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;

/** The small, bounded piece of the planet model needed to make a loaded cave mouth breathe on the client. */
public final class BreathingCavePackets {
    private BreathingCavePackets() {}
    public static final int REACH=72,MAX_MOUTHS=12,MAX_DRAUGHTS=8;
    private static final int WEATHER_SAMPLES=26;
    private record Weather(long tick,float rain,float thunder) {}
    /** Each player's own storm history: the pressure a player feels is the storm over that player, not the dimension. */
    private static final Map<UUID,ArrayDeque<Weather>> WEATHER=new HashMap<>();

    public record Mouth(int x,int z,int passageY,int top,float radius,boolean skylight) {}
    /** One end of a paired through-draught. Velocity is in world block axes and already includes its signed direction. */
    public record Draught(int x,int z,int top,float vx,float vy,float vz,float strength,long body) {}
    public record State(String dimension,float tendency,List<Mouth> mouths,List<Draught> draughts) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"breathing_caves_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeFloat(p.tendency);b.writeVarInt(p.mouths.size());
            for(var m:p.mouths) {b.writeInt(m.x);b.writeInt(m.z);b.writeInt(m.passageY);b.writeInt(m.top);b.writeFloat(m.radius);b.writeBoolean(m.skylight);}
            b.writeVarInt(p.draughts.size());
            for(var d:p.draughts) {b.writeInt(d.x);b.writeInt(d.z);b.writeInt(d.top);b.writeFloat(d.vx);b.writeFloat(d.vy);b.writeFloat(d.vz);b.writeFloat(d.strength);b.writeLong(d.body);}
        },b->{
            String dimension=b.readUtf(128);float tendency=b.readFloat();int n=b.readVarInt();
            if(dimension.isBlank()||!Float.isFinite(tendency)||n<0||n>MAX_MOUTHS) throw new IllegalArgumentException("Invalid cave breath state");
            var mouths=new ArrayList<Mouth>(n);
            for(int i=0;i<n;i++) {
                var m=new Mouth(b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readFloat(),b.readBoolean());
                // passageY is the solver's passage axis, not a lower bound on the local surface. At an opening on
                // sloping ground the axis can stand above top; the client still places the breath at the actual top.
                if(!(m.radius>=0&&m.radius<=32)) throw new IllegalArgumentException("Invalid cave mouth");
                mouths.add(m);
            }
            int nd=b.readVarInt();if(nd<0||nd>MAX_DRAUGHTS) throw new IllegalArgumentException("Invalid cave draught count");
            var draughts=new ArrayList<Draught>(nd);
            for(int i=0;i<nd;i++) {
                var d=new Draught(b.readInt(),b.readInt(),b.readInt(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat(),b.readLong());
                if(!Float.isFinite(d.vx)||!Float.isFinite(d.vy)||!Float.isFinite(d.vz)||!Float.isFinite(d.strength)
                        ||d.strength<0||d.strength>1) throw new IllegalArgumentException("Invalid cave draught");
                draughts.add(d);
            }
            return new State(dimension,tendency,List.copyOf(mouths),List.copyOf(draughts));
        });
        @Override public Type<State> type() {return TYPE;}
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{WEATHER.clear();CaveAirflow.cancelPending();});
        ServerTickEvents.END_LEVEL_TICK.register(level->{
            if(level.getGameTime()%40!=11||level.players().isEmpty()||
                    !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
            var model=generator.model();var carve=SolverCarve.of(model);var airflow=CaveAirflow.of(model);long tick=level.getGameTime();
            String dimension=level.dimension().identifier().toString();
            if(WEATHER.size()>64) WEATHER.keySet().removeIf(id->level.getServer().getPlayerList().getPlayer(id)==null);
            for(var player:level.players()) {
                if(!ServerPlayNetworking.canSend(player,State.TYPE)) continue;
                // The storm over this player, not the dimension flag (which is held at zero on a planet).
                var sample=RegionalWeatherService.sampleAt(level,player.getX(),player.getZ());
                float rain=sample==null?0F:(float)Math.max(sample.rain(),sample.snow());
                float thunder=sample==null?0F:(float)sample.convective();
                var history=WEATHER.computeIfAbsent(player.getUUID(),k->new ArrayDeque<>());
                if(!history.isEmpty()&&(history.getLast().tick>=tick||tick-history.getLast().tick>80)) history.clear();
                history.addLast(new Weather(tick,rain,thunder));while(history.size()>WEATHER_SAMPLES) history.removeFirst();
                var old=history.size()==WEATHER_SAMPLES?history.getFirst():new Weather(tick,rain,thunder);
                int px=player.getBlockX(),pz=player.getBlockZ();
                var near=new ArrayList<Mouth>();
                for(var m:carve.mouthsNear((px>>4)<<4,(pz>>4)<<4,REACH)) {
                    int x=(int)Math.floor(m.x()),z=(int)Math.floor(m.z());
                    double dx=m.x()-player.getX(),dz=m.z()-player.getZ();
                    if(m.r0()<3||dx*dx+dz*dz>REACH*REACH||!level.hasChunk(x>>4,z>>4)) continue;
                    near.add(new Mouth(x,z,(int)Math.floor(m.y0()),m.top(),(float)m.r0(),m.skylight()));
                }
                near.sort(Comparator.comparingDouble(m->{double dx=m.x-px,dz=m.z-pz;return dx*dx+dz*dz;}));
                if(near.size()>MAX_MOUTHS) near.subList(MAX_MOUTHS,near.size()).clear();
                var draughts=new ArrayList<Draught>();
                for(var body:airflow.near((px>>4)<<4,(pz>>4)<<4,REACH)) {
                    double drive=airflow.drive(body,tick,rain,thunder);
                    float strength=(float)Math.tanh(Math.abs(drive)/2.5);
                    if(strength<.08) continue;
                    double ex=body.b().x()-body.a().x(),ez=body.b().z()-body.a().z(),length=Math.hypot(ex,ez);
                    if(length<1) continue;
                    float sign=drive>=0?1:-1,vx=(float)(sign*ex/length),vz=(float)(sign*ez/length);
                    addDraught(level,draughts,body.a(),px,pz,vx,drive>=0?-.55F:.55F,vz,strength,body.id());
                    addDraught(level,draughts,body.b(),px,pz,vx,drive>=0?.55F:-.55F,vz,strength,body.id());
                }
                draughts.sort(Comparator.comparingDouble(d->{double dx=d.x-px,dz=d.z-pz;return dx*dx+dz*dz;}));
                if(draughts.size()>MAX_DRAUGHTS) draughts.subList(MAX_DRAUGHTS,draughts.size()).clear();
                float tendency=(float)Pressure.tendency(model,player.getX(),player.getZ(),tick,rain,thunder,old.rain,old.thunder);
                ServerPlayNetworking.send(player,new State(dimension,tendency,List.copyOf(near),List.copyOf(draughts)));
            }
        });
    }
    private static void addDraught(net.minecraft.server.level.ServerLevel level,List<Draught> out,SolverCarve.Mouth mouth,int px,int pz,
                                    float vx,float vy,float vz,float strength,long body) {
        int x=(int)Math.floor(mouth.x()),z=(int)Math.floor(mouth.z());double dx=mouth.x()-px,dz=mouth.z()-pz;
        if(dx*dx+dz*dz<=REACH*REACH&&level.hasChunk(x>>4,z>>4)) out.add(new Draught(x,z,mouth.top(),vx,vy,vz,strength,body));
    }
}
