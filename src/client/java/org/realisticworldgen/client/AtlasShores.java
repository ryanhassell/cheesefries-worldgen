package org.realisticworldgen.client;

import java.util.*;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.MapRaster;

/** Client-thread work for the open pocket Atlas. Only immutable masks go to the printer. */
final class AtlasShores {
    static final int BUDGET=16, RECHECK=20, BATCH=4;

    @FunctionalInterface interface Read {
        Long water(int chunkX,int chunkZ); // null for absent, zero for measured dry land
    }

    private final ArrayDeque<Long> queue=new ArrayDeque<>();
    private final Map<Long,Long> water=new HashMap<>();
    private Object level;
    private MapRaster.Camera camera;
    private List<AtlasStore.Cell> points;
    private long tick,nextSweep,nextPrint;
    private int left;
    private boolean changed,submitted;

    static long key(AtlasSample s) {
        return ((long)s.chunkX()<<32)^(s.chunkZ()&0xffffffffL);
    }

    void clear() {
        level=null;
        camera=null;
        points=null;
        queue.clear();
        water.clear();
        left=0;
        changed=submitted=false;
        nextPrint=nextSweep=0;
    }

    // A page or camera can change between a tick and a frame submission.
    // Filter before either operation. Keep the queue order for overlapping views.
    private void select(Object world,MapRaster.Camera c,List<AtlasStore.Cell> cells) {
        if(world==null||c.level()!=0||c.span()>512||cells.isEmpty()) world=null;
        if(world!=level) {
            boolean repaint=changed||submitted||!water.isEmpty();
            clear();
            changed=repaint;
            level=world;
        }
        if(world==null||points==cells&&c.equals(camera)) return;
        points=cells;
        camera=c;
        var visible=new LinkedHashSet<Long>();
        double limit=c.span()*.5+8;
        for(var cell:cells) {
            if(cell.explored()<=0) continue;
            var s=cell.sample();
            if(Math.abs(WrappedMap.offset(c,s.chunkX()*16+8-c.centerX()))<=limit
                    &&Math.abs(WrappedMap.offset(c,s.chunkZ()*16+8-c.centerZ()))<=limit)
                visible.add(key(s));
        }
        changed|=water.keySet().retainAll(visible);
        boolean removed=queue.removeIf(id->!visible.remove(id));
        if(removed||!visible.isEmpty()) {
            queue.addAll(visible);
            left=0;
            nextSweep=tick;
        }
    }

    void tick(Object world,MapRaster.Camera c,List<AtlasStore.Cell> cells,Read read) {
        tick++;
        select(world,c,cells);
        if(queue.isEmpty()) return;
        if(left==0) {
            if(tick<nextSweep) return;
            nextSweep=tick+RECHECK;
            left=queue.size();
        }
        // Revisit missing, replaced and edited chunks alike. Misses cost a slot too.
        int count=Math.min(left,BUDGET);
        for(int i=0;i<count;i++) {
            Long id=queue.removeFirst();
            queue.addLast(id);
            Long bits=read.water((int)(id>>32),id.intValue());
            Long old=bits==null?water.remove(id):water.put(id,bits);
            if(!Objects.equals(old,bits)) changed=true;
        }
        left-=count;
    }

    // The screen only asks with no print in flight. An unacknowledged
    // snapshot may have been discarded after a quick return to the prior pose.
    boolean takeRefresh() {
        if(!(changed||submitted)||tick<nextPrint) return false;
        changed=submitted=false;
        return true;
    }

    // Exactly one page can be in flight. An accepted upload covers the
    // submitted bits, never changes discovered while the printer was busy.
    void uploaded() {submitted=false;}

    Map<Long,Long> snapshot(Object world,MapRaster.Camera c,List<AtlasStore.Cell> cells) {
        select(world,c,cells);
        submitted|=changed;
        changed=false;
        nextPrint=tick+BATCH;
        return water.isEmpty()?Map.of():Collections.unmodifiableMap(new HashMap<>(water));
    }
}
