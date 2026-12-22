package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntBiFunction;

/** Small resumable queue: a null build result is retried on a later pass without discarding completed work. */
final class ProgressiveMeshCache<K,V> {
    private final List<K> keys;
    private final ArrayList<V> values;
    private int cursor,completed,pass;
    private int[] retryAt;

    /** Keep build turns by loaded owner even when the nearest-first draw order changes. */
    static final class ChunkQueue<S,C> {
        private final LinkedHashMap<S,C> waiting=new LinkedHashMap<>();
        private final Function<C,S> owner;
        private final Predicate<C> complete;

        ChunkQueue(Function<C,S> owner,Predicate<C> complete) {
            this.owner=owner;
            this.complete=complete;
        }

        void clear(){waiting.clear();}

        void advanceChunks(List<C> chunks,int budget,int perChunk,ToIntBiFunction<C,Integer> build) {
            // Replacing an existing value preserves its turn across revisions. New owners
            // join the tail. Prune missing or replaced chunks before spending any budget.
            waiting.replaceAll((source,old)->null);
            for(var chunk:chunks)if(!complete.test(chunk))waiting.put(owner.apply(chunk),chunk);
            waiting.values().removeIf(Objects::isNull);
            for(int left=waiting.size();left>0&&budget>0;left--) {
                var first=waiting.firstEntry();
                C chunk=first.getValue();
                budget-=build.applyAsInt(chunk,Math.min(budget,perChunk));
                if(complete.test(chunk))waiting.remove(first.getKey());
                else waiting.putLast(first.getKey(),chunk);
            }
        }
    }

    ProgressiveMeshCache(List<K> keys) {
        this.keys=List.copyOf(keys);values=new ArrayList<>(keys.size());
        for(int n=0;n<keys.size();n++)values.add(null);
    }
    boolean matches(List<K> other){return keys.equals(other);}
    /** Retains completed values for unchanged keys while inserting/removing independently changed entries. */
    ProgressiveMeshCache<K,V> reconcile(List<K> nextKeys) {
        if(matches(nextKeys))return this;
        var retained=new HashMap<K,V>();
        for(int n=0;n<keys.size();n++)if(values.get(n)!=null)retained.put(keys.get(n),values.get(n));
        var next=new ProgressiveMeshCache<K,V>(nextKeys);
        for(int n=0;n<next.keys.size();n++) {
            V value=retained.get(next.keys.get(n));
            if(value!=null){next.values.set(n,value);next.completed++;}
        }
        return next;
    }
    boolean complete(){return completed==keys.size();}
    int completed(){return completed;}
    int size(){return values.size();}
    V value(int index){return values.get(index);}
    void invalidate(int index){if(values.set(index,null)!=null)completed--;}

    int advance(int budget,Function<K,V> build) {
        if(budget<=0||keys.isEmpty()||complete())return 0;
        pass++;
        int attempts=0,visited=0;
        while(attempts<budget&&visited<keys.size()&&!complete()) {
            int index=cursor;cursor=(cursor+1)%keys.size();visited++;
            if(values.get(index)!=null)continue;
            if(retryAt!=null&&retryAt[index]!=0&&pass-retryAt[index]<0)continue;
            attempts++;V value=build.apply(keys.get(index));
            if(value!=null) {
                values.set(index,value);completed++;
                if(retryAt!=null)retryAt[index]=0;
            } else {
                // Allow a one-pass packet race to repair immediately. Repeated misses skip
                // two visits, without charging attempts or delaying other keys in this chunk.
                if(retryAt==null)retryAt=new int[keys.size()];
                retryAt[index]=pass+(retryAt[index]==0?1:3);
            }
        }
        return attempts;
    }
}
