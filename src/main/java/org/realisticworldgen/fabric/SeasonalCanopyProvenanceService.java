package org.realisticworldgen.fabric;

import net.minecraft.world.level.ChunkPos;

/** Generated-leaf ownership lives on the chunk. Validate the attachment only when retiring a leaf. */
public final class SeasonalCanopyProvenanceService {
    private SeasonalCanopyProvenanceService() {}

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
            // Placement, breaks and buckets include ordinary non-leaf edits. A miss on
            // the sorted ledger needs neither a model lookup nor a full ownership scan.
            if(!SeasonalCanopyChunkProvenance.owned(state,pos.asLong())
                    ||!validForChunk(state,chunk.getPos(),generator.model().fingerprint()))return false;
            var next=SeasonalCanopyChunkProvenance.playerEdit(state,pos.asLong());if(next==state)return false;
            chunk.setAttached(SeasonalCanopyAttachment.TYPE,next);
            return true;
        }
    }
}
