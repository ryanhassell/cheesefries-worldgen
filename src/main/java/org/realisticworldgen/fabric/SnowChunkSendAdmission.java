package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

/** Fair, bounded per-tick admission for the level-global snow send budget. */
final class SnowChunkSendAdmission {
    /** Native PlayerChunkSender keeps Object identity equality; weak keys therefore express sender identity without retention. */
    private static final class Sender {
        final long id;long lastSeen;int rank,preflightUsed,projectionUsed;
        Sender(long id,long lastSeen){this.id=id;this.lastSeen=lastSeen;}
    }
    private final WeakHashMap<Object,Sender> senders=new WeakHashMap<>();
    /** Values carry no key/back-reference, so this one-tick roster cannot retain a disconnected sender. */
    private List<Sender> roster=List.of();
    private long nextId,tick=Long.MIN_VALUE;private int preflightTotal,projectionTotal,rosterBuilds;

    boolean claimPreflight(Object sender,long now,int capacity) {
        Sender state=observe(sender,now);if(preflightTotal>=capacity||state.preflightUsed>=quota(state,capacity))return false;
        state.preflightUsed++;preflightTotal++;return true;
    }
    boolean claimProjection(Object sender,long now,int capacity) {
        Sender state=observe(sender,now);if(projectionTotal>=capacity||state.projectionUsed>=quota(state,capacity))return false;
        state.projectionUsed++;projectionTotal++;return true;
    }
    void releaseProjection(Object sender,long now) {
        Sender state=observe(sender,now);
        if(state.projectionUsed<1||projectionTotal<1)throw new IllegalStateException("no snow projection admission to release");
        state.projectionUsed--;projectionTotal--;
    }
    int rosterBuilds(){return rosterBuilds;}

    /** New senders join the following stable split when this tick's earlier caller has already spent the cap. */
    private Sender observe(Object key,long now) {
        if(key==null)throw new IllegalArgumentException("missing snow chunk sender identity");
        startTick(now);var state=senders.get(key);
        if(state!=null){state.lastSeen=now;return state;}
        state=new Sender(nextId++,now);senders.put(key,state);
        var next=new ArrayList<>(roster);next.add(state);roster=List.copyOf(next);rank(false);rosterBuilds++;
        return state;
    }
    private void startTick(long now) {
        if(tick==now)return;
        tick=now;preflightTotal=0;projectionTotal=0;
        senders.entrySet().removeIf(entry->entry.getValue().lastSeen<now-1);
        var active=new ArrayList<>(senders.values());active.sort(Comparator.comparingLong(sender->sender.id));
        roster=List.copyOf(active);rank(true);rosterBuilds++;
    }
    private void rank(boolean resetUsage) {
        for(int i=0;i<roster.size();i++) {
            var sender=roster.get(i);sender.rank=i;
            if(resetUsage){sender.preflightUsed=0;sender.projectionUsed=0;}
        }
    }
    private int quota(Sender sender,int capacity) {
        int count=roster.size();if(count==0||capacity<1)throw new IllegalArgumentException("invalid snow send capacity");
        int rotated=Math.floorMod(sender.rank-(int)Math.floorMod(tick,count),count);
        if(count>capacity)return rotated<capacity?1:0;
        return capacity/count+(rotated<capacity%count?1:0);
    }
}
