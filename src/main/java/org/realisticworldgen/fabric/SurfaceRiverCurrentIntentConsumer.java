package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.SurfaceRiverEffectIntent;

import java.util.Map;

/**
 * Dormant pure consumer for assignment-only river-current effects.
 *
 * <p>The returned view can replace the server's entire current-scale map and use {@link View#packetRevision()} as the
 * packet cache revision. Both values are deterministic from the retained persisted intent, so applying them again after
 * restart is harmless. This is not a disk-save acknowledgement and must not be used for additive or world/block effects.</p>
 */
final class SurfaceRiverCurrentIntentConsumer {
    enum Decision {APPLY,ALREADY_APPLIED}

    record View(SurfaceRiverEffectIntent.Authority authority,long throughTick,long riverFingerprint,
                long intentIdentity,long packetRevision,Map<Long,Double> currentScale) {
        View {
            if(authority==null||throughTick<authority.dayStart()||throughTick>authority.dayEnd()
                    ||riverFingerprint==0||intentIdentity==0||packetRevision!=intentIdentity
                    ||currentScale==null||currentScale.isEmpty())
                throw new IllegalArgumentException("invalid river current intent view");
            currentScale=Map.copyOf(currentScale);
        }
    }

    record Result(Decision decision,View view) {
        Result {
            if(decision==null||view==null)throw new IllegalArgumentException("invalid river current consume result");
        }
    }

    private SurfaceRiverCurrentIntentConsumer() {}

    /** Accepts an exact duplicate, a contiguous next assignment, or a retained intent when rebuilding transient state. */
    static Result consume(View current,SurfaceRiverEffectIntent.Intent intent) {
        if(intent==null)throw new IllegalArgumentException("missing river current intent");
        var next=view(intent);
        if(current==null)return new Result(Decision.APPLY,next);
        if(current.intentIdentity()==intent.identity()) {
            if(!current.equals(next))throw new IllegalArgumentException("conflicting river current intent identity");
            return new Result(Decision.ALREADY_APPLIED,current);
        }
        if(!current.authority().equals(intent.authority())||current.throughTick()!=intent.fromTick()
                ||current.riverFingerprint()!=intent.fromRiverFingerprint())
            throw new IllegalArgumentException("river current intent gap, reorder, or changed authority");
        return new Result(Decision.APPLY,next);
    }

    private static View view(SurfaceRiverEffectIntent.Intent intent) {
        return new View(intent.authority(),intent.toTick(),intent.toRiverFingerprint(),intent.identity(),
                intent.identity(),intent.currentScale());
    }
}
