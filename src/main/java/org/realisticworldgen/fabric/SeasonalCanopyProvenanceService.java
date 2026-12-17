package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.world.level.ChunkPos;

import java.util.Map;
import java.util.WeakHashMap;

/** Persisted generated-leaf ownership: the loaded-chunk ledger and the player-edit barrier (the seasonal bare projection is gone). */
public final class SeasonalCanopyProvenanceService {
    private static final Map<net.minecraft.server.level.ServerLevel,Map<ChunkPos,SeasonalCanopyChunkProvenance.State>> LOADED=new WeakHashMap<>();
    private SeasonalCanopyProvenanceService() {}

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->{
            if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            var state=chunk.getAttached(SeasonalCanopyAttachment.TYPE);
            if(state!=null&&validForChunk(state,chunk.getPos(),generator.model().fingerprint()))
                LOADED.computeIfAbsent(level,ignored->new java.util.HashMap<>()).put(chunk.getPos(),state);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->{
            var loaded=LOADED.get(level);if(loaded!=null) {
                loaded.remove(chunk.getPos());
                if(loaded.isEmpty()){LOADED.remove(level);}
            }
        });
        ServerLevelEvents.UNLOAD.register((server,level)->{LOADED.remove(level);});
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{LOADED.clear();});
    }

    static boolean validForChunk(SeasonalCanopyChunkProvenance.State state,ChunkPos chunk,long modelFingerprint) {
        if(state==null||chunk==null||state.modelFingerprint()!=modelFingerprint)return false;
        for(var leaf:state.leaves()) {
            var pos=net.minecraft.core.BlockPos.of(leaf.position());
            if((pos.getX()>>4)!=chunk.x()||(pos.getZ()>>4)!=chunk.z())return false;
        }
        return true;
    }

    /** Loaded-chunk-only player edit barrier, including byte-identical leaf replacement. */
    public static boolean stagePlayerEdit(net.minecraft.server.level.ServerLevel level,net.minecraft.core.BlockPos pos) {
        if(level==null||pos==null||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return false;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);if(chunk==null)return false;
        synchronized(chunk) {
            var state=chunk.getAttached(SeasonalCanopyAttachment.TYPE);
            if(!validForChunk(state,chunk.getPos(),generator.model().fingerprint()))return false;
            var next=SeasonalCanopyChunkProvenance.playerEdit(state,pos.asLong());if(next==state)return false;
            chunk.setAttached(SeasonalCanopyAttachment.TYPE,next);
            LOADED.computeIfAbsent(level,ignored->new java.util.HashMap<>()).put(chunk.getPos(),next);return true;
        }
    }
}
