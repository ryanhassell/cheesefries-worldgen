package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.atlas.GlobeChart;

/** Public planet geography only. Private sites and exploration stay on the atlas channel. */
public final class GlobeChartPackets {
    private GlobeChartPackets() {}

    static final int MAX_SIZE=384, MAX_PATHS=2048, MAX_VERTICES=24_000;
    static final int MAX_BYTES=17+3*MAX_SIZE*MAX_SIZE+3*MAX_PATHS+8*MAX_VERTICES;
    private static final Map<MinecraftServer,Session> SESSIONS=new ConcurrentHashMap<>();

    public record Request(int token) implements CustomPacketPayload {
        public static final Type<Request> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"globe_chart_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Request> CODEC=StreamCodec.of(
                (b,p)->b.writeInt(p.token),b->{
                    require(b.readableBytes()==4);
                    return new Request(b.readInt());
                });
        @Override public Type<Request> type() {return TYPE;}
    }

    public record Reply(int token,GlobeChart chart) implements CustomPacketPayload {
        public static final Type<Reply> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"globe_chart_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Reply> CODEC=StreamCodec.of(
                GlobeChartPackets::write,GlobeChartPackets::read);
        @Override public Type<Reply> type() {return TYPE;}
    }

    private static void require(boolean valid) {
        if(!valid) throw new IllegalArgumentException("Invalid globe chart payload");
    }

    private static void header(int side,int sea,int size,int paths) {
        require(side>=4096&&side<=1_048_576&&side%16==0&&sea>=32&&sea<=96);
        require(size>0&&size<=MAX_SIZE&&paths<=MAX_PATHS);
    }

    private static void path(int count,int weight,int remaining) {
        require(count>=2&&count<=remaining&&weight>=1&&weight<=3);
    }

    private static void check(GlobeChart c) {
        header(c.side(),c.sea(),c.size(),c.rivers().size());
        require(c.land().length==c.size()*c.size()&&c.height().length==c.land().length);
        for(byte land:c.land()) require(land>=0&&land<=6);
        int left=MAX_VERTICES;
        for(var river:c.rivers()) {
            int[] x=river.x(),z=river.z();
            int count=x.length;
            path(count,river.weight(),left);
            require(z.length==count);
            left-=count;
            int half=c.side()/2;
            for(int i=0;i<count;i++) require(x[i]>=-half&&x[i]<=half&&z[i]>=-half&&z[i]<=half);
        }
    }

    // The fixed-width layout bounds even incompressible charts below the 1 MiB clientbound limit.
    private static void write(RegistryFriendlyByteBuf b,Reply reply) {
        var c=reply.chart();
        check(c);
        b.writeInt(reply.token()).writeInt(c.side()).writeInt(c.sea()).writeBoolean(c.wrapped());
        b.writeShort(c.size()).writeShort(c.rivers().size());
        b.writeBytes(c.land());
        for(short y:c.height()) b.writeShort(y);
        for(var river:c.rivers()) {
            int[] x=river.x(),z=river.z();
            b.writeByte(river.weight()).writeShort(x.length);
            for(int i=0;i<x.length;i++) b.writeInt(x[i]).writeInt(z[i]);
        }
    }

    private static Reply read(RegistryFriendlyByteBuf b) {
        require(b.readableBytes()>=17&&b.readableBytes()<=MAX_BYTES);
        int token=b.readInt(),side=b.readInt(),sea=b.readInt(),wrap=b.readUnsignedByte();
        int size=b.readUnsignedShort(),paths=b.readUnsignedShort();
        header(side,sea,size,paths);
        int cells=size*size;
        require(wrap<=1&&b.readableBytes()>=3*cells+19*paths);
        var land=new byte[cells];
        b.readBytes(land);
        var height=new short[cells];
        for(int i=0;i<cells;i++) height[i]=b.readShort();
        var rivers=new ArrayList<GlobeChart.River>(paths);
        int left=MAX_VERTICES;
        for(int i=0;i<paths;i++) {
            require(b.readableBytes()>=3);
            int weight=b.readUnsignedByte(),count=b.readUnsignedShort();
            path(count,weight,left);
            require(b.readableBytes()>=8*count);
            left-=count;
            int[] x=new int[count],z=new int[count];
            for(int j=0;j<count;j++) {x[j]=b.readInt();z[j]=b.readInt();}
            rivers.add(new GlobeChart.River(x,z,weight));
        }
        require(!b.isReadable());
        var chart=new GlobeChart(side,sea,wrap!=0,size,land,height,List.copyOf(rivers));
        check(chart);
        return new Reply(token,chart);
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE,Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Reply.TYPE,Reply.CODEC);
        ServerLifecycleEvents.SERVER_STARTING.register(server->SESSIONS.put(server,new Session()));
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE,(request,context)->{
            var player=context.player();
            var session=SESSIONS.get(player.level().getServer());
            if(session!=null) session.request(player,request.token());
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var session=SESSIONS.get(server);
            if(session!=null) session.deliver(server);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->{
            var session=SESSIONS.get(server);
            if(session!=null) session.forget(handler.player.getUUID());
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{
            var session=SESSIONS.get(server);
            if(session!=null) session.unload(level);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{
            var session=SESSIONS.remove(server);
            if(session!=null) session.close();
        });
    }

    /** Only server-thread callers touch the cache. One future also holds the completed result.
     * The worker receives the model alone and never calls back into a stopping server. */
    static final class Charts<K> implements AutoCloseable {
        private final Map<K,Future<GlobeChart>> charts=new IdentityHashMap<>();
        private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(4),Thread.ofPlatform().daemon().name("planet-globe-chart").factory());

        Charts() {worker.allowCoreThreadTimeOut(true);}

        Future<GlobeChart> get(K planet,Supplier<GlobeChart> build) {
            var existing=charts.get(planet);
            if(existing!=null) return existing;
            var task=worker.submit(()->{
                var chart=build.get();
                check(chart);
                return chart;
            });
            charts.put(planet,task);
            return task;
        }

        void remove(K planet) {
            var task=charts.remove(planet);
            if(task!=null) {
                task.cancel(true);
                worker.purge();
            }
        }

        @Override public void close() {
            charts.values().forEach(task->task.cancel(true));
            charts.clear();
            worker.shutdownNow();
        }
    }

    // The client associates its token with the opening dimension even after a portal crossing.
    private record Key(UUID id,ServerLevel level) {}
    private record Pending(ServerPlayer player,int token,Future<GlobeChart> chart) {}
    private record Sent(int tick,int token) {}

    private static final class Session {
        private final Charts<ServerLevel> charts=new Charts<>();
        private final Map<Key,Pending> waiting=new LinkedHashMap<>();
        private final Map<UUID,Sent> sent=new HashMap<>();

        void request(ServerPlayer player,int token) {
            var level=player.level();
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)
                    ||!ServerPlayNetworking.canSend(player,Reply.TYPE)) return;
            var id=player.getUUID();
            var last=sent.get(id);
            if(last!=null&&last.token()==token) return;
            var key=new Key(id,level);
            var previous=waiting.get(key);
            if(previous!=null&&previous.token()==token) return;
            var model=generator.model();
            try {
                var task=charts.get(level,()->GlobeChart.from(model));
                waiting.put(key,new Pending(player,token,task));
            } catch(java.util.concurrent.RejectedExecutionException ignored) {
                // An overloaded worker must never spill onto the server thread.
            }
        }

        void forget(UUID id) {
            waiting.keySet().removeIf(k->k.id().equals(id));
            sent.remove(id);
        }

        void unload(ServerLevel level) {
            charts.remove(level);
            waiting.keySet().removeIf(k->k.level()==level);
        }

        // Coalesce quick reopens to the newest token, including while rate limited.
        // Send at most one large chart per tick and one per player per five seconds.
        void deliver(MinecraftServer server) {
            if(waiting.isEmpty()) return;
            int tick=server.getTickCount();
            var iterator=waiting.entrySet().iterator();
            while(iterator.hasNext()) {
                var entry=iterator.next();
                var key=entry.getKey();
                var id=key.id();
                var p=entry.getValue();
                var player=server.getPlayerList().getPlayer(id);
                if(player==null||player.connection!=p.player().connection) {
                    iterator.remove();
                    continue;
                }
                var last=sent.get(id);
                if(!p.chart().isDone()||last!=null&&tick-last.tick()<100) continue;
                iterator.remove();
                if(p.chart().state()==Future.State.FAILED) {
                    RealisticWorldgen.LOGGER.warn("Could not build globe chart",p.chart().exceptionNow());
                    unload(key.level());
                    return;
                }
                if(!p.chart().isCancelled()&&ServerPlayNetworking.canSend(player,Reply.TYPE)) {
                    sent.put(id,new Sent(tick,p.token()));
                    ServerPlayNetworking.send(player,new Reply(p.token(),p.chart().resultNow()));
                    return;
                }
            }
        }

        void close() {
            waiting.clear();
            sent.clear();
            charts.close();
        }
    }
}
