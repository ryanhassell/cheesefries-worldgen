package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.FullFieldCanopyRunoffDay;
import org.realisticworldgen.planet.FullFieldCanopyRunoffSlice;
import org.realisticworldgen.planet.FullFieldCanopyWater;
import org.realisticworldgen.planet.HydrologySliceRecord;
import org.realisticworldgen.planet.RiverFlowState;
import org.realisticworldgen.planet.RiverVolumeRouter;
import org.realisticworldgen.planet.Year;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Pure rules of the river slice route (P3-5b): when a commit is due, how far it advances, how a dry or carried slice
 * is built, how reach scales and the published {@link RiverFlowState} follow a commit, and the client-visible revision
 * rule. It touches no level, clock or chunk; the service feeds it and owns the SavedData.
 *
 * <p>One routed slice of runoff is delivered exactly once, over its own span {@code [routeFrom, routeTo]} (a coarse
 * compacted slice over its own length), by constant per-tick reach rates, so each commit's local inflow adds up to the
 * slice's rate times its length and the router's own balance check closes every commit.
 */
final class SurfaceRiverSliceRoute {
    /** The CLIENT-visible revision changes at most once per 64 s: each bump drops the observed set and resends 121 chunks. */
    static final long REVISION_TICKS=RiverVolumeRouter.STEP_TICKS*64L;
    /** A commit waits for this many ticks of weather clock unless it can finish its span (ten steps, 10 s). */
    static final long COMMIT_TICKS=RiverVolumeRouter.STEP_TICKS*10L;
    /** At most this many fixed steps are committed together. */
    static final long MAX_COMMIT_TICKS=RiverVolumeRouter.STEP_TICKS*(long)SurfaceRiverFlowService.MAX_CATCH_UP_STEPS;
    /** A reach scale that moves more than this between two commits is a visible change in the current. */
    static final double VISIBLE_MOVE=0.25;

    private SurfaceRiverSliceRoute() {}

    /** The tick a commit advances to, or -1 while it is not yet due (or nothing can move). */
    static long target(long cursor,long routeTo,long now) {
        if(cursor<0||routeTo<=cursor)return -1;
        if(now-cursor<COMMIT_TICKS&&now<routeTo)return -1;
        long target=Math.min(Math.min(now,cursor+MAX_COMMIT_TICKS),routeTo);
        target-=Math.floorMod(target,(long)RiverVolumeRouter.STEP_TICKS);
        return target>cursor?target:-1;
    }

    /** Advances the router and refuses a commit whose volume budget does not close (the check the day path makes). */
    static RiverVolumeRouter.Result route(RiverVolumeRouter router,RiverVolumeRouter.Snapshot state,
                                          Map<Long,Double> ratesPerTick,long target) {
        var result=router.advance(state,target,ratesPerTick);
        double scale=Math.max(1,result.initialStorage()+result.localInflow()+result.exported());
        if(Math.abs(result.balanceError())>scale*1e-10)
            throw new IllegalStateException("surface-river volume budget did not close: "+result.balanceError());
        return result;
    }

    static Map<Long,Double> zeroRates(RiverVolumeRouter router) {
        var rates=new LinkedHashMap<Long,Double>();
        for(var reach:router.reaches())rates.put(reach.id(),0.0);
        return Map.copyOf(rates);
    }

    /** Actual mean outflow over the generated baseline, per reach; 0 when a reach has no baseline outflow (as before). */
    static Map<Long,Double> scales(RiverVolumeRouter router,Map<Long,Double> outflowPerTick) {
        var scales=new LinkedHashMap<Long,Double>();
        for(var reach:router.reaches()) {
            double baseline=reach.maxOutflowPerTick(),actual=outflowPerTick.get(reach.id());
            scales.put(reach.id(),baseline>0?Math.max(0,actual/baseline):0);
        }
        return scales;
    }

    /** Largest absolute scale difference of any reach present in both maps. */
    static double largestMove(Map<Long,Double> before,Map<Long,Double> after) {
        double move=0;
        if(before==null)return move;
        for(var entry:after.entrySet()) {
            Double old=before.get(entry.getKey());
            if(old!=null)move=Math.max(move,Math.abs(entry.getValue()-old));
        }
        return move;
    }

    record Revision(long value,long tick,boolean bumped) {}

    /** At most one bump per {@link #REVISION_TICKS}; the first commit of a level always carries revision 1. */
    static Revision nextRevision(boolean hasRevision,long current,long lastBumpTick,long tick) {
        if(!hasRevision||tick-lastBumpTick>=REVISION_TICKS)return new Revision(current+1,tick,true);
        return new Revision(current,lastBumpTick,false);
    }

    /**
     * Installs one commit (or one slice install) into the per-level maps and swaps in a new never-null
     * {@link RiverFlowState}. {@code scale} null keeps the scales and outflows already published (a slice install
     * moves no water).
     */
    static <K> RiverFlowState commit(Map<K,Map<Long,Double>> scales,Map<K,Long> revisions,Map<K,Long> revisionTicks,
                                     Map<K,RiverFlowState> states,K key,long graphFingerprint,long tick,
                                     Map<Long,Double> scale,Map<Long,Double> outflow) {
        if(scales==null||revisions==null||revisionTicks==null||states==null||key==null||tick<0)
            throw new IllegalArgumentException("missing river commit target");
        Map<Long,Double> nextScales=scale==null?scales.getOrDefault(key,Map.of()):Map.copyOf(scale);
        var previous=states.get(key);
        Map<Long,Double> nextOutflow=outflow!=null?outflow:previous==null?Map.of():previous.outflows();
        long lastBump=revisionTicks.getOrDefault(key,Long.MIN_VALUE/2);
        // A bump stamped on the weather clock by a routed level can lie ahead of the cursor of a level that has fallen
        // back to the catalog: the next legacy commit bumps at once rather than waiting for the cursor to catch up.
        if(lastBump>tick)lastBump=tick-REVISION_TICKS;
        var revision=nextRevision(revisions.containsKey(key),revisions.getOrDefault(key,0L),lastBump,tick);
        if(scale!=null)scales.put(key,nextScales);
        if(revision.bumped()){revisions.put(key,revision.value());revisionTicks.put(key,revision.tick());}
        var state=new RiverFlowState(revision.value(),tick,graphFingerprint,nextScales,nextOutflow);
        states.put(key,state);
        return state;
    }

    /**
     * The commit of a routed (LEDGER) level. The river commits in bursts here (a slice install, a catch-up, a tail), so
     * the 1,280-tick spacing is measured on the weather clock {@code now}, never on the commit cursor: a commit only
     * marks the published scales dirty and the bump fires once it is due, at the commit or at {@link #pollRevision}.
     * {@code scale} null (a slice install) moves no water and marks nothing.
     */
    static <K> RiverFlowState commitRouted(Map<K,Map<Long,Double>> scales,Map<K,Long> revisions,Map<K,Long> revisionTicks,
                                           Map<K,RiverFlowState> states,Set<K> dirty,K key,long graphFingerprint,
                                           long tick,long now,Map<Long,Double> scale,Map<Long,Double> outflow) {
        if(scales==null||revisions==null||revisionTicks==null||states==null||dirty==null||key==null||tick<0||now<0)
            throw new IllegalArgumentException("missing river commit target");
        Map<Long,Double> nextScales=scale==null?scales.getOrDefault(key,Map.of()):Map.copyOf(scale);
        var previous=states.get(key);
        Map<Long,Double> nextOutflow=outflow!=null?outflow:previous==null?Map.of():previous.outflows();
        if(scale!=null){scales.put(key,nextScales);dirty.add(key);}
        long revision=revisions.getOrDefault(key,0L);
        if(!revisions.containsKey(key)||dirty.contains(key)&&now-revisionTicks.getOrDefault(key,Long.MIN_VALUE/2)>=REVISION_TICKS) {
            revision++;revisions.put(key,revision);revisionTicks.put(key,now);dirty.remove(key);
        }
        var state=new RiverFlowState(revision,tick,graphFingerprint,nextScales,nextOutflow);
        states.put(key,state);
        return state;
    }

    /** Fires a due bump of a routed level on any server tick; returns the new state, or null when nothing was due. */
    static <K> RiverFlowState pollRevision(Map<K,Long> revisions,Map<K,Long> revisionTicks,Map<K,RiverFlowState> states,
                                           Set<K> dirty,K key,long now) {
        if(!pollPacketRevision(revisions,revisionTicks,states,dirty,key,now))return null;
        var state=states.get(key);
        var next=new RiverFlowState(revisions.get(key),state.weatherTick(),state.graphFingerprint(),state.scales(),state.outflows());
        states.put(key,next);
        return next;
    }

    /** Advance only the packet epoch. No reach maps are traversed, even on a due tick. */
    static <K> boolean pollPacketRevision(Map<K,Long> revisions,Map<K,Long> revisionTicks,Map<K,RiverFlowState> states,
                                          Set<K> dirty,K key,long now) {
        if(!dirty.contains(key)||states.get(key)==null||!revisions.containsKey(key))return false;
        Long last=revisionTicks.get(key);
        if(last!=null&&now-last<REVISION_TICKS)return false;
        revisions.put(key,revisions.get(key)+1);revisionTicks.put(key,now);dirty.remove(key);
        return true;
    }

    /** A canopy source carried across a boundary: the retained water is copied unchanged under the new identity. */
    static FullFieldCanopyWater.State carry(FullFieldCanopyRunoffDay.Authority authority,long at,
                                            FullFieldCanopyWater.State terminal,int cellCount) {
        String source=authority.checkpointSource();
        if(terminal==null)return new FullFieldCanopyWater.State(source,at,new double[cellCount]);
        if(terminal.endTick()==at&&terminal.sourceId().equals(source))return terminal;
        return new FullFieldCanopyWater.State(source,at,terminal.copyRetainedMm());
    }

    /**
     * The record of a span nobody rained on: a GAP, or a ledger slice the store no longer holds. The canopy water is
     * carried across unchanged and every rate is 0, so the span is credited dry and no water is invented.
     */
    static HydrologySliceRecord dry(FullFieldCanopyRunoffDay.Authority authority,long start,long ticks,
                                    FullFieldCanopyWater.State previous) {
        var terminal=new FullFieldCanopyWater.State(authority.checkpointSource(),start+ticks,previous.copyRetainedMm());
        var checkpoint=new FullFieldCanopyRunoffSlice.Checkpoint(authority,start,ticks,previous,terminal,
            new double[previous.cellCount()]);
        return new HydrologySliceRecord(start,start+ticks,checkpoint,null,null);
    }

    /** Length of the dry record that covers the start of a GAP segment: whole 1,200-tick slices, within one weather day. */
    static long gapSpan(long cursor,long segmentEnd) {
        long limit=Math.min(segmentEnd-cursor,Year.TICKS_A_DAY-Math.floorMod(cursor,Year.TICKS_A_DAY));
        return limit-Math.floorMod(limit,FullFieldCanopyWater.CURSOR_QUANTUM);
    }
}
