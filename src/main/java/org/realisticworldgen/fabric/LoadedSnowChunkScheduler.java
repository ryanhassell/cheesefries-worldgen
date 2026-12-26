package org.realisticworldgen.fabric;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Fair deterministic scheduling over an already-loaded player view. Chunk rounds and each chunk's 256-column epochs
 * are independently shuffled, avoiding coherent scan lines while visiting every candidate in finite bounded work.
 * Live rounds reserve three quarters of selections for fresh columns and scatter one quarter across earlier columns,
 * so depth can vary before complete coverage without abandoning the loose bare-ground preference.
 */
final class LoadedSnowChunkScheduler {
    static final int COLUMNS_PER_CHUNK=256,TARGET_SWEEP_TICKS=200,MIN_WORK_PER_TICK=128,MAX_WORK_PER_TICK=1536;
    static final int CATCHUP_SLOTS=3,TOTAL_SLOTS=4,PREFERENCE_LOOKAHEAD=4,MAX_PREFERENCE_SKIPS=8,
            MAX_PREPARED_CATCHUP=8192,LIVE_FRESH_SLOTS=3,LIVE_TOTAL_SLOTS=4;
    record Column(long chunkKey,int localIndex,boolean catchup) {}
    @FunctionalInterface interface CandidateRanker {int rank(Column candidate);}
    private record Local(int index,int skips) {Local skipped(){return new Local(index,Math.min(MAX_PREFERENCE_SKIPS,skips+1));}}
    private static final class Cursor {
        int generated,consumed,liveTurns,emittedCount;long epoch;boolean catchup=true;
        final ArrayList<Local> pending=new ArrayList<>(PREFERENCE_LOOKAHEAD);
        final int[] emitted=new int[COLUMNS_PER_CHUNK];
        void resetEpoch(){generated=0;consumed=0;liveTurns=0;emittedCount=0;pending.clear();epoch++;}
    }

    private final Map<Long,Cursor> cursors=new HashMap<>();
    private final LinkedHashSet<Long> preparedCatchup=new LinkedHashSet<>();
    private ArrayDeque<Long> catchupCurrent=new ArrayDeque<>(),catchupNext=new ArrayDeque<>();
    private ArrayDeque<Long> liveCurrent=new ArrayDeque<>(),liveNext=new ArrayDeque<>();
    private long catchupRound,liveRound;

    /** Reconciles one complete loaded-view snapshot. Leaving and re-entering deliberately starts catch-up. */
    private List<Long> snapshot;

    /** Inventory snapshots are immutable. Other callers may pass mutable collections to sync. */
    void syncSnapshot(List<Long> keys) {
        if(snapshot==keys&&keys!=null)return;
        sync(keys);
        snapshot=keys;
    }

    void sync(Collection<Long> activeChunkKeys) {
        snapshot=null;
        if(activeChunkKeys==null)throw new IllegalArgumentException("missing loaded snow chunks");
        var desired=new TreeSet<Long>();
        for(Long key:activeChunkKeys)if(key==null||!desired.add(key))
            throw new IllegalArgumentException("invalid loaded snow chunk set");
        var removed=new HashSet<>(cursors.keySet());removed.removeAll(desired);
        for(long key:removed)cursors.remove(key);
        if(!removed.isEmpty())removeFromQueues(removed);
        for(long key:desired)if(!cursors.containsKey(key)) {
            var cursor=new Cursor();
            if(preparedCatchup.remove(key)){cursor.catchup=false;cursor.epoch=1;liveNext.addLast(key);}
            else catchupNext.addLast(key);
            cursors.put(key,cursor);
        }
    }

    int activeChunks(){return cursors.size();}
    boolean hasCatchup(){return cursors.values().stream().anyMatch(cursor->cursor.catchup);}

    boolean hasLiveSweep(long chunkKey) {
        var cursor=cursors.get(chunkKey);
        return cursor!=null&&!cursor.catchup;
    }

    /** Marks an exact pre-send 256-column projection complete so normal discovery does not repeat it. */
    void markCatchupComplete(long chunkKey) {
        var cursor=cursors.get(chunkKey);
        if(cursor==null) {
            if(preparedCatchup.size()>=MAX_PREPARED_CATCHUP)preparedCatchup.remove(preparedCatchup.getFirst());
            preparedCatchup.add(chunkKey);return;
        }
        if(!cursor.catchup)return;
        catchupCurrent.remove(chunkKey);catchupNext.remove(chunkKey);
        cursor.catchup=false;cursor.resetEpoch();liveNext.addLast(chunkKey);
    }

    /** Clears both enrolled and pre-enrollment state when the loaded chunk is actually unloaded. */
    void forget(long chunkKey) {
        snapshot=null;
        preparedCatchup.remove(chunkKey);cursors.remove(chunkKey);
        catchupCurrent.remove(chunkKey);catchupNext.remove(chunkKey);
        liveCurrent.remove(chunkKey);liveNext.remove(chunkKey);
    }

    List<Column> next(int budget){return next(budget,null);}

    /**
     * A ranker may loosely prefer bare/thin candidates inside a four-column lookahead. A candidate forced after eight
     * skips outranks all scores, so preference cannot starve snowier columns or exceed four probes per emitted column.
     */
    List<Column> next(int budget,CandidateRanker ranker) {
        if(budget<0||budget>MAX_WORK_PER_TICK)throw new IllegalArgumentException("invalid snow projection budget");
        if(budget==0||cursors.isEmpty())return List.of();
        var result=new ArrayList<Column>(budget);
        visit(budget,ranker,()->true,result::add);
        return List.copyOf(result);
    }

    /** Stop before consuming the next turn. Deferred positions keep their queue order. */
    void visit(int budget,CandidateRanker ranker,java.util.function.BooleanSupplier timeLeft,
               java.util.function.Consumer<Column> consumer) {
        if(budget<0||budget>MAX_WORK_PER_TICK)throw new IllegalArgumentException("invalid snow projection budget");
        for(int slot=0;slot<budget&&timeLeft.getAsBoolean();slot++) {
            boolean catchupAvailable=available(true),liveAvailable=available(false);
            boolean preferCatchup=catchupAvailable&&(!liveAvailable||slot%TOTAL_SLOTS<CATCHUP_SLOTS);
            Column column=poll(preferCatchup,ranker);
            if(column==null)column=poll(!preferCatchup,ranker);
            if(column==null)break;
            consumer.accept(column);
        }
    }

    private Column poll(boolean expectedCatchup,CandidateRanker ranker) {
        activate(expectedCatchup);
        var current=expectedCatchup?catchupCurrent:liveCurrent;
        var next=expectedCatchup?catchupNext:liveNext;
        while(!current.isEmpty()) {
            long key=current.removeFirst();var cursor=cursors.get(key);
            if(cursor==null||cursor.catchup!=expectedCatchup)continue;
            boolean revisit=!expectedCatchup&&cursor.emittedCount>0
                    &&cursor.liveTurns++%LIVE_TOTAL_SLOTS>=LIVE_FRESH_SLOTS;
            int local;
            if(revisit)local=revisitLocal(key,cursor);
            else {local=selectLocal(key,cursor,expectedCatchup,ranker);cursor.consumed++;
                cursor.emitted[cursor.emittedCount++]=local;}
            if(!revisit&&cursor.consumed==COLUMNS_PER_CHUNK) {
                if(cursor.generated!=COLUMNS_PER_CHUNK||!cursor.pending.isEmpty())
                    throw new IllegalStateException("snow column permutation incomplete");
                cursor.resetEpoch();
                if(expectedCatchup){cursor.catchup=false;liveNext.addLast(key);}
                else next.addLast(key);
            } else next.addLast(key);
            return new Column(key,local,expectedCatchup);
        }
        return null;
    }

    private static int revisitLocal(long key,Cursor cursor) {
        long mixed=mix64(key^Long.rotateLeft(cursor.epoch,17)^cursor.liveTurns*0x9e3779b97f4a7c15L);
        return cursor.emitted[(int)Long.remainderUnsigned(mixed,cursor.emittedCount)];
    }

    private int selectLocal(long key,Cursor cursor,boolean catchup,CandidateRanker ranker) {
        int wanted=ranker==null?1:PREFERENCE_LOOKAHEAD;
        while(cursor.pending.size()<wanted&&cursor.generated<COLUMNS_PER_CHUNK)
            cursor.pending.add(new Local(permutedLocalIndex(key,cursor.epoch,cursor.generated++),0));
        int selected=0,bestRank=Integer.MAX_VALUE,bestSkips=-1;
        if(ranker!=null)for(int index=0;index<cursor.pending.size();index++) {
            var candidate=cursor.pending.get(index);int rank=ranker.rank(new Column(key,candidate.index(),catchup));
            boolean forced=candidate.skips()>=MAX_PREFERENCE_SKIPS,selectedForced=bestSkips>=MAX_PREFERENCE_SKIPS;
            if(forced&&!selectedForced||forced==selectedForced&&(forced?candidate.skips()>bestSkips:rank<bestRank)) {
                selected=index;bestRank=rank;bestSkips=candidate.skips();
            }
        }
        int result=cursor.pending.remove(selected).index();
        if(ranker!=null)for(int index=0;index<cursor.pending.size();index++)cursor.pending.set(index,cursor.pending.get(index).skipped());
        return result;
    }

    private boolean available(boolean catchup) {
        return !(catchup?(catchupCurrent.isEmpty()&&catchupNext.isEmpty()):(liveCurrent.isEmpty()&&liveNext.isEmpty()));
    }

    private void activate(boolean catchup) {
        var current=catchup?catchupCurrent:liveCurrent;if(!current.isEmpty())return;
        var next=catchup?catchupNext:liveNext;if(next.isEmpty())return;
        long round=catchup?catchupRound++:liveRound++;
        var values=new ArrayList<>(next);next.clear();shuffle(values,round^(catchup?0x243f6a8885a308d3L:0x13198a2e03707344L));
        current.addAll(values);
    }

    private void removeFromQueues(Collection<Long> removed) {
        catchupCurrent.removeIf(removed::contains);catchupNext.removeIf(removed::contains);
        liveCurrent.removeIf(removed::contains);liveNext.removeIf(removed::contains);
    }

    private static void shuffle(ArrayList<Long> values,long seed) {
        long state=mix64(seed^values.size());
        for(int index=values.size()-1;index>0;index--) {
            state=mix64(state+0x9e3779b97f4a7c15L);int other=(int)Long.remainderUnsigned(state,index+1L);
            long swap=values.get(index);values.set(index,values.get(other));values.set(other,swap);
        }
    }

    static int budgetForChunks(int chunks) {
        if(chunks<0)throw new IllegalArgumentException("negative loaded chunk count");
        if(chunks==0)return 0;
        long sweep=(chunks*(long)COLUMNS_PER_CHUNK+TARGET_SWEEP_TICKS-1)/TARGET_SWEEP_TICKS;
        return (int)Math.clamp(sweep,MIN_WORK_PER_TICK,MAX_WORK_PER_TICK);
    }

    /** Shuffle catch-up columns individually. Live rounds shuffle small staggered patches
     *  so a partial sweep at snow onset or thaw does not leave a checkerboard. */
    static int permutedLocalIndex(long chunkKey,long epoch,int sequence) {
        if(epoch<0||sequence<0||sequence>=COLUMNS_PER_CHUNK)throw new IllegalArgumentException("invalid local snow sequence");
        long seed=mix64(chunkKey^Long.rotateLeft(epoch*0x9e3779b97f4a7c15L,21));
        // Epoch zero retains the exact catch-up order. Each later epoch permutes
        // 64 patches instead, with the low two sequence bits visiting all four sites.
        int bits=epoch==0?4:3,mask=(1<<bits)-1;
        int index=epoch==0?sequence:sequence>>>2;
        int left=index>>>bits,right=index&mask;
        for(int round=0;round<6;round++) {
            int function=(int)mix64(seed+round*0x632be59bd9b4e019L+right*0x94d049bb133111ebL)&mask;
            int next=left^function;left=right;right=next;
        }
        if(epoch==0)return left<<4|right;
        // Offset alternate rows, then shift each column by at most one. Both
        // translations wrap within this chunk and are independently reversible.
        int local=sequence^(int)(seed>>>32);
        int offsetX=(int)seed&15,offsetZ=(int)(seed>>>4)&15;
        int x=(right*2+(local&1)+(left&1)+offsetX)&15;
        int z=(left*2+((local>>>1)&1)+offsetZ+((int)(seed>>>(16+x))&1))&15;
        return (seed&256)==0?z<<4|x:x<<4|z;
    }
    static int permutedLocalIndex(long chunkKey,int sequence){return permutedLocalIndex(chunkKey,0,sequence);}

    private static long mix64(long value) {
        value^=value>>>30;value*=0xbf58476d1ce4e5b9L;value^=value>>>27;
        value*=0x94d049bb133111ebL;return value^(value>>>31);
    }
}
