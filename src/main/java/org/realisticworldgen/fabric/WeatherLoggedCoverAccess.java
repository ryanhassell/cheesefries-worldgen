package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Predicate;

/** Loaded-only access to persistent, tracked-client weather cover attached to a chunk. */
public final class WeatherLoggedCoverAccess {
    public static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"weather_logged_cover");
    /** Assigned during mod initialization; kept public for the standalone persistent-attachment proof. */
    public static AttachmentType<WeatherLoggedCoverData.State> TYPE;

    public static synchronized void register() {
        if(TYPE==null)TYPE=AttachmentRegistry.create(ID,builder->builder.persistent(WeatherLoggedCoverData.CODEC)
                .syncWith(WeatherLoggedCoverData.STREAM_CODEC,SENT_CHUNK_ONLY));
    }

    /**
     * Incremental changes go only to players whose client already holds the chunk. Vanilla's "tracking" list (Fabric's
     * target list) includes a player from the moment the chunk is inside their view and not in their pending set, but a
     * chunk becomes pending only when its {@code ChunkHolder.sendSync} future completes (all neighbours loaded), which
     * can be many ticks after the chunk is already full and visible to {@code getChunkNow}. A change made in that window
     * reached a client without the chunk ("Received attachment change for unknown target"). Nothing is lost by skipping
     * those players: Fabric's {@code PlayerChunkSenderMixin} computes the initial attachment snapshot from the current state
     * when the chunk packet is actually sent, and this predicate is true by then.
     */
    static final AttachmentSyncPredicate SENT_CHUNK_ONLY=(target,player)->
            sentToClients(target,WeatherLoggedCoverAccess::chunkReadyToSend);

    /** True when the server has marked this chunk as sendable (and so as sent or pending-then-sent) to its viewers. */
    static boolean sentToClients(Object target,java.util.function.Function<Object,Object> readyChunkOf) {
        if(target==null)return false;
        Object ready=readyChunkOf.apply(target);
        return ready==target;
    }

    private static Object chunkReadyToSend(Object target) {
        if(!(target instanceof LevelChunk chunk)||!(chunk.getLevel() instanceof ServerLevel level))return null;
        return level.getChunkSource().chunkMap.getChunkToSend(chunk.getPos().pack());
    }

    /** Returns only an entry whose exact native host still occupies the position. */
    public static WeatherLoggedCoverData.Entry get(BlockGetter level,BlockPos pos) {
        LevelChunk chunk=loadedChunk(level,pos);if(chunk==null)return null;
        var entry=state(chunk).get(pos.asLong());
        return entry!=null&&level.getBlockState(pos)==entry.host()?entry:null;
    }

    public static WeatherLoggedCoverData.State state(LevelChunk chunk) {
        AttachmentType<WeatherLoggedCoverData.State> type=TYPE;
        if(type==null)return WeatherLoggedCoverData.EMPTY;
        if(!((Object)chunk instanceof AttachmentTarget target))return WeatherLoggedCoverData.EMPTY;
        var state=target.getAttached(type);return state==null?WeatherLoggedCoverData.EMPTY:state;
    }

    public static List<WeatherLoggedCoverData.Entry> entries(LevelChunk chunk){return state(chunk).entries();}

    /** Captures the exact live host only when the requested cover fits its exposed same-cell cavity. */
    public static WeatherLoggedCoverData.Entry capture(ServerLevel level,BlockPos pos,
            WeatherLoggedCoverData.Kind kind,int layers,boolean natural,WeatherLoggedCoverData.Timing timing) {
        if(!level.hasChunkAt(pos))return null;BlockState host=level.getBlockState(pos);
        if(layers>WeatherLoggedCoverGeometry.capacityLayers(level,pos,host,kind))return null;
        return new WeatherLoggedCoverData.Entry(pos.asLong(),host,kind,layers,natural,timing);
    }

    public static boolean put(ServerLevel level,BlockPos pos,WeatherLoggedCoverData.Kind kind,int layers,
                              boolean natural,WeatherLoggedCoverData.Timing timing,BlockState expectedHost) {
        if(!level.hasChunkAt(pos)||level.getBlockState(pos)!=expectedHost
                ||layers>WeatherLoggedCoverGeometry.capacityLayers(level,pos,expectedHost,kind))return false;
        return put(level,pos,new WeatherLoggedCoverData.Entry(pos.asLong(),expectedHost,kind,layers,natural,timing));
    }

    // A growing sheet can merge with the slab underneath. Once feet are inside that merged
    // shape, vanilla's downward collision can miss the old floor. Retry growth after it clears.
    static boolean growthAllowed(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry previous,
                                 WeatherLoggedCoverData.Entry next,Predicate<VoxelShape> clear) {
        if(!next.natural())return true; // Item placement checks its own added volume.
        boolean sameHost=previous!=null&&previous.host()==next.host();
        if(sameHost&&previous.kind()==next.kind()&&previous.layers()>=next.layers())return true;
        if(next.kind()!=WeatherLoggedCoverData.Kind.ICE
                &&!(next.kind()==WeatherLoggedCoverData.Kind.SNOW&&next.layers()>1))return true;
        // Most cells are unoccupied. Only resolve the exact clipped shapes in occupied cells.
        if(clear.test(Shapes.block().move(pos)))return true;
        var context=CollisionContext.empty();
        var added=WeatherLoggedCoverGeometry.collisionShape(level,pos,next,context);
        if(sameHost) {
            var old=WeatherLoggedCoverGeometry.collisionShape(level,pos,previous,context);
            added=Shapes.joinUnoptimized(added,old,BooleanOp.ONLY_FIRST);
        }
        return added.isEmpty()||clear.test(added.move(pos));
    }

    /** Absolute/idempotent update. Natural weather never adopts or overwrites a player-owned cover entry. */
    public static boolean put(ServerLevel level,BlockPos pos,WeatherLoggedCoverData.Entry entry) {
        AttachmentType<WeatherLoggedCoverData.State> type=TYPE;
        if(type==null||entry==null||entry.position()!=pos.asLong()||!level.hasChunkAt(pos)||level.getBlockState(pos)!=entry.host()
                ||entry.layers()>WeatherLoggedCoverGeometry.capacityLayers(level,pos,entry))return false;
        LevelChunk chunk=loadedServerChunk(level,pos);if(chunk==null)return false;
        boolean geometryChanged;
        synchronized(chunk) {
            var current=state(chunk);var previous=current.get(entry.position());
            if(previous!=null&&!previous.natural()&&entry.natural()&&!previous.equals(entry))return false;
            if(entry.equals(previous))return true;
            if(!growthAllowed(level,pos,previous,entry,shape->level.isUnobstructed(null,shape)))return false;
            if(previous==null&&current.entries().size()>=WeatherLoggedCoverData.MAX_PER_CHUNK)return false;
            geometryChanged=previous==null||previous.host()!=entry.host()||previous.kind()!=entry.kind()
                    ||previous.layers()!=entry.layers();
            var next=new ArrayList<>(current.entries());next.removeIf(value->value.position()==entry.position());next.add(entry);
            if(!((Object)chunk instanceof AttachmentTarget target))return false;
            target.setAttached(type,new WeatherLoggedCoverData.State(WeatherLoggedCoverData.SCHEMA,nextRevision(current),next));
            chunk.markUnsaved();
        }
        if(geometryChanged)entry.host().updateNeighbourShapes(level,pos,net.minecraft.world.level.block.Block.UPDATE_ALL);
        return true;
    }

    /** Unconditional loaded cleanup, including an entry whose host was already edited. */
    public static boolean remove(ServerLevel level,BlockPos pos) {
        LevelChunk chunk=loadedServerChunk(level,pos);if(chunk==null)return false;
        var entry=state(chunk).get(pos.asLong());if(entry==null||!remove(chunk,pos.asLong()))return false;
        entry.host().updateNeighbourShapes(level,pos,net.minecraft.world.level.block.Block.UPDATE_ALL);return true;
    }

    public static boolean remove(ServerLevel level,BlockPos pos,WeatherLoggedCoverData.Kind kind,BlockState expectedHost) {
        LevelChunk chunk=loadedServerChunk(level,pos);if(chunk==null)return false;var entry=state(chunk).get(pos.asLong());
        if(entry==null||entry.kind()!=kind||entry.host()!=expectedHost||!remove(chunk,pos.asLong()))return false;
        entry.host().updateNeighbourShapes(level,pos,net.minecraft.world.level.block.Block.UPDATE_ALL);return true;
    }

    /** Called after a successful native palette mutation; any cover at that position loses ownership. */
    public static void hostChanged(LevelChunk chunk,BlockPos pos,BlockState oldState,BlockState newState) {
        if(oldState==null||oldState==newState)return;
        // A client can receive the synchronized new entry before its matching block update.
        // Keep that entry; an authoritative server edit never installs a new-host entry before this hook.
        var current=state(chunk).get(pos.asLong());
        if(current==null||current.host()!=newState)remove(chunk,pos.asLong());
    }

    public static boolean supportsAbove(BlockGetter level,BlockPos pos) {
        var entry=get(level,pos);return entry!=null&&WeatherLoggedCoverGeometry.supportsAbove(level,pos,entry);
    }

    /** One guarded attachment snapshot for a bounded lifecycle pass; commit publishes and synchronizes at most once. */
    static MaintenanceBatch maintenanceBatch(ServerLevel level,LevelChunk chunk) {
        return new MaintenanceBatch(level,chunk,state(chunk));
    }

    static final class MaintenanceBatch {
        private final ServerLevel level;private final LevelChunk chunk;private final WeatherLoggedCoverData.State original;
        private final LinkedHashMap<Long,WeatherLoggedCoverData.Entry> entries=new LinkedHashMap<>();
        private boolean dirty;
        private MaintenanceBatch(ServerLevel level,LevelChunk chunk,WeatherLoggedCoverData.State original) {
            this.level=level;this.chunk=chunk;this.original=original;
            original.entries().forEach(entry->entries.put(entry.position(),entry));
        }
        WeatherLoggedCoverData.Entry get(BlockPos pos) {
            var entry=entries.get(pos.asLong());return entry!=null&&level.getBlockState(pos)==entry.host()?entry:null;
        }
        boolean put(BlockPos pos,WeatherLoggedCoverData.Entry entry) {
            if(entry==null||entry.position()!=pos.asLong()||level.getBlockState(pos)!=entry.host()
                    ||entry.layers()>WeatherLoggedCoverGeometry.capacityLayers(level,pos,entry))return false;
            var previous=entries.get(entry.position());
            if(previous!=null&&!previous.natural()&&entry.natural()&&!previous.equals(entry))return false;
            if(entry.equals(previous))return true;
            if(!growthAllowed(level,pos,previous,entry,shape->level.isUnobstructed(null,shape)))return false;
            if(previous==null&&entries.size()>=WeatherLoggedCoverData.MAX_PER_CHUNK)return false;
            entries.put(entry.position(),entry);dirty=true;return true;
        }
        boolean remove(BlockPos pos) {if(entries.remove(pos.asLong())==null)return false;dirty=true;return true;}
        boolean remove(BlockPos pos,WeatherLoggedCoverData.Kind kind,BlockState host) {
            var entry=entries.get(pos.asLong());return entry!=null&&entry.kind()==kind&&entry.host()==host&&remove(pos);
        }
        boolean commit() {
            if(!dirty)return true;
            WeatherLoggedCoverData.State next;List<GeometryChange> geometryChanges;
            synchronized(chunk) {
                // All callers run on the level thread. The revision guard also prevents a future asynchronous caller
                // from replacing an intervening player/item update with this older snapshot.
                if(state(chunk)!=original)return false;
                AttachmentType<WeatherLoggedCoverData.State> type=TYPE;
                if(type==null||!((Object)chunk instanceof AttachmentTarget target))return false;
                next=new WeatherLoggedCoverData.State(WeatherLoggedCoverData.SCHEMA,nextRevision(original),
                        List.copyOf(entries.values()));
                geometryChanges=geometryChanges(original,next.entries());
                target.setAttached(type,next);chunk.markUnsaved();
            }
            for(var change:geometryChanges) {
                BlockPos pos=BlockPos.of(change.position());BlockState live=level.getBlockState(pos);
                if(live==change.expectedHost())live.updateNeighbourShapes(level,pos,
                        net.minecraft.world.level.block.Block.UPDATE_ALL);
            }
            return true;
        }
    }

    record GeometryChange(long position,BlockState expectedHost) {}

    /** Kind/depth/add/remove changes affect collision and support; timing and provenance alone do not. */
    static List<GeometryChange> geometryChanges(WeatherLoggedCoverData.State before,
                                                Collection<WeatherLoggedCoverData.Entry> afterEntries) {
        var beforeByPosition=new LinkedHashMap<Long,WeatherLoggedCoverData.Entry>();
        before.entries().forEach(entry->beforeByPosition.put(entry.position(),entry));
        var afterByPosition=new LinkedHashMap<Long,WeatherLoggedCoverData.Entry>();
        afterEntries.forEach(entry->afterByPosition.put(entry.position(),entry));
        var positions=new HashSet<Long>(beforeByPosition.keySet());positions.addAll(afterByPosition.keySet());
        return positions.stream().sorted().map(position->{
            var old=beforeByPosition.get(position);var next=afterByPosition.get(position);
            boolean same=old!=null&&next!=null&&old.host()==next.host()&&old.kind()==next.kind()
                    &&old.layers()==next.layers();
            return same?null:new GeometryChange(position,next==null?old.host():next.host());
        }).filter(java.util.Objects::nonNull).toList();
    }

    private static boolean remove(LevelChunk chunk,long position) {
        AttachmentType<WeatherLoggedCoverData.State> type=TYPE;if(type==null)return false;
        synchronized(chunk) {
            var current=state(chunk);if(current.get(position)==null)return false;
            var next=current.entries().stream().filter(entry->entry.position()!=position).toList();
            if(!((Object)chunk instanceof AttachmentTarget target))return false;
            target.setAttached(type,new WeatherLoggedCoverData.State(WeatherLoggedCoverData.SCHEMA,nextRevision(current),next));
            chunk.markUnsaved();return true;
        }
    }

    private static long nextRevision(WeatherLoggedCoverData.State state){return state.revision()==Long.MAX_VALUE?1:state.revision()+1;}

    private static LevelChunk loadedChunk(BlockGetter level,BlockPos pos) {
        if(level instanceof LevelChunk chunk)return chunk.getPos().x()==pos.getX()>>4&&chunk.getPos().z()==pos.getZ()>>4?chunk:null;
        if(level instanceof ServerLevel server)return loadedServerChunk(server,pos);
        if(level instanceof LevelReader reader&&reader.hasChunkAt(pos)) {
            var chunk=reader.getChunk(pos);return chunk instanceof LevelChunk loaded?loaded:null;
        }
        return null;
    }

    private static LevelChunk loadedServerChunk(ServerLevel level,BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
    }

    private WeatherLoggedCoverAccess() {}
}
