package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import org.realisticworldgen.planet.BlueGrottos;
import org.realisticworldgen.planet.BlueGrottoOptics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/** Bounded local Blue Grotto aperture/transmission data; the client never constructs a planet model. */
public final class BlueGrottoPackets {
    private BlueGrottoPackets() {}
    public static final int REACH=96,MAX_GROTTOS=4,MAX_SAMPLES=384;
    /** A live source-water cell and its parent toward the aperture; the root names itself. */
    public record Sample(int x,int y,int z,int parentX,int parentY,int parentZ,float transmission) implements BlueGrottoOptics.Node {}
    public record Grotto(long id,int portalX,int portalY,int portalZ,int oceanX,int oceanZ,int surfaceY,
                         float attenuation,List<Sample> samples) {}
    public record State(String dimension,List<Grotto> grottos) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"blue_grotto_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeVarInt(p.grottos.size());
            for(var g:p.grottos) {
                b.writeLong(g.id);b.writeInt(g.portalX);b.writeInt(g.portalY);b.writeInt(g.portalZ);
                b.writeInt(g.oceanX);b.writeInt(g.oceanZ);b.writeInt(g.surfaceY);b.writeFloat(g.attenuation);
                b.writeVarInt(g.samples.size());
                for(var s:g.samples){b.writeInt(s.x);b.writeInt(s.y);b.writeInt(s.z);b.writeInt(s.parentX);b.writeInt(s.parentY);b.writeInt(s.parentZ);b.writeFloat(s.transmission);}
            }
        },b->{
            String dimension=b.readUtf(128);int count=b.readVarInt();
            if(dimension.isBlank()||count<0||count>MAX_GROTTOS)throw new IllegalArgumentException("Invalid Blue Grotto state");
            int total=0;var grottos=new ArrayList<Grotto>(count);
            for(int i=0;i<count;i++) {
                long id=b.readLong();int px=b.readInt(),py=b.readInt(),pz=b.readInt();
                int ox=b.readInt(),oz=b.readInt(),surface=b.readInt();float attenuation=b.readFloat();int n=b.readVarInt();
                if(!Float.isFinite(attenuation)||attenuation<=0||n<0||(total+=n)>MAX_SAMPLES)
                    throw new IllegalArgumentException("Invalid Blue Grotto samples");
                var samples=new ArrayList<Sample>(n);
                for(int q=0;q<n;q++) {
                    var sample=new Sample(b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readFloat());
                    if(!Float.isFinite(sample.transmission)||sample.transmission<0||sample.transmission>1)
                        throw new IllegalArgumentException("Invalid Blue Grotto transmission");
                    samples.add(sample);
                }
                grottos.add(new Grotto(id,px,py,pz,ox,oz,surface,attenuation,List.copyOf(samples)));
            }
            return new State(dimension,List.copyOf(grottos));
        });
        @Override public Type<State> type(){return TYPE;}
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);
        ServerTickEvents.END_LEVEL_TICK.register(level->{
            if(level.getGameTime()%40!=17||level.players().isEmpty()
                    ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            var model=generator.model();var grottos=model.derived(BlueGrottos.class);
            // Packet ticks never trigger the global SeaCaves inventory; world generation/registry construction owns it.
            if(grottos==null)return;
            String dimension=level.dimension().identifier().toString();
            for(var player:level.players()) {
                if(!ServerPlayNetworking.canSend(player,State.TYPE))continue;
                int px=player.getBlockX(),pz=player.getBlockZ(),r=(REACH+15)/16;
                var found=new HashMap<Long,BlueGrottos.Body>();
                int cx=px>>4,cz=pz>>4;
                for(int dz=-r;dz<=r;dz++)for(int dx=-r;dx<=r;dx++)for(var body:grottos.nearChunk((cx+dx)*16,(cz+dz)*16))
                    if(distanceSq(body,px,pz)<=REACH*REACH)found.putIfAbsent(body.id(),body);
                var bodies=new ArrayList<>(found.values());
                bodies.sort(Comparator.comparingDouble(body->distanceSq(body,px,pz)));
                if(bodies.size()>MAX_GROTTOS)bodies.subList(MAX_GROTTOS,bodies.size()).clear();
                int left=MAX_SAMPLES;var payload=new ArrayList<Grotto>();
                for(var body:bodies) {
                    var aperture=body.aperture();
                    if(!level.hasChunk(aperture.oceanX()>>4,aperture.oceanZ()>>4)||!liveRoute(level,body))continue;
                    var samples=connectedSamples(level,body);
                    // Keep aperture-first BFS order: any capped prefix remains a complete parent tree.
                    if(samples.size()>left)samples.subList(left,samples.size()).clear();
                    if(samples.isEmpty())continue;left-=samples.size();
                    var sent=List.copyOf(samples);
                    payload.add(new Grotto(body.id(),aperture.portal().x(),aperture.portal().y(),aperture.portal().z(),
                            aperture.oceanX(),aperture.oceanZ(),aperture.waterSurfaceY(),(float)body.attenuationLength(),sent));
                    if(left==0)break;
                }
                ServerPlayNetworking.send(player,new State(dimension,List.copyOf(payload)));
            }
        });
    }

    private static double distanceSq(BlueGrottos.Body body,int x,int z) {
        int dx=x<body.minX()?body.minX()-x:x>body.maxX()?x-body.maxX():0;
        int dz=z<body.minZ()?body.minZ()-z:z>body.maxZ()?z-body.maxZ():0;
        return(double)dx*dx+(double)dz*dz;
    }
    /** The optical source is sent only while the authoritative two-high swim route is really loaded and still water. */
    private static boolean liveRoute(net.minecraft.server.level.ServerLevel level,BlueGrottos.Body body) {
        for(var cell:body.route())if(!liveWater(level,cell.x(),cell.y(),cell.z()))return false;
        return true;
    }
    /** Revalidate every transmitted branch from the aperture through loaded, two-high final water. */
    private static ArrayList<Sample> connectedSamples(
            net.minecraft.server.level.ServerLevel level,BlueGrottos.Body body) {
        var portal=body.aperture().portal();
        var tree=BlueGrottoOptics.tree(body.samples(),portal.x(),portal.y(),portal.z(),body.attenuationLength(),MAX_SAMPLES,
                (x,y,z)->liveWater(level,x,y,z));var out=new ArrayList<Sample>(tree.size());
        for(var node:tree)out.add(new Sample(node.x(),node.y(),node.z(),node.parentX(),node.parentY(),node.parentZ(),node.transmission()));
        return out;
    }
    private static boolean liveWater(net.minecraft.server.level.ServerLevel level,int x,int y,int z) {
        // A FULL ticket can precede its terrain. Skip unfinished cells until the next optical update.
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null)return false;
        var pos=new BlockPos.MutableBlockPos();
        var feet=chunk.getFluidState(pos.set(x,y,z));var head=chunk.getFluidState(pos.set(x,y+1,z));
        return feet.is(FluidTags.WATER)&&feet.isSource()&&head.is(FluidTags.WATER)&&head.isSource();
    }
}
