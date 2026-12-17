package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.SnowRunoffBridge;
import org.realisticworldgen.planet.SurfaceRiverEffectIntent;
import org.realisticworldgen.planet.SurfaceRiverStage;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dormant absolute flood-stage projection derived from one authoritative schema-6 route checkpoint.
 *
 * <p>The retained route intent and post-route snapshot are the durable input. Canonical stage evidence is supplied by
 * the caller and included in the projection identity. This class never surveys chunks, edits blocks, or records a
 * publication acknowledgement.</p>
 */
final class SurfaceRiverFloodProjectionIntent {
    static final int MAX_PROJECTED_CELLS=262_144;
    record View(SurfaceRiverEffectIntent.Authority authority,long routeIntentIdentity,long throughTick,
                long riverFingerprint,Map<Long,SurfaceRiverStage.Snapshot> stages,long identity) {
        View {
            if(authority==null||routeIntentIdentity==0||throughTick<0||riverFingerprint==0||stages==null||stages.isEmpty()
                    ||identity==0)
                throw new IllegalArgumentException("invalid surface-river flood projection");
            stages=Collections.unmodifiableMap(new LinkedHashMap<>(stages));
        }
    }
    record Capture(SurfaceRiverFlowSavedData owner,SurfaceRiverEffectIntent.Intent routeIntent,
                   org.realisticworldgen.planet.RiverVolumeRouter.Snapshot riverSnapshot,View view) {
        Capture {
            if(owner==null||routeIntent==null||riverSnapshot==null||view==null)
                throw new IllegalArgumentException("invalid surface-river flood capture");
        }
    }

    private SurfaceRiverFloodProjectionIntent() {}

    static Capture capture(SurfaceRiverFlowSavedData owner,Map<Long,SurfaceRiverStage.Evidence> evidence) {
        if(owner==null||evidence==null||evidence.isEmpty())
            throw new IllegalArgumentException("missing surface-river flood authority");
        var intent=owner.riverEffectIntent().orElseThrow(
                ()->new IllegalArgumentException("surface-river flood projection requires a retained route intent"));
        var snapshot=owner.snapshot();
        if(intent.authority().graphFingerprint()!=owner.graphFingerprint()||intent.toTick()!=snapshot.tick()
                ||intent.toRiverFingerprint()!=SnowRunoffBridge.riverStateFingerprint(owner.graphFingerprint(),snapshot)
                ||!evidence.keySet().equals(snapshot.storage().keySet()))
            throw new IllegalArgumentException("surface-river flood evidence differs from retained route checkpoint");
        var stages=new LinkedHashMap<Long,SurfaceRiverStage.Snapshot>();int projectedCells=0;
        for(var entry:evidence.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            if(entry.getValue()==null||entry.getKey()!=entry.getValue().reach()
                    ||entry.getValue().geometryFingerprint()==0)
                throw new IllegalArgumentException("invalid surface-river flood geometry authority");
            var stage=SurfaceRiverStage.of(entry.getValue(),snapshot.storage().get(entry.getKey()));
            projectedCells+=stage.sourceCells().size();
            if(projectedCells>MAX_PROJECTED_CELLS)
                throw new IllegalArgumentException("surface-river flood projection exceeds cell bound");
            stages.put(entry.getKey(),stage);
        }
        long identity=fingerprint(intent,stages);
        var view=new View(intent.authority(),intent.identity(),intent.toTick(),intent.toRiverFingerprint(),stages,identity);
        return new Capture(owner,intent,snapshot,view);
    }

    /** Constant-time same-owner barrier before a caller may inspect the immutable absolute replacement view. */
    static View accept(Capture capture,SurfaceRiverFlowSavedData current) {
        if(capture==null||current==null||capture.owner()!=current
                ||current.riverEffectIntent().orElse(null)!=capture.routeIntent()
                ||current.snapshot()!=capture.riverSnapshot())
            throw new IllegalArgumentException("stale surface-river flood projection");
        return capture.view();
    }

    private static long fingerprint(SurfaceRiverEffectIntent.Intent intent,
                                    Map<Long,SurfaceRiverStage.Snapshot> stages) {
        long hash=0xcbf29ce484222325L;hash=mix(hash,intent.identity());
        hash=mix(hash,intent.toTick());hash=mix(hash,intent.toRiverFingerprint());
        for(var entry:stages.entrySet()) {
            var stage=entry.getValue();hash=mix(hash,entry.getKey());hash=mix(hash,stage.geometryFingerprint());
            hash=mix(hash,Double.doubleToLongBits(stage.routedVolume()));hash=mix(hash,stage.surfaceY());
            hash=mix(hash,stage.fullLayers());
            for(var cell:stage.sourceCells()) {
                hash=mix(hash,cell.x());hash=mix(hash,cell.y());hash=mix(hash,cell.z());
            }
        }
        return hash==0?1:hash;
    }

    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
}
