package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Comparator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Loaded-only chunk inventory for snow projection. Lifecycle events populate it; no query here can generate a chunk. */
final class LoadedSnowChunks {
    private static final Map<ServerLevel,Inventory> LOADED=new WeakHashMap<>();
    private LoadedSnowChunks() {}

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->
                LOADED.computeIfAbsent(level,ignored->new Inventory()).add(chunk.getPos().pack()));
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            var loaded=LOADED.get(level);if(loaded!=null)loaded.remove(chunk.getPos().pack());
        });
        ServerLevelEvents.UNLOAD.register((server,level)->LOADED.remove(level));
    }

    static List<Long> activeView(ServerLevel level) {
        var loaded=LOADED.get(level);
        if(loaded==null||level.players().isEmpty())return List.of();
        int view=Math.max(0,level.getServer().getPlayerList().getViewDistance());
        return loaded.snapshot(level.getGameTime(),view,level.players().stream().map(player->player.chunkPosition()).toList());
    }

    /** All consumers see one immutable list per tick. Changes after publication are
     *  visible next tick. Every access to a chunk still checks getChunkNow. */
    static final class Inventory {
        private final LongOpenHashSet loaded=new LongOpenHashSet();
        private long tick=Long.MIN_VALUE;
        private boolean dirty=true;
        private int view=-1;
        private List<ChunkPos> players=List.of();
        private List<Long> chunks=List.of();
        void add(long key){dirty|=loaded.add(key);}
        void remove(long key){dirty|=loaded.remove(key);}
        List<Long> snapshot(long now,int distance,List<ChunkPos> positions) {
            if(now==tick)return chunks;
            tick=now;
            if(!dirty&&view==distance&&players.equals(positions))return chunks;
            view=distance;players=List.copyOf(positions);dirty=false;
            var active=new ArrayList<Long>();
            for(var it=loaded.iterator();it.hasNext();) {
                long key=it.nextLong();
                int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);
                for(var player:players)if(withinView(cx,cz,player.x(),player.z(),view)) {active.add(key);break;}
            }
            active.sort(Comparator.naturalOrder());
            if(!chunks.equals(active))chunks=List.copyOf(active);
            return chunks;
        }
    }

    static boolean withinView(int cx,int cz,int playerChunkX,int playerChunkZ,int viewDistance) {
        return viewDistance>=0&&Math.abs((long)cx-playerChunkX)<=viewDistance
                &&Math.abs((long)cz-playerChunkZ)<=viewDistance;
    }
}
