package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Loaded-only chunk inventory for snow projection. Lifecycle events populate it; no query here can generate a chunk. */
final class LoadedSnowChunks {
    private static final Map<ServerLevel,Set<Long>> LOADED=new WeakHashMap<>();
    private record Snapshot(long gameTick,List<Long> chunks) {}
    private static final Map<ServerLevel,Snapshot> ACTIVE=new WeakHashMap<>();
    private LoadedSnowChunks() {}

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            LOADED.computeIfAbsent(level,ignored->new HashSet<>()).add(chunk.getPos().pack());ACTIVE.remove(level);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            var loaded=LOADED.get(level);if(loaded!=null)loaded.remove(chunk.getPos().pack());ACTIVE.remove(level);
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{LOADED.remove(level);ACTIVE.remove(level);});
    }

    static List<Long> activeView(ServerLevel level) {
        var cached=ACTIVE.get(level);if(cached!=null&&cached.gameTick()==level.getGameTime())return cached.chunks();
        var loaded=LOADED.get(level);if(loaded==null||loaded.isEmpty()||level.players().isEmpty())return List.of();
        int view=Math.max(0,level.getServer().getPlayerList().getViewDistance());
        var players=level.players().stream().map(player->player.chunkPosition()).toList();
        var active=new ArrayList<Long>();
        for(long key:loaded) {
            int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);
            for(var player:players)if(withinView(cx,cz,player.x(),player.z(),view)) {active.add(key);break;}
        }
        active.sort(Comparator.naturalOrder());var result=List.copyOf(active);
        ACTIVE.put(level,new Snapshot(level.getGameTime(),result));return result;
    }

    static boolean withinView(int cx,int cz,int playerChunkX,int playerChunkZ,int viewDistance) {
        return viewDistance>=0&&Math.abs((long)cx-playerChunkX)<=viewDistance
                &&Math.abs((long)cz-playerChunkZ)<=viewDistance;
    }
}
