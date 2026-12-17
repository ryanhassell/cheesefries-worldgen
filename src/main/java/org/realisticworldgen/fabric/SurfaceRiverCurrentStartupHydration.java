package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.SurfaceRiverEffectIntent;

/** Dormant two-phase startup guard for rebuilding transient river-current state from a decoded retained intent. */
final class SurfaceRiverCurrentStartupHydration {
    record Capture(SurfaceRiverFlowSavedData owner,SurfaceRiverEffectIntent.Intent intent,
                   SurfaceRiverCurrentIntentConsumer.View view,long graphFingerprint,long snowSourceIdentity,
                   long packetRevision) {
        Capture {
            if(owner==null||intent==null||view==null||graphFingerprint==0||snowSourceIdentity==0
                    ||packetRevision==0||packetRevision!=intent.identity())
                throw new IllegalArgumentException("invalid river current startup capture");
        }
    }

    private SurfaceRiverCurrentStartupHydration() {}

    /** Captures no mutable map state and performs no publication. The expected revision is the retained intent identity. */
    static Capture capture(SurfaceRiverFlowSavedData decoded,long expectedGraphFingerprint,
                           long expectedSnowSourceIdentity,long expectedPacketRevision) {
        if(decoded==null||!decoded.persistedCodecOrigin()||decoded.graphFingerprint()!=expectedGraphFingerprint)
            throw new IllegalArgumentException("river current startup lacks decoded graph authority");
        var intent=decoded.riverEffectIntent().orElseThrow(
                ()->new IllegalArgumentException("decoded river checkpoint has no retained current intent"));
        if(intent.authority().snowSourceIdentity()!=expectedSnowSourceIdentity
                ||intent.identity()!=expectedPacketRevision||intent.toTick()!=decoded.snapshot().tick())
            throw new IllegalArgumentException("river current startup source or revision mismatch");
        var consumed=SurfaceRiverCurrentIntentConsumer.consume(null,intent);
        if(consumed.decision()!=SurfaceRiverCurrentIntentConsumer.Decision.APPLY)
            throw new IllegalArgumentException("retained current intent did not produce startup assignment");
        return new Capture(decoded,intent,consumed.view(),expectedGraphFingerprint,expectedSnowSourceIdentity,
                expectedPacketRevision);
    }

    /** Rechecks O(1) object/revision guards immediately before a future caller installs the returned assignment. */
    static SurfaceRiverCurrentIntentConsumer.View accept(Capture capture,SurfaceRiverFlowSavedData current) {
        if(capture==null||current==null||capture.owner()!=current||!current.persistedCodecOrigin()
                ||current.graphFingerprint()!=capture.graphFingerprint()
                ||current.snapshot().tick()!=capture.view().throughTick()
                ||current.riverEffectIntent().orElse(null)!=capture.intent()
                ||capture.intent().authority().snowSourceIdentity()!=capture.snowSourceIdentity()
                ||capture.view().packetRevision()!=capture.packetRevision())
            throw new IllegalArgumentException("stale river current startup capture");
        return capture.view();
    }
}
