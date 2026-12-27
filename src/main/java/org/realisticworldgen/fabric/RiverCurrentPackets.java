package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowLaw;
import java.util.*;

/** Bounded authored current columns around each player. The client never constructs a planet model. */
public final class RiverCurrentPackets {
    public static final int RADIUS_CHUNKS=5,MAX_CHUNKS=121,MAX_COLUMNS=4096;
    public static final int BUILDS_PER_TICK=1,PASS_TICKS=10;
    private static final BuildBudget BUDGET=new BuildBudget();
    private static final Set<net.minecraft.server.level.ServerPlayer> PENDING=Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile long session=1;
    // A respawn replaces the ServerPlayer but can retain the same ClientLevel.
    // A serial shared by sends in this server session never restarts on player replacement.
    private static long serial;
    private static final Map<net.minecraft.server.level.ServerPlayer,Sent> SENT=new WeakHashMap<>();
    // Chunk key -> scales of the visible reaches in it. Retain only this player's current window and revision,
    // never the entire planet's routed scale map. A surveyed dry chunk has an empty map.
    private record Sent(String dimension,int centreX,int centreZ,long currentRevision,Map<Long,Map<Long,Double>> observed) {}
    private static final Map<ServerLevel,Survey> SURVEYS=new WeakHashMap<>();
    private static final List<int[]> NEAR_FIRST=offsets();
    /**
     * One river column of a prepared flow chunk, scale-free (RS-2): {@code baseSpeed} is the stored {@code u_col} at scale 1,
     * the live scale of {@code scaleKey} is applied when a packet is encoded, never when the chunk is cached.
     * {@code rapidByte} is the {@link RiverFlowChunk} layout: class+1 in the top 2 bits, 0..63 intensity.
     */
    record Sample(int local,float dirX,float dirZ,float baseSpeed,int minY,int maxY,int rapidByte,long scaleKey) {}
    private static final class Survey {
        List<Sample> cached(ServerLevel level,long key) {
            var hit=chunks.get(key);
            if(hit!=null)return hit;
            // Riverless terrain already prepared by the field needs no sampling budget.
            var prepared=RiverFlowField.chunk(level,(int)(key>>32),(int)key);
            return prepared!=null&&prepared.isEmpty()?List.of():null;
        }
        final LinkedHashMap<Long,List<Sample>> chunks=new LinkedHashMap<>(512,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long,List<Sample>> eldest) {return size()>512;}
        };
    }
    private RiverCurrentPackets() {}

    public record Column(int local,int minY,int maxY,short directionX,short directionZ,short encodedSpeed,byte rapid) {
        public Column {
            if(local<0||local>=256||minY<-2048||maxY>2048||minY>maxY||directionX==0&&directionZ==0)
                throw new IllegalArgumentException("Invalid river-current column");
        }
        public double x(){return directionX/32767.0;} public double z(){return directionZ/32767.0;}
        /** Decoded over {@link RiverFlowLaw#ABS_CAP} (RS-2): the server's own live speed, not the old 0.085 clip. */
        public double speedBlocksPerTick(){return Short.toUnsignedInt(encodedSpeed)/65535.0*RiverFlowLaw.ABS_CAP;}
        /** {@link RiverFlowLaw#RAPID_NONE} or the {@code RiverNetwork.RapidClass} ordinal. */
        public int rapidClass(){return ((rapid&0xff)>>6)-1;}
        /** Rapid intensity in [0,1]. */
        public double rapidIntensity(){return (rapid&63)/63.0;}
    }
    /** An empty chunk removes previously sent currents, e.g. after a pond fills. */
    public record Chunk(int x,int z,List<Column> columns) {
        public Chunk {
            columns=List.copyOf(columns);if(columns.size()>256)throw new IllegalArgumentException("Invalid current columns");
            var locals=new HashSet<Integer>();for(var c:columns)if(!locals.add(c.local))throw new IllegalArgumentException("Duplicate current column");
        }
    }
    public record State(String dimension,long session,long sequence,int centreX,int centreZ,List<Chunk> chunks) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"river_currents_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeLong(p.session);b.writeLong(p.sequence);b.writeInt(p.centreX);b.writeInt(p.centreZ);b.writeVarInt(p.chunks.size());
            for(var h:p.chunks){b.writeInt(h.x);b.writeInt(h.z);b.writeVarInt(h.columns.size());for(var c:h.columns){b.writeShort(c.local);b.writeInt(c.minY);b.writeInt(c.maxY);b.writeShort(c.directionX);b.writeShort(c.directionZ);b.writeShort(c.encodedSpeed);b.writeByte(c.rapid);}}
        },b->{
            String d=b.readUtf(128);long s=b.readLong(),q=b.readLong();int cx=b.readInt(),cz=b.readInt(),n=b.readVarInt(),total=0;
            if(d.isBlank()||s<=0||q<0||n<0||n>MAX_CHUNKS)throw new IllegalArgumentException("Invalid river-current state");
            var chunks=new ArrayList<Chunk>(n);
            for(int i=0;i<n;i++){int x=b.readInt(),z=b.readInt(),m=b.readVarInt();if(m<0||m>256||(total+=m)>MAX_COLUMNS)throw new IllegalArgumentException("Invalid river-current columns");var cols=new ArrayList<Column>(m);for(int j=0;j<m;j++)cols.add(new Column(b.readUnsignedShort(),b.readInt(),b.readInt(),b.readShort(),b.readShort(),b.readShort(),b.readByte()));chunks.add(new Chunk(x,z,cols));}
            return new State(d,s,q,cx,cz,chunks);
        });
        public State {
            if(dimension==null||dimension.isBlank()||session<=0||sequence<0)throw new IllegalArgumentException("Invalid river-current identity");
            chunks=List.copyOf(chunks);if(chunks.size()>MAX_CHUNKS)throw new IllegalArgumentException("Too many current chunks");
            var keys=new HashSet<Long>();int total=0;for(var h:chunks)if(Math.abs((long)h.x-centreX)>RADIUS_CHUNKS||Math.abs((long)h.z-centreZ)>RADIUS_CHUNKS||!keys.add(key(h.x,h.z))||(total+=h.columns.size())>MAX_COLUMNS)throw new IllegalArgumentException("Invalid river-current chunk set");
        }
        @Override public Type<State> type(){return TYPE;}
    }

    public static void register(){
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(server->{session=Math.max(1,session+1);serial=0;SENT.clear();SURVEYS.clear();PENDING.clear();});
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{PENDING.clear();SENT.clear();SURVEYS.clear();});
        net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register(
                (player,origin,destination)->{SENT.remove(player);PENDING.remove(player);});
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register(
                (before,after,alive)->{SENT.remove(before);PENDING.remove(before);});
        ServerTickEvents.START_SERVER_TICK.register(server->BUDGET.reset());
        ServerTickEvents.END_LEVEL_TICK.register(RiverCurrentPackets::tick);
    }

    private static void tick(ServerLevel level){
        if(level.players().isEmpty()||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        long gameTime=level.getGameTime();
        var players=level.players();
        var changedChunks=StandingWater.drainChanges(level);
        if(!changedChunks.isEmpty())for(var player:players) {
            var sent=SENT.get(player);
            if(sent==null||Collections.disjoint(changedChunks,sent.observed.keySet()))continue;
            var observed=new HashMap<>(sent.observed);
            observed.keySet().removeAll(changedChunks);
            SENT.put(player,new Sent(sent.dimension,sent.centreX,sent.centreZ,sent.currentRevision,Map.copyOf(observed)));
            PENDING.add(player);
        }
        var due=new ArrayList<net.minecraft.server.level.ServerPlayer>(players.size());
        // Phase-rotated by player index, rotated again by tick so the one-build budget is not always spent on player 0.
        for(int i=0;i<players.size();i++)if(due(gameTime,i,PENDING.contains(players.get(i))))due.add(players.get(i));
        if(due.isEmpty())return;
        Collections.rotate(due,-(int)Math.floorMod(gameTime,(long)due.size()));
        String dimension=level.dimension().identifier().toString();
        long currentRevision=SurfaceRiverFlowService.currentRevision(level);
        var survey=SURVEYS.computeIfAbsent(level,ignored->new Survey());
        for(var player:due){
            if(!ServerPlayNetworking.canSend(player,State.TYPE))continue;int cx0=player.getBlockX()>>4,cz0=player.getBlockZ()>>4;var old=SENT.get(player);
            boolean changed=old==null||!old.dimension.equals(dimension)||old.centreX!=cx0||old.centreZ!=cz0;
            if(!changed&&old.currentRevision==currentRevision&&old.observed.size()==MAX_CHUNKS)continue;
            var observed=new HashMap<Long,Map<Long,Double>>();
            if(old!=null&&old.dimension.equals(dimension)&&old.currentRevision==currentRevision) {
                for(var entry:old.observed.entrySet()) {
                    long key=entry.getKey();
                    int x=(int)(key>>32),z=(int)key;
                    if(Math.abs((long)x-cx0)<=RADIUS_CHUNKS&&Math.abs((long)z-cz0)<=RADIUS_CHUNKS)
                        observed.put(key,entry.getValue());
                }
            }
            var walk=walk(cx0,cz0,observed.keySet(),key->level.hasChunk((int)(key>>32),(int)key),key->survey.cached(level,key),
                    key->timedBuild(()->sampleChunk(()->RiverFlowField.readyForSend(level,(int)(key>>32),(int)key),
                            ()->RiverFlowField.chunk(level,(int)(key>>32),(int)key)),System::nanoTime),BUDGET::tryBuild,MAX_COLUMNS);
            for(var hit:walk.hits())survey.chunks.put(hit.key(),hit.samples());
            var chunks=replacements(level,walk.hits(),observed,key->SurfaceRiverFlowService.currentScale(level,key));
            if(!chunks.isEmpty())changed=true;
            if(walk.deferred())PENDING.add(player);else PENDING.remove(player);
            if(changed)ServerPlayNetworking.send(player,new State(dimension,session,++serial,cx0,cz0,chunks));
            if(changed||!walk.hits().isEmpty()||old.currentRevision!=currentRevision)
                SENT.put(player,new Sent(dimension,cx0,cz0,currentRevision,Map.copyOf(observed)));
        }
    }

    // Commits can change live scales before the next window revision. A late chunk or pond edit
    // must agree with the same reach still drawn next door. Other reaches use the latest scale.
    static List<Chunk> replacements(Object level,List<Hit> hits,Map<Long,Map<Long,Double>> observed,
                                    java.util.function.LongToDoubleFunction current) {
        if(hits.isEmpty())return List.of();
        var retained=new HashMap<Long,Double>();
        // A single late chunk needs at most 32 keys. Probe once per visible reach
        // instead of copying every retained entry. Share one union for larger batches.
        boolean single=hits.size()==1;
        if(!single)observed.values().forEach(retained::putAll);
        var chunks=new ArrayList<Chunk>();
        for(var hit:hits) {
            if(hit.samples().isEmpty()) {
                observed.put(hit.key(),Map.of());
                continue;
            }
            var visible=new HashMap<Long,Double>();
            var cols=new ArrayList<Column>(hit.samples().size());
            long lastKey=0;
            Double scale=null;
            for(var s:hit.samples()) {
                if(StandingWater.contains(level,hit.cx()*16+(s.local()&15),hit.cz()*16+(s.local()>>4)))continue;
                if(scale==null||lastKey!=s.scaleKey()) {
                    lastKey=s.scaleKey();
                    Long key=lastKey;
                    scale=retained.get(key);
                    if(scale==null) {
                        if(single)for(var prior:observed.values()) {
                            scale=prior.get(key);
                            if(scale!=null)break;
                        }
                        if(scale==null)scale=current.applyAsDouble(key);
                        retained.put(key,scale);
                    }
                    visible.put(key,scale);
                }
                cols.add(encode(s,scale));
            }
            observed.put(hit.key(),Map.copyOf(visible));
            // A pond masking the last column must still clear the previous chunk.
            chunks.add(new Chunk(hit.cx(),hit.cz(),cols));
        }
        return chunks;
    }

    /**
     * The scale-free samples of one chunk from the server's prepared flow field (the data {@code RiverFlow.sampleColumn} reads).
     * Null when the chunk is not prepared yet ({@code ready} false: a refused build, the walk defers it and the chunk lookup is
     * never called); an empty list for a riverless chunk.
     */
    static List<Sample> sampleChunk(java.util.function.BooleanSupplier ready,java.util.function.Supplier<RiverFlowChunk> chunk){
        if(!ready.getAsBoolean())return null;
        RiverFlowChunk flow=chunk.get();
        if(flow==null||flow.isEmpty())return List.of();
        var sampled=new ArrayList<Sample>(flow.columnCount());
        for(int local=0;local<RiverFlowChunk.COLUMNS;local++){
            if(!flow.present(local)||unit(flow.dirX(local))==0&&unit(flow.dirZ(local))==0)continue;
            int rapidClass=flow.rapidClass(local);
            int rapidByte=rapidClass<0?0:((rapidClass+1)<<6)|Math.round(Math.clamp(flow.rapid(local),0f,1f)*63);
            sampled.add(new Sample(local,flow.dirX(local),flow.dirZ(local),flow.baseSpeed(local),flow.minY(local),flow.maxY(local),
                    rapidByte,flow.scaleKey(local)));
        }
        return List.copyOf(sampled);
    }

    /** Every player is visited every {@link #PASS_TICKS} ticks (phase = player index); a player with an unfinished cold window is visited every tick. */
    static boolean due(long gameTime,int playerIndex,boolean pending){
        return pending||Math.floorMod(gameTime+playerIndex,(long)PASS_TICKS)==0;
    }

    /** Server-wide cap on uncached chunk builds per server tick. */
    static final class BuildBudget {
        private int used;
        void reset(){used=0;}
        boolean tryBuild(){if(used>=BUILDS_PER_TICK)return false;used++;return true;}
        int used(){return used;}
    }

    record Hit(long key,int cx,int cz,List<Sample> samples) {}
    record Walk(List<Hit> hits,boolean deferred) {}

    /**
     * Nearest-first walk of a player's window. A cached chunk is always returned; an uncached one is built only while the
     * budget lasts and otherwise skipped (continue, so cached chunks farther out still go out) and reported as deferred.
     */
    static Walk walk(int cx0,int cz0,Set<Long> observed,java.util.function.LongPredicate hasChunk,
                     java.util.function.LongFunction<List<Sample>> cached,java.util.function.LongFunction<List<Sample>> build,
                     java.util.function.BooleanSupplier budget,int maxColumns){
        var hits=new ArrayList<Hit>();boolean deferred=false;int total=0;
        for(var offset:NEAR_FIRST){
            int cx=cx0+offset[0],cz=cz0+offset[1];long key=key(cx,cz);
            if(observed.contains(key)||!hasChunk.test(key))continue;
            List<Sample> samples=cached.apply(key);
            if(samples==null){
                if(!budget.getAsBoolean()){deferred=true;continue;}
                samples=build.apply(key);
                if(samples==null){deferred=true;continue;} // a refused build (chunk not prepared): unobserved, tried again
            }
            if(total+samples.size()>maxColumns){deferred=true;break;}
            total+=samples.size();hits.add(new Hit(key,cx,cz,samples));
        }
        return new Walk(hits,deferred);
    }

    private static final java.util.concurrent.atomic.AtomicLong BUILD_COUNT=new java.util.concurrent.atomic.AtomicLong(),
            BUILD_NANOS=new java.util.concurrent.atomic.AtomicLong(),BUILD_MAX_NANOS=new java.util.concurrent.atomic.AtomicLong();
    static <T> T timedBuild(java.util.function.Supplier<T> build,java.util.function.LongSupplier clock){
        long start=clock.getAsLong();T result=build.get();recordBuild(clock.getAsLong()-start);return result;
    }
    static void recordBuild(long nanos){BUILD_COUNT.incrementAndGet();BUILD_NANOS.addAndGet(nanos);BUILD_MAX_NANOS.accumulateAndGet(nanos,Math::max);}
    static long buildCount(){return BUILD_COUNT.get();}
    static long buildNanosTotal(){return BUILD_NANOS.get();}
    static long buildNanosMax(){return BUILD_MAX_NANOS.get();}
    static void resetBuildStats(){BUILD_COUNT.set(0);BUILD_NANOS.set(0);BUILD_MAX_NANOS.set(0);}

    /** Speed over {@link RiverFlowLaw#ABS_CAP}, 0..65535. */
    static short encodeSpeed(double blocksPerTick){return(short)Math.round(Math.clamp(blocksPerTick/RiverFlowLaw.ABS_CAP,0,1)*65535);}

    /** A column of a scale-free sample under the live scale: {@code speed = liveSpeed(base, scale)}, the server physics number. */
    static Column encode(Sample s,double scale){
        if(!Double.isFinite(scale)||scale<0)throw new IllegalArgumentException("Invalid routed current scale");
        return new Column(s.local(),s.minY(),s.maxY(),unit(s.dirX()),unit(s.dirZ()),encodeSpeed(RiverFlowLaw.riverSpeed(s.baseSpeed(),scale)),(byte)s.rapidByte());
    }
    static Column encode(int local,RiverCurrents.Current c){return encode(local,c,1);}
    static Column encode(int local,RiverCurrents.Current c,double scale){
        if(!Double.isFinite(scale)||scale<0)throw new IllegalArgumentException("Invalid routed current scale");
        return new Column(local,c.minY(),c.maxY(),unit(c.directionX()),unit(c.directionZ()),encodeSpeed(c.speedBlocksPerTick()*scale),(byte)0);
    }
    private static List<int[]> offsets(){
        var result=new ArrayList<int[]>(MAX_CHUNKS);
        for(int dz=-RADIUS_CHUNKS;dz<=RADIUS_CHUNKS;dz++)for(int dx=-RADIUS_CHUNKS;dx<=RADIUS_CHUNKS;dx++)result.add(new int[]{dx,dz});
        result.sort(Comparator.comparingInt((int[] p)->p[0]*p[0]+p[1]*p[1]).thenComparingInt(p->p[1]).thenComparingInt(p->p[0]));
        return List.copyOf(result);
    }
    private static short unit(double v){return(short)Math.round(Math.clamp(v,-1,1)*32767);} static long key(int x,int z){return((long)x<<32)^(z&0xffffffffL);}
}
