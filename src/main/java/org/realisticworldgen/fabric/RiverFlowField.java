package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowLaw;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The server's quantized river flow field (design 3.1.4): one map of {@link RiverFlowChunk} per {@link ServerLevel},
 * filled when a chunk loads by ONE daemon worker ({@code rwg-river-flow}).
 *
 * <p><b>Jobs</b> run nearest-to-any-player first. The queue is capped at {@value #QUEUE_CAP} and drops the farthest job.
 * A dropped job is never stranded: the send gate (3.2.1) calls {@link #readyForSend}, which re-enqueues a missing chunk
 * at the FRONT each time it is asked, and a physics read of a chunk whose job was dropped re-enqueues it too. Entries
 * move to a {@value #LRU_CAP}-entry LRU on chunk unload and return on the next load, so walking back and forth costs
 * nothing. A chunk that cannot hold a river (the quick reject of {@link RiverCurrents#mayHaveRiver}) is answered
 * synchronously at load with an empty chunk and costs the worker nothing. CUBE topology and waterfall reaches stay
 * excluded (both by {@link RiverCurrents}).</p>
 *
 * <p>{@link #chunk} is O(1) and lock free. A chunk not yet prepared answers null ("no river") for a few milliseconds,
 * which is vanilla behaviour, never wrong behaviour. {@code SERVER_STOPPED} and level unload clear the maps and the queue.</p>
 *
 * <p><b>Thread safety:</b> the maps are concurrent; the queue is one monitor; the immutable chunks are shared freely. The
 * server thread loads, unloads and reads; the worker only builds. Player positions are snapshotted by the server thread
 * each tick into a volatile array, so the worker never touches a live level.</p>
 */
public final class RiverFlowField {
    public static final int QUEUE_CAP=4096,LRU_CAP=4096;
    private static final Logger LOG=LoggerFactory.getLogger(RealisticWorldgen.ID);
    private static final Engine ENGINE=new Engine(true);
    private static final Map<ServerLevel,Field> FIELDS=new ConcurrentHashMap<>();
    private static boolean registered;

    private RiverFlowField() {}

    /** Preparation timing of the river chunks one field built (empty quick-reject chunks are not counted). */
    public record Stats(long count,double meanMs,double p95Ms,double maxMs) {}

    /** The field of one level. Package-private: tests drive it directly with their own {@link Engine}. */
    static final class Field {
        final Engine engine;
        final RiverCurrents currents;
        final long identity;
        final ConcurrentHashMap<Long,RiverFlowChunk> chunks=new ConcurrentHashMap<>();
        final Set<Long> loaded=ConcurrentHashMap.newKeySet();
        final Set<Long> dropped=ConcurrentHashMap.newKeySet();
        private final LinkedHashMap<Long,RiverFlowChunk> lru=new LinkedHashMap<>(64,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Long,RiverFlowChunk> eldest) {return size()>LRU_CAP;}
        };
        volatile long[] players=new long[0];
        volatile boolean closed;
        private final long[] ring=new long[1024];
        private long prepared,totalNanos,maxNanos;

        Field(Engine engine,RiverCurrents currents,long identity) {
            this.engine=engine;this.currents=currents;this.identity=identity;
        }

        /** A chunk finished loading: restore it from the LRU, answer a riverless chunk now, else queue it. */
        void onLoad(int cx,int cz) {
            if(closed)return;
            long key=pack(cx,cz);
            synchronized(this) {
                loaded.add(key);
                if(chunks.containsKey(key))return;
                RiverFlowChunk cached;
                synchronized(lru) {cached=lru.remove(key);}
                if(cached!=null) {chunks.put(key,cached);return;}
                if(!currents.mayHaveRiver(cx,cz)) {chunks.put(key,RiverFlowChunk.empty(cx,cz,identity));return;}
            }
            engine.enqueue(this,cx,cz,false);
        }

        /** Cancel waiting work on unload. Finished and in-flight results still go to the LRU. */
        void onUnload(int cx,int cz) {
            long key=pack(cx,cz);
            synchronized(this) {
                loaded.remove(key);
                RiverFlowChunk chunk=chunks.remove(key);
                if(chunk!=null)synchronized(lru) {lru.put(key,chunk);}
            }
            engine.cancel(this,key);
        }

        boolean preparing(int cx,int cz) {
            long key=pack(cx,cz);
            return !closed&&!chunks.containsKey(key)&&loaded.contains(key);
        }

        /** O(1), lock free: the prepared chunk, or null (no river yet). Re-enqueues a chunk whose job was dropped. */
        RiverFlowChunk get(int cx,int cz) {
            long key=pack(cx,cz);
            RiverFlowChunk chunk=chunks.get(key);
            if(chunk==null&&!dropped.isEmpty()&&dropped.remove(key))engine.enqueue(this,cx,cz,true);
            return chunk;
        }

        /**
         * The send gate's question: true for a riverless chunk and for one whose flow chunk exists; otherwise false, and
         * the job goes (back) to the front of the queue each time it is asked.
         */
        boolean ready(int cx,int cz) {
            if(closed||chunks.containsKey(pack(cx,cz)))return true;
            if(!currents.mayHaveRiver(cx,cz))return true;
            engine.enqueue(this,cx,cz,true);
            return false;
        }

        void setPlayers(long[] chunkPositions) {players=chunkPositions==null?new long[0]:chunkPositions;}

        /** Called by the engine with a finished chunk; keeps it only while its chunk is still loaded. */
        void accept(int cx,int cz,RiverFlowChunk chunk,long nanos) {
            long key=pack(cx,cz);
            synchronized(this) {
                dropped.remove(key);
                if(closed)return;
                if(loaded.contains(key))chunks.put(key,chunk);
                else synchronized(lru) {lru.put(key,chunk);}
                ring[(int)(prepared&1023)]=nanos;prepared++;totalNanos+=nanos;maxNanos=Math.max(maxNanos,nanos);
            }
        }

        Stats stats() {
            synchronized(this) {
                if(prepared==0)return new Stats(0,0,0,0);
                int n=(int)Math.min(prepared,1024);
                long[] sorted=java.util.Arrays.copyOf(ring,n);
                java.util.Arrays.sort(sorted);
                return new Stats(prepared,totalNanos/1e6/prepared,sorted[Math.min(n-1,(int)Math.ceil(n*.95)-1)]/1e6,maxNanos/1e6);
            }
        }

        int lruSize() {synchronized(lru) {return lru.size();}}

        void close() {
            closed=true;
            engine.remove(this);
            synchronized(this) {chunks.clear();loaded.clear();dropped.clear();synchronized(lru) {lru.clear();}}
        }
    }

    private record Key(Field field,long chunk) {}
    private static final class Job {
        final Field field;final long chunk;final long seq;boolean front;
        Job(Field field,long chunk,long seq,boolean front) {this.field=field;this.chunk=chunk;this.seq=seq;this.front=front;}
    }

    /**
     * The shared job queue and its one worker thread. {@code autostart=false} (tests) leaves the worker off and lets the
     * caller run jobs with {@link #step()}.
     */
    static final class Engine {
        private final Object lock=new Object();
        private final HashMap<Key,Job> queue=new HashMap<>();
        private final boolean autostart;
        private Thread worker;
        private long sequence;

        Engine(boolean autostart) {this.autostart=autostart;}

        int queued() {synchronized(lock) {return queue.size();}}

        boolean contains(Field field,int cx,int cz) {synchronized(lock) {return queue.containsKey(new Key(field,pack(cx,cz)));}}

        void cancel(Field field,long chunk) {
            synchronized(lock) {
                if(field.loaded.contains(chunk))return; // Already reloaded.
                queue.remove(new Key(field,chunk));
                // Eviction publishes retry markers under the same lock.
                field.dropped.remove(chunk);
            }
        }

        /** Queues a job; a job already queued only gains the front flag. Over {@link RiverFlowField#QUEUE_CAP} the farthest job is dropped. */
        void enqueue(Field field,int cx,int cz,boolean front) {
            long chunk=pack(cx,cz);
            synchronized(lock) {
                if(field.closed||!field.loaded.contains(chunk))return;
                Key key=new Key(field,chunk);
                Job existing=queue.get(key);
                if(existing!=null) {if(front)existing.front=true;return;}
                if(field.chunks.containsKey(chunk))return;
                queue.put(key,new Job(field,chunk,sequence++,front));
                if(queue.size()>QUEUE_CAP) {
                    Job worst=null;long worstDistance=-1;
                    for(Job job:queue.values()) {
                        if(job.front)continue;
                        long d=distance(job);
                        if(worst==null||d>worstDistance||(d==worstDistance&&job.seq>worst.seq)) {worst=job;worstDistance=d;}
                    }
                    if(worst==null)for(Job job:queue.values())if(worst==null||job.seq<worst.seq)worst=job;
                    queue.remove(new Key(worst.field,worst.chunk));
                    worst.field.dropped.add(worst.chunk);
                }
                if(autostart&&worker==null) {
                    worker=new Thread(this::run,"rwg-river-flow");
                    worker.setDaemon(true);
                    worker.start();
                }
                lock.notify();
            }
        }

        /** Runs the next job on the calling thread; false when the queue is empty. */
        boolean step() {
            Job job;
            synchronized(lock) {job=pollLocked();}
            if(job==null)return false;
            process(job);
            return true;
        }

        void remove(Field field) {
            synchronized(lock) {queue.keySet().removeIf(key->key.field==field);}
        }

        void clear() {synchronized(lock) {queue.clear();}}

        private void run() {
            while(true) {
                Job job;
                synchronized(lock) {
                    while((job=pollLocked())==null) {
                        try {lock.wait();} catch(InterruptedException e) {return;}
                    }
                }
                process(job);
            }
        }

        /** Front jobs first, then nearest to any player, then oldest. */
        private Job pollLocked() {
            Job best=null;long bestDistance=0;
            for(Job job:queue.values()) {
                long d=job.front?-1:distance(job);
                if(best==null||d<bestDistance||(d==bestDistance&&job.seq<best.seq)) {best=job;bestDistance=d;}
            }
            if(best!=null)queue.remove(new Key(best.field,best.chunk));
            return best;
        }

        private static long distance(Job job) {
            long[] players=job.field.players;
            if(players.length==0)return 0;
            int cx=(int)(job.chunk>>32),cz=(int)job.chunk;
            long best=Long.MAX_VALUE;
            for(long p:players) {
                long dx=cx-(int)(p>>32),dz=cz-(int)p;
                best=Math.min(best,dx*dx+dz*dz);
            }
            return best;
        }

        private void process(Job job) {
            Field field=job.field;
            int cx=(int)(job.chunk>>32),cz=(int)job.chunk;
            if(field.closed||field.chunks.containsKey(job.chunk)) {field.dropped.remove(job.chunk);return;}
            long start=System.nanoTime();
            RiverFlowChunk chunk;
            try {
                chunk=RiverFlowChunk.build(cx,cz,field.identity,field.currents);
            } catch(Throwable error) {
                LOG.warn("River flow chunk {},{} failed; the chunk reads as no river",cx,cz,error);
                chunk=RiverFlowChunk.empty(cx,cz,field.identity);
            }
            field.accept(cx,cz,chunk,System.nanoTime()-start);
        }
    }

    static long pack(int cx,int cz) {return ((long)cx<<32)|(cz&0xffffffffL);}

    /** The identity a client checks: the model fingerprint XOR the flow law version. */
    static long identityOf(long modelFingerprint) {return modelFingerprint^RiverFlowLaw.FLOW_LAW_VERSION;}

    /** Hooks the chunk, tick and lifecycle events. Called once from {@link RealisticWorldgen}. */
    public static synchronized void register() {
        if(registered)return;
        registered=true;
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            Field field=field(level);
            if(field!=null)field.onLoad(chunk.getPos().x(),chunk.getPos().z());
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            Field field=FIELDS.get(level);
            if(field!=null)field.onUnload(chunk.getPos().x(),chunk.getPos().z());
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(FIELDS.isEmpty())return;
            for(ServerLevel level:server.getAllLevels()) {
                Field field=FIELDS.get(level);
                if(field==null)continue;
                var players=level.players();
                long[] positions=new long[players.size()];
                for(int i=0;i<positions.length;i++) {
                    ServerPlayer player=players.get(i);
                    positions[i]=pack(player.getBlockX()>>4,player.getBlockZ()>>4);
                }
                field.setPlayers(positions);
            }
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{
            Field field=FIELDS.remove(level);
            if(field!=null)field.close();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server->clearAll());
    }

    /** Drops every field and the queue (server stop). */
    static void clearAll() {
        Collection<Field> all=FIELDS.values();
        for(Field field:all)field.close();
        FIELDS.clear();
        ENGINE.clear();
    }

    /** The field of a planet level, created on first use; null for a level that is not a planet or has CUBE topology. */
    static Field field(ServerLevel level) {
        Field field=FIELDS.get(level);
        if(field!=null)return field;
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return null;
        var model=generator.model();
        if(model.config.topology()==PlanetConfig.Topology.CUBE)return null;
        return FIELDS.computeIfAbsent(level,l->new Field(ENGINE,RiverCurrents.of(model),identityOf(model.fingerprint())));
    }

    /** A loaded chunk awaiting flow data. A prepared empty chunk is a known answer.
     *  This query never creates a field, requests a chunk or submits work. */
    public static boolean preparing(ServerLevel level,int chunkX,int chunkZ) {
        Field field=FIELDS.get(level);
        return field!=null&&field.preparing(chunkX,chunkZ);
    }

    /** The prepared flow chunk (chunk coordinates), or null while it is not prepared or holds no river. O(1). */
    public static RiverFlowChunk chunk(ServerLevel level,int chunkX,int chunkZ) {
        Field field=FIELDS.get(level);
        return field==null?null:field.get(chunkX,chunkZ);
    }

    /**
     * The send gate's check (design 3.2.1): true for a riverless chunk and when the flow chunk exists; otherwise false,
     * re-enqueuing the job at the front each time it is asked. A level without a field is always ready.
     */
    public static boolean readyForSend(ServerLevel level,int chunkX,int chunkZ) {
        Field field=field(level);
        return field==null||field.ready(chunkX,chunkZ);
    }

    /** The preparation timing of a level's worker so far, or null for a level without a field. */
    public static Stats stats(ServerLevel level) {
        Field field=FIELDS.get(level);
        return field==null?null:field.stats();
    }
}
