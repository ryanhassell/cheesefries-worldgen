package org.realisticworldgen.fabric;

import java.util.LinkedHashMap;
import java.util.Map;

/** One projection tick's mutable ownership transaction. Each touched cell is copied and frozen at most once. */
final class SurfaceSnowMarkerBatch {
    private record MutableCell(long sourceIdentity,Map<Long,Integer> markers) {}
    record Changes(Map<Integer,SurfaceSnowMarkerSavedData.Cell> upserts,java.util.Set<Integer> removals) {
        Changes {upserts=Map.copyOf(upserts);removals=java.util.Set.copyOf(removals);}
    }
    private final Map<Integer,SurfaceSnowMarkerSavedData.Cell> original;
    private final LinkedHashMap<Integer,MutableCell> changed=new LinkedHashMap<>();

    SurfaceSnowMarkerBatch(Map<Integer,SurfaceSnowMarkerSavedData.Cell> original) {
        if(original==null)throw new IllegalArgumentException("missing snow marker snapshot");
        this.original=original;
    }

    long sourceIdentity(int cell,long fallback) {
        var edit=changed.get(cell);if(edit!=null)return edit.sourceIdentity;
        var saved=original.get(cell);return saved==null?fallback:saved.sourceIdentity();
    }

    Integer layers(int cell,long position) {
        var edit=changed.get(cell);if(edit!=null)return edit.markers.get(position);
        var saved=original.get(cell);return saved==null?null:saved.markers().get(position);
    }

    boolean put(int cell,long sourceIdentity,long position,int layers) {
        if(cell<0||layers<1||layers>8)throw new IllegalArgumentException("invalid snow marker edit");
        if(java.util.Objects.equals(this.layers(cell,position),layers))return true;
        var edit=mutable(cell,sourceIdentity);if(edit==null)return false;
        edit.markers.put(position,layers);return true;
    }

    boolean remove(int cell,long position) {
        var saved=changed.get(cell);
        if(saved==null) {
            var before=original.get(cell);if(before==null||!before.markers().containsKey(position))return false;
            saved=new MutableCell(before.sourceIdentity(),SurfaceSnowMarkerSavedData.editMarkers(before));changed.put(cell,saved);
        }
        return saved.markers.remove(position)!=null;
    }

    boolean changed(){return !changed.isEmpty();}

    /** Only touched cells are frozen; the live projection commits this delta without walking the global snapshot. */
    Changes changes() {
        var upserts=new LinkedHashMap<Integer,SurfaceSnowMarkerSavedData.Cell>();
        var removals=new java.util.HashSet<Integer>();
        for(var entry:changed.entrySet()) {
            var edit=entry.getValue();
            if(edit.markers.isEmpty())removals.add(entry.getKey());
            else upserts.put(entry.getKey(),new SurfaceSnowMarkerSavedData.Cell(edit.sourceIdentity,edit.markers));
        }
        return new Changes(upserts,removals);
    }

    /** Complete next snapshot; unchanged Cell objects retain identity for incremental SavedData indexing. */
    LinkedHashMap<Integer,SurfaceSnowMarkerSavedData.Cell> finish() {
        var result=new LinkedHashMap<Integer,SurfaceSnowMarkerSavedData.Cell>(original);
        var changes=changes();changes.removals().forEach(result::remove);result.putAll(changes.upserts());
        return result;
    }

    private MutableCell mutable(int cell,long sourceIdentity) {
        var edit=changed.get(cell);if(edit!=null)return edit.sourceIdentity==sourceIdentity?edit:null;
        var before=original.get(cell);
        if(before!=null&&before.sourceIdentity()!=sourceIdentity)return null;
        edit=new MutableCell(sourceIdentity,SurfaceSnowMarkerSavedData.editMarkers(before));
        changed.put(cell,edit);return edit;
    }
}
