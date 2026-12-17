package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.Function;

/** Small resumable queue: a null build result is retried on a later pass without discarding completed work. */
final class ProgressiveMeshCache<K,V> {
    private final List<K> keys;
    private final ArrayList<V> values;
    private int cursor,completed;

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
        int attempts=0,visited=0;
        while(attempts<budget&&visited<keys.size()&&!complete()) {
            int index=cursor;cursor=(cursor+1)%keys.size();visited++;
            if(values.get(index)!=null)continue;
            attempts++;V value=build.apply(keys.get(index));
            if(value!=null){values.set(index,value);completed++;}
        }
        return attempts;
    }
}
