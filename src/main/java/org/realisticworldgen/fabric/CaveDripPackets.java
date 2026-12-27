package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.CaveCeilingDrips;
import org.realisticworldgen.planet.CaveDripSources;
import org.realisticworldgen.planet.PlanetModel;

import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntPredicate;
import java.util.function.LongPredicate;

/**
 * Bounded server observations for cave-ceiling water drops.
 *
 * <p>The immutable cave model supplies exact final cave air and a recharge-derived seep intensity. The server then checks
 * only already-loaded blocks: an open site must currently see raining sky; a seep site must still have air below a full,
 * fluid-free roof; every site must have a loaded impact within {@link CaveCeilingDrips#MAX_DROP}. Nothing here loads a
 * chunk or infers water from a biome. Modeled candidates are cached in a small per-level LRU; live block evidence is read
 * afresh for every packet.</p>
 */
public final class CaveDripPackets {
    public static final int REACH=48,MAX_SITES=24,FRESH_TICKS=60;
    static final int SEND_GATE=20,DISCOVER_PER_SEND=2,MODELED_PER_CHUNK=64,CACHE_CHUNKS=128,INSPECT_CAP=48;

    /** Server-thread bookkeeping. Immutable model failures get two delayed retries, then remain suppressed while cached. */
    static final class Preparation {
        private record Failure(int attempts,long retryAt) {}
        final Set<Long> pending=new HashSet<>();
        final LinkedHashMap<Long,List<CaveCeilingDrips.Source>> chunks=boundedMap();
        private final LinkedHashMap<Long,Failure> failures=boundedMap();

        private static <T> LinkedHashMap<Long,T> boundedMap() {
            return new LinkedHashMap<>(32,.75F,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Long,T> eldest) {
                    return size()>CACHE_CHUNKS;
                }
            };
        }
        boolean offer(long chunk,long tick) {
            if(chunks.containsKey(chunk)||pending.contains(chunk))return false;
            var failure=failures.get(chunk);
            if(failure!=null&&(failure.attempts>=3||tick<failure.retryAt))return false;
            return pending.add(chunk);
        }
        void cancel(long chunk){pending.remove(chunk);}
        void complete(long chunk,List<CaveCeilingDrips.Source> sources) {
            pending.remove(chunk);failures.remove(chunk);chunks.put(chunk,List.copyOf(sources));
        }
        void fail(long chunk,long tick) {
            pending.remove(chunk);
            var previous=failures.get(chunk);int attempts=previous==null?1:previous.attempts+1;
            long delay=attempts==1?200:1200;
            long retryAt=tick>Long.MAX_VALUE-delay?Long.MAX_VALUE:tick+delay;
            failures.put(chunk,new Failure(attempts,retryAt));
        }
    }

    private static final class Cache {
        final long epoch;
        final PlanetModel model;
        final Preparation preparation=new Preparation();
        final ConcurrentLinkedQueue<Prepared> completed=new ConcurrentLinkedQueue<>();
        int nextPlayer;
        boolean warnedFailure;
        Cache(long epoch,PlanetModel model){this.epoch=epoch;this.model=model;}
    }
    private record Prepared(long epoch,long chunk,List<CaveCeilingDrips.Source> sources,RuntimeException failure) {}
    private static final Map<ServerLevel,Cache> CACHES=new WeakHashMap<>();
    private static final AtomicLong EPOCH=new AtomicLong();
    private static final ThreadPoolExecutor PREPARER=new ThreadPoolExecutor(1,1,20,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(8),r->{var t=new Thread(r,"realistic-worldgen-cave-drips");t.setDaemon(true);return t;},
        new ThreadPoolExecutor.AbortPolicy());

    public record Site(int x,int airY,int z,int impactY,CaveCeilingDrips.Kind kind,float strength,boolean waterImpact) {
        public Site {
            Objects.requireNonNull(kind);
            int drop=airY-impactY;
            if(drop<CaveCeilingDrips.MIN_DROP||drop>CaveCeilingDrips.MAX_DROP
                    ||!Float.isFinite(strength)||strength<=0||strength>1)
                throw new IllegalArgumentException("invalid cave drip site");
        }
    }
    public record State(String dimension,long observedTick,List<Site> sites) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"cave_drips_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeVarLong(p.observedTick);b.writeVarInt(p.sites.size());
            for(var s:p.sites) {
                b.writeInt(s.x);b.writeInt(s.airY);b.writeInt(s.z);b.writeInt(s.impactY);
                b.writeByte(s.kind.ordinal());b.writeFloat(s.strength);b.writeBoolean(s.waterImpact);
            }
        },b->{
            String dimension=b.readUtf(128);long tick=b.readVarLong();int n=b.readVarInt();
            if(dimension.isBlank()||tick<0||n<0||n>MAX_SITES)throw new IllegalArgumentException("invalid cave drip packet");
            var sites=new ArrayList<Site>(n);
            for(int i=0;i<n;i++) {
                int x=b.readInt(),y=b.readInt(),z=b.readInt(),impact=b.readInt(),kind=b.readUnsignedByte();
                float strength=b.readFloat();boolean water=b.readBoolean();
                if(kind>=CaveCeilingDrips.Kind.values().length)throw new IllegalArgumentException("invalid cave drip kind");
                sites.add(new Site(x,y,z,impact,CaveCeilingDrips.Kind.values()[kind],strength,water));
            }
            return new State(dimension,tick,List.copyOf(sites));
        });
        public State {
            Objects.requireNonNull(dimension);sites=List.copyOf(sites);
            if(dimension.isBlank()||observedTick<0||sites.size()>MAX_SITES)
                throw new IllegalArgumentException("invalid cave drip state");
        }
        @Override public Type<State> type(){return TYPE;}
    }

    /** Read-only loaded-block evidence used by both the server and focused native tests. */
    interface LoadedColumn {
        boolean loaded(int x,int z);
        BlockState state(int x,int y,int z);
        boolean canSeeSky(int x,int y,int z);
        boolean rainingAt(int x,int y,int z);
        float rainStrength();
    }

    private CaveDripPackets() {}

    private record Viewer(ServerPlayer player,int x,int y,int z,float rain) {}

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);
        ServerLifecycleEvents.SERVER_STOPPED.register(server->cancelPending());
        ServerTickEvents.END_LEVEL_TICK.register(level->{
            long tick=level.getGameTime();
            if(Math.floorMod(tick,SEND_GATE)!=13
                    ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            var cache=CACHES.get(level);
            var viewers=new ArrayList<Viewer>();
            for(var player:level.players()) {
                if(!ServerPlayNetworking.canSend(player,State.TYPE))continue;
                // Sample local rain once. A dry viewer can still see a seep under a nearby roof.
                float rain=(float)RegionalWeatherService.rainAt(level,player.getX(),player.getZ());
                viewers.add(new Viewer(player,player.getBlockX(),player.getBlockY(),player.getBlockZ(),rain));
            }
            if(viewers.isEmpty()) {
                if(cache!=null)discardStale(cache,key->false);
                return;
            }
            var model=generator.model();
            if(cache==null||cache.model!=model) {
                if(cache!=null)discardStale(cache,key->false);
                cache=new Cache(EPOCH.get(),model);CACHES.put(level,cache);
            }
            drain(cache,tick);int discoveries=0;
            discardStale(cache,key->{
                for(var viewer:viewers)if(relevant(level,viewer,key))return true;
                return false;
            });
            for(int i=0;i<viewers.size()&&discoveries<DISCOVER_PER_SEND;i++) {
                var viewer=viewers.get(Math.floorMod(cache.nextPlayer++,viewers.size()));
                discoveries+=schedule(level,cache,viewer,DISCOVER_PER_SEND-discoveries,tick);
            }
            for(var viewer:viewers) {
                var sites=observe(level,cache,viewer.x,viewer.y,viewer.z,viewer.rain);
                ServerPlayNetworking.send(viewer.player,new State(level.dimension().identifier().toString(),tick,sites));
            }
        });
    }

    private static List<Site> observe(ServerLevel level,Cache cache,int px,int py,int pz,float rain) {
        var chunks=nearChunks(px>>4,pz>>4);
        var candidates=new ArrayList<CaveCeilingDrips.Source>();
        for(long key:chunks) {
            var held=cache.preparation.chunks.get(key);if(held!=null)candidates.addAll(held);
        }
        candidates.sort(Comparator.comparingDouble((CaveCeilingDrips.Source s)->distance2(s,px,py,pz))
            .thenComparingLong(CaveCeilingDrips.Source::rank));
        var out=new ArrayList<Site>();int inspected=0;
        for(var model:candidates) {
            if(out.size()>=MAX_SITES||inspected++>=INSPECT_CAP)break;
            if(distance2(model,px,py,pz)>REACH*REACH||level.getChunkSource().getChunkNow(model.x()>>4,model.z()>>4)==null)continue;
            var site=observe(level,model,rain);if(site!=null)out.add(site);
        }
        return List.copyOf(out);
    }

    /** No player sky test: a neighbouring column can have a completely different roof.
     *  Only inspect section counters in an already loaded chunk, never cache negative live evidence. */
    private static boolean relevant(ServerLevel level,Viewer viewer,long key) {
        int cx=(int)(key>>32),cz=(int)key;
        double dx=Math.max(0,Math.abs(viewer.x-((cx<<4)+8.0))-7.5);
        double dz=Math.max(0,Math.abs(viewer.z-((cz<<4)+8.0))-7.5);
        if(dx*dx+dz*dz>REACH*REACH)return false;
        var chunk=level.getChunkSource().getChunkNow(cx,cz);
        if(chunk==null)return false;
        var sections=chunk.getSections();
        return possible(viewer.y,viewer.rain,sy->{
            int i=chunk.getSectionIndexFromSectionY(sy);
            if(i<0||i>=sections.length)return false;
            var section=sections[i];
            return section==null||!section.hasOnlyAir()||section.hasFluid();
        });
    }

    /** All sources need an impact. In dry weather they also need a roof one block above the source.
     *  Round outwards to whole sections, including the one across each boundary. */
    static boolean possible(int y,float rain,IntPredicate occupied) {
        if(rain<=0&&!any(occupied,y-REACH+1,y+REACH+1))return false;
        return any(occupied,y-REACH-CaveCeilingDrips.MAX_DROP,y+REACH-CaveCeilingDrips.MIN_DROP);
    }

    private static boolean any(IntPredicate occupied,int lo,int hi) {
        for(int sy=lo>>4;sy<=(hi>>4);sy++)if(occupied.test(sy))return true;
        return false;
    }

    private record Discovery(Cache cache,long key) implements Runnable {
        @Override public void run() {
            if(EPOCH.get()!=cache.epoch)return;
            int cx=(int)(key>>32),cz=(int)key;
            List<CaveCeilingDrips.Source> made=null;RuntimeException problem=null;
            try {made=CaveDripSources.modeled(cache.model,cx<<4,cz<<4,MODELED_PER_CHUNK);}
            catch(RuntimeException failure){problem=failure;}
            if(EPOCH.get()==cache.epoch)cache.completed.add(new Prepared(cache.epoch,key,made,problem));
        }
    }

    /** Snapshot at most eight jobs. If the worker won the race, its completion still owns the pending key. */
    private static void discardStale(Cache cache,LongPredicate keep) {
        if(cache.preparation.pending.isEmpty())return;
        for(var task:PREPARER.getQueue().toArray())
            if(task instanceof Discovery job&&job.cache==cache&&!keep.test(job.key)&&PREPARER.remove(job))
                cache.preparation.cancel(job.key);
    }

    /** Offers at most {@code allowance} pure model jobs; no loaded level reference crosses onto the worker. */
    private static int schedule(ServerLevel level,Cache cache,Viewer viewer,int allowance,long tick) {
        int offered=0;
        for(long key:nearChunks(viewer.x>>4,viewer.z>>4)) {
            if(offered>=allowance)break;
            if(!cache.preparation.offer(key,tick))continue;
            if(!relevant(level,viewer,key)) {cache.preparation.cancel(key);continue;}
            try {
                PREPARER.execute(new Discovery(cache,key));
                offered++;
            } catch(RejectedExecutionException full) {cache.preparation.cancel(key);break;}
        }
        return offered;
    }
    /** Server thread: publishes completed immutable jobs into the bounded access-ordered cache. */
    private static void drain(Cache cache,long tick) {
        for(Prepared ready;(ready=cache.completed.poll())!=null;) {
            cache.preparation.cancel(ready.chunk);
            if(ready.epoch!=cache.epoch||ready.epoch!=EPOCH.get())continue;
            if(ready.failure==null)cache.preparation.complete(ready.chunk,ready.sources);
            else {
                cache.preparation.fail(ready.chunk,tick);
                if(!cache.warnedFailure) {
                    cache.warnedFailure=true;
                    RealisticWorldgen.LOGGER.warn("Cave drip source preparation failed at chunk {}, {}. "
                        +"Failed chunks get two delayed retries, then stay suppressed while cached.",
                        (int)(ready.chunk>>32),(int)ready.chunk,ready.failure);
                }
            }
        }
    }
    private static void cancelPending() {
        EPOCH.incrementAndGet();PREPARER.getQueue().clear();CACHES.clear();
    }

    private static Site observe(ServerLevel level,CaveCeilingDrips.Source model,float rain) {
        return observe(model,new LoadedColumn() {
            @Override public boolean loaded(int x,int z) {
                return level.getChunkSource().getChunkNow(x>>4,z>>4)!=null;
            }
            @Override public BlockState state(int x,int y,int z) {
                return level.getBlockState(new BlockPos(x,y,z));
            }
            @Override public boolean canSeeSky(int x,int y,int z) {
                return level.canSeeSky(new BlockPos(x,y,z));
            }
            @Override public boolean rainingAt(int x,int y,int z) {
                return level.isRainingAt(new BlockPos(x,y,z));
            }
            @Override public float rainStrength(){return rain;}
        });
    }

    /** Evaluates one immutable model source against a single coherent loaded-column observation. */
    static Site observe(CaveCeilingDrips.Source model,LoadedColumn loaded) {
        int x=model.x(),airY=model.airY(),z=model.z();
        if(!loaded.loaded(x,z))return null;
        var start=loaded.state(x,airY,z);
        boolean loadedAir=air(start),fluid=!start.getFluidState().isEmpty();
        boolean sky=loadedAir&&loaded.canSeeSky(x,airY,z);
        boolean raining=sky&&loaded.rainingAt(x,airY,z);
        float rain=Math.max(0,Math.min(1,loaded.rainStrength()));
        var roof=loaded.state(x,airY+1,z);
        boolean roofFluid=!roof.getFluidState().isEmpty();
        boolean roofSolid=fullSolid(roof);
        int impact=Integer.MIN_VALUE;boolean water=false;
        if(loadedAir&&!fluid)for(int drop=1;drop<=CaveCeilingDrips.MAX_DROP;drop++) {
            int y=airY-drop;var state=loaded.state(x,y,z);
            if(air(state))continue;
            if(water(state)) {
                if(openWater(state)) {impact=y;water=true;break;}
                if(fullSolid(state)) {impact=y;break;}
                break;
            }
            if(fullSolid(state)) {impact=y;break;}
            break;
        }
        int drop=impact==Integer.MIN_VALUE?0:airY-impact;
        double seep=model.modeledSeep();
        var decision=CaveCeilingDrips.decide(new CaveCeilingDrips.Observation(
            true,loadedAir,fluid,sky,raining,rain,model.roof()==CaveCeilingDrips.Roof.MODELED_ROOF,
            roofSolid,roofFluid,seep,model.frozen(),
            impact!=Integer.MIN_VALUE,drop));
        float strength=(float)decision.strength();
        return decision.accepted()&&strength>0?new Site(x,airY,z,impact,decision.kind(),strength,water):null;
    }

    /** Packet evidence expires by both server observation time and local receipt time. */
    public static boolean fresh(long now,long receivedTick,long observedTick) {
        long arrivalAge=now-receivedTick,observationAge=now-observedTick;
        return arrivalAge>=0&&arrivalAge<=FRESH_TICKS&&observationAge>=-5&&observationAge<=FRESH_TICKS;
    }

    private static List<Long> nearChunks(int centreX,int centreZ) {
        int radius=(REACH+15)>>4;var out=new ArrayList<Long>((radius*2+1)*(radius*2+1));
        for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++)out.add(pack(centreX+dx,centreZ+dz));
        out.sort(Comparator.comparingInt((Long k)->{int dx=(int)(k>>32)-centreX,dz=(int)(long)k-centreZ;return dx*dx+dz*dz;}));
        return out;
    }
    private static double distance2(CaveCeilingDrips.Source s,int x,int y,int z) {
        double dx=s.x()+.5-x,dy=s.airY()+.5-y,dz=s.z()+.5-z;return dx*dx+dy*dy+dz*dz;
    }
    static boolean air(BlockState state){return state.isAir()&&state.getFluidState().isEmpty();}
    static boolean water(BlockState state){return state.getFluidState().is(FluidTags.WATER);}
    static boolean openWater(BlockState state){return water(state)
        &&state.getCollisionShape(EmptyBlockGetter.INSTANCE,BlockPos.ZERO).isEmpty();}
    static boolean fullSolid(BlockState state){return state.getFluidState().isEmpty()
        &&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
    private static long pack(int x,int z){return (long)x<<32^(z&0xffffffffL);}
}
