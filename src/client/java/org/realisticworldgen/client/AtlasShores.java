package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.*;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.MapRaster;

/** Client-thread work for the open pocket Atlas. Only immutable masks go to the printer. */
final class AtlasShores {
    static final int BUDGET=16, RECHECK=20, BATCH=4;

    // Both planes use the same 8x8 sub-chunk sampling grid. Ice is part of the
    // wet footprint, so freezing or thawing cannot move a shore.
    record Mask(long wet,long ice) {}

    @FunctionalInterface interface Read {
        Mask water(int chunkX,int chunkZ); // null for absent, zero wet bits for measured dry land
    }

    private final ArrayDeque<Long> queue=new ArrayDeque<>();
    // Long.hashCode folds our packed key to x ^ z. A dense page has many
    // collisions, and copying its tree bins for the printer allocates per cell.
    private final Long2ObjectOpenHashMap<Mask> water=new Long2ObjectOpenHashMap<>();
    private static final Mask DRY=new Mask(0,0),WATER=new Mask(-1L,0),ICE=new Mask(-1L,-1L);
    private final Long2ObjectOpenHashMap<Mask> surveyedWet=new Long2ObjectOpenHashMap<>();
    private Map<Long,Mask> published;
    private Object level;
    private MapRaster.Camera camera;
    private List<AtlasStore.Cell> points;
    private long tick,nextSweep,nextPrint,previewUntil;
    private int left;
    private boolean changed,submitted,confirmedWater,coldSweep;

    static long key(AtlasSample s) {
        return ((long)s.chunkX()<<32)^(s.chunkZ()&0xffffffffL);
    }

    void clear() {
        level=null;
        camera=null;
        points=null;
        queue.clear();
        water.clear();
        published=null;
        surveyedWet.clear();
        left=0;
        changed=submitted=confirmedWater=coldSweep=false;
        nextPrint=nextSweep=previewUntil=0;
    }

    // The inclusive centre +/- (half span + 8) test below changes only when a
    // page edge reaches a chunk boundary. Wrapped copies have the same 16-block pitch.
    private boolean sameWindow(MapRaster.Camera c) {
        if(c.equals(camera)) return true;
        if(c.side()!=camera.side()||c.side()%16!=0||!c.surface().equals(camera.surface())) return false;
        double a=camera.span()*.5,b=c.span()*.5;
        // Close to a boundary, let the original inclusive test handle rounding at the seam.
        double margin=4*Math.ulp((double)c.side());
        return sameAxis(camera.centerX(),c.centerX(),a,b,margin)
                &&sameAxis(camera.centerZ(),c.centerZ(),a,b,margin);
    }

    private static boolean sameAxis(double x,double y,double a,double b,double margin) {
        return x==y&&a==b||sameChunk(x-a,y-b,margin)&&sameChunk(x+a,y+b,margin);
    }

    private static boolean sameChunk(double x,double y,double margin) {
        double left=Math.floor(x/16)*16;
        return Math.min(x,y)>left+margin&&Math.max(x,y)<left+16-margin;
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
        if(world==null||points==cells&&sameWindow(c)) return;
        points=cells;
        camera=c;
        var visible=new LongLinkedOpenHashSet(); // survey order feeds the bounded queue
        surveyedWet.clear();
        double limit=c.span()*.5+8;
        for(var cell:cells) {
            if(cell.explored()<=0) continue;
            var s=cell.sample();
            if(Math.abs(WrappedMap.offset(c,s.chunkX()*16+8-c.centerX()))<=limit
                    &&Math.abs(WrappedMap.offset(c,s.chunkZ()*16+8-c.centerZ()))<=limit) {
                long id=key(s);
                visible.add(id);
                if(s.has(AtlasSample.WATER|AtlasSample.RIVER|AtlasSample.LAKE))
                    surveyedWet.put(id,s.has(AtlasSample.SNOW)?ICE:WATER);
            }
        }
        if(water.keySet().retainAll(visible)) {
            // Iterator removals do not shrink the backing table. After zooming
            // in, avoid cloning a wide page on every print. Leave room for pans.
            water.trim(Math.max(16,visible.size()*2));
            published=null;
            changed=true;
        }
        boolean removed=queue.removeIf(id->!visible.remove(id.longValue()));
        if(removed||!visible.isEmpty()) {
            queue.addAll(visible);
            left=0;
            nextSweep=tick;
            if(water.isEmpty()||queue.size()>BUDGET*BATCH) previewUntil=0;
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
            coldSweep=water.isEmpty()&&left<=BUDGET*BATCH;
        }
        // Revisit missing, replaced and edited chunks alike. Misses cost a slot too.
        int count=Math.min(left,BUDGET);
        for(int i=0;i<count;i++) {
            Long id=queue.removeFirst();
            queue.addLast(id);
            Mask bits=read.water((int)(id>>32),id.intValue());
            boolean wasEmpty=water.isEmpty();
            Mask old=bits==null?water.remove(id.longValue()):water.put(id.longValue(),bits);
            if(Objects.equals(old,bits)) continue;
            // Always publish the latest measurements on the next print. Entering or
            // leaving local mode changes smoothing even if the mask matches the survey.
            published=null;
            if(old!=null&&bits!=null) changed=true;
            else {
                // Without a local mask AtlasInk.survey fills the whole chunk. A matching
                // arrival or unload changes no pixels while other local masks remain.
                Mask measured=bits!=null?bits:old;
                Mask survey=surveyedWet.getOrDefault(id.longValue(),DRY);
                // Publishing the start of a freeze or thaw mid-row can show a
                // lone square. A short first sweep fits in one print batch.
                if(coldSweep&&survey!=DRY&&measured.ice()!=(survey.ice()&measured.wet())) {
                    previewUntil=tick+BATCH;
                    coldSweep=false;
                }
                if(wasEmpty!=water.isEmpty()||!measured.equals(survey)) changed=true;
                else if(measured.wet()!=0) confirmedWater=true;
            }
        }
        left-=count;
        if(left==0) previewUntil=0;
    }

    // A remote survey can stay on the page while the player travels elsewhere.
    // Both markers miss AtlasPress.reserve in that case. Keep the normal print
    // cadence during local shoreline work, including the last unload.
    boolean travelRefresh(int size,MapRaster.Camera page,MapRaster.Marker printed,double x,double z) {
        if(!water.isEmpty()||changed||submitted||printed==null
                ||WrappedMap.screen(size,page,printed.x(),printed.z())[3]>0
                ||WrappedMap.screen(size,page,x,z)[3]>0) return true;
        // This survey already matches the requested print. Keep the same
        // batching boundary for a local bank arriving on the next tick.
        nextPrint=tick+BATCH;
        return false;
    }

    // The screen only asks with no print in flight. An unacknowledged
    // snapshot may have been discarded after a quick return to the prior pose.
    boolean takeRefresh() {
        if(tick<nextPrint||tick<previewUntil) return false;
        if(!changed&&!submitted) {
            // Close a confirmation-only batch on the original cadence. A real bank
            // arriving next tick must still join the same neighbours for layout.
            if(confirmedWater) {
                confirmedWater=false;
                nextPrint=tick+BATCH;
            }
            return false;
        }
        changed=submitted=confirmedWater=false;
        return true;
    }

    // Exactly one page can be in flight. An accepted upload covers the
    // submitted bits, never changes discovered while the printer was busy.
    void uploaded() {submitted=false;}

    Map<Long,Mask> snapshot(Object world,MapRaster.Camera c,List<AtlasStore.Cell> cells) {
        select(world,c,cells);
        // A survey-only frame cannot acknowledge pending local readings
        // or push back the next real refresh.
        if(tick<previewUntil) return Map.of();
        if(!water.isEmpty()) coldSweep=false;
        submitted|=changed;
        changed=confirmedWater=false;
        nextPrint=tick+BATCH;
        // Clone the two backing arrays once. Masks are immutable, and later
        // readings or a page change must not mutate an in-flight snapshot.
        if(published==null) published=water.isEmpty()?Map.of():Collections.unmodifiableMap(water.clone());
        return published;
    }
}
