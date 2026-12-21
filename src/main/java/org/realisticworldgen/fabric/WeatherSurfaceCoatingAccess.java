package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Exact-host, loaded-only access to synchronized natural face coatings. */
public final class WeatherSurfaceCoatingAccess {
    public static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"weather_surface_coating");
    public static AttachmentType<WeatherSurfaceCoatingData.State> TYPE;

    public static synchronized void register() {
        if(TYPE==null)TYPE=AttachmentRegistry.create(ID,builder->builder.persistent(WeatherSurfaceCoatingData.CODEC)
                // A full chunk can receive frost or glaze before its send future completes.
                // Fabric includes the current attachment with the initial chunk packet.
                .syncWith(WeatherSurfaceCoatingData.STREAM_CODEC,WeatherLoggedCoverAccess.SENT_CHUNK_ONLY));
    }

    /** Returns null for an unloaded chunk or as soon as the native host state changes. */
    public static WeatherSurfaceCoatingData.Entry get(BlockGetter level,BlockPos pos) {
        LevelChunk chunk=loadedChunk(level,pos);if(chunk==null)return null;
        var entry=state(chunk).get(pos.asLong());
        return entry!=null&&level.getBlockState(pos)==entry.host()?entry:null;
    }

    public static WeatherSurfaceCoatingData.State state(LevelChunk chunk) {
        AttachmentType<WeatherSurfaceCoatingData.State> type=TYPE;
        if(type==null||!((Object)chunk instanceof AttachmentTarget target))return WeatherSurfaceCoatingData.EMPTY;
        var state=target.getAttached(type);return state==null?WeatherSurfaceCoatingData.EMPTY:state;
    }

    public static List<WeatherSurfaceCoatingData.Entry> entries(LevelChunk chunk){return state(chunk).entries();}

    public static boolean put(ServerLevel level,BlockPos pos,WeatherSurfaceCoatingData.Entry entry) {
        LevelChunk chunk=loadedServerChunk(level,pos);if(chunk==null)return false;
        if(entry==null||entry.position()!=pos.asLong()||level.getBlockState(pos)!=entry.host())return false;
        try(var batch=maintenanceBatch(level,chunk)) {return batch.put(pos,entry)&&batch.commit();}
    }

    public static boolean remove(ServerLevel level,BlockPos pos) {
        LevelChunk chunk=loadedServerChunk(level,pos);if(chunk==null)return false;
        try(var batch=maintenanceBatch(level,chunk)) {return batch.remove(pos)&&batch.commit();}
    }

    /** A native palette edit invalidates every coating face at the position. */
    public static void hostChanged(LevelChunk chunk,BlockPos pos,net.minecraft.world.level.block.state.BlockState oldState,
                                   net.minecraft.world.level.block.state.BlockState newState) {
        if(oldState==null||oldState==newState)return;
        var current=state(chunk).get(pos.asLong());
        // Preserve a newly installed entry if a future caller deliberately writes it before publishing the host update.
        if(current==null||current.host()!=newState)remove(chunk,pos.asLong());
    }

    /** One immutable attachment publication for all changes made to one chunk in a lifecycle pass. */
    static MaintenanceBatch maintenanceBatch(ServerLevel level,LevelChunk chunk) {
        return new MaintenanceBatch(level,chunk,state(chunk));
    }

    static final class MaintenanceBatch implements AutoCloseable {
        private final ServerLevel level;private final LevelChunk chunk;private final WeatherSurfaceCoatingData.State original;
        private final Map<Long,WeatherSurfaceCoatingData.Entry> replacements=new HashMap<>();
        private final Set<Long> removals=new HashSet<>();private boolean finished;

        private MaintenanceBatch(ServerLevel level,LevelChunk chunk,WeatherSurfaceCoatingData.State original) {
            this.level=level;this.chunk=chunk;this.original=original;
        }
        WeatherSurfaceCoatingData.Entry get(BlockPos pos) {
            if(!owns(pos))return null;
            long key=pos.asLong();if(removals.contains(key))return null;
            var entry=replacements.getOrDefault(key,original.get(key));
            return entry!=null&&level.getBlockState(pos)==entry.host()?entry:null;
        }
        boolean put(BlockPos pos,WeatherSurfaceCoatingData.Entry entry) {
            if(finished||!owns(pos)||entry==null||entry.position()!=pos.asLong()||level.getBlockState(pos)!=entry.host())return false;
            var previous=get(pos);if(entry.equals(previous))return true;
            if(previous==null&&projectedSize()+1>WeatherSurfaceCoatingData.MAX_HOSTS_PER_CHUNK)return false;
            removals.remove(entry.position());replacements.put(entry.position(),entry);return true;
        }
        boolean remove(BlockPos pos) {
            if(finished||!owns(pos))return false;long key=pos.asLong();
            if(get(pos)==null&&original.get(key)==null)return false;
            replacements.remove(key);removals.add(key);return true;
        }
        boolean commit() {
            if(finished)return false;finished=true;if(replacements.isEmpty()&&removals.isEmpty())return true;
            synchronized(chunk) {
                if(state(chunk)!=original||TYPE==null||!((Object)chunk instanceof AttachmentTarget target))return false;
                var next=original.update(replacements,removals,nextRevision(original));
                target.setAttached(TYPE,next);chunk.markUnsaved();return true;
            }
        }
        private int projectedSize() {
            int result=original.size();
            for(long key:removals)if(original.get(key)!=null)result--;
            for(long key:replacements.keySet())if(original.get(key)==null)result++;
            return result;
        }
        private boolean owns(BlockPos pos){return (pos.getX()>>4)==chunk.getPos().x()&&(pos.getZ()>>4)==chunk.getPos().z();}
        @Override public void close(){/* Explicit commit is required; an abandoned batch publishes nothing. */}
    }

    private static boolean remove(LevelChunk chunk,long position) {
        AttachmentType<WeatherSurfaceCoatingData.State> type=TYPE;if(type==null)return false;
        synchronized(chunk) {
            var current=state(chunk);if(current.get(position)==null)return false;
            if(!((Object)chunk instanceof AttachmentTarget target))return false;
            target.setAttached(type,current.update(Map.of(),Set.of(position),nextRevision(current)));chunk.markUnsaved();return true;
        }
    }
    private static long nextRevision(WeatherSurfaceCoatingData.State state) {
        if(state.revision()==Long.MAX_VALUE)throw new IllegalStateException("surface-coating revision exhausted");
        return state.revision()+1;
    }
    private static LevelChunk loadedChunk(BlockGetter level,BlockPos pos) {
        if(level instanceof ServerLevel server)return server.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(level instanceof net.minecraft.world.level.Level world&&world.hasChunk(pos.getX()>>4,pos.getZ()>>4))
            return world.getChunk(pos.getX()>>4,pos.getZ()>>4);
        return null;
    }
    private static LevelChunk loadedServerChunk(ServerLevel level,BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
    }
    private WeatherSurfaceCoatingAccess(){}
}
