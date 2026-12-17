package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.SurfaceRiverStage;
import org.realisticworldgen.planet.SurfaceRiverStageOwnership;

import java.io.*;
import java.util.*;

/** Pure, bounded absolute block-effect intent. Applying it must use compare-and-set semantics against the surveyed kinds. */
final class SurfaceRiverFloodBlockEffect {
    private static final int MAGIC=0x52464245,VERSION=1;
    static final int MAX_BYTES=16*1024*1024;
    record Intent(long routeIntentIdentity,long projectionIdentity,long throughTick,long riverFingerprint,
                  Map<Long,SurfaceRiverStageOwnership.State> ownership,Set<SurfaceRiverStage.Cell> add,
                  Set<SurfaceRiverStage.Cell> remove,long identity) {
        Intent {
            if(routeIntentIdentity==0||projectionIdentity==0||throughTick<0||riverFingerprint==0
                    ||ownership==null||ownership.isEmpty()||add==null||remove==null||identity==0)
                throw new IllegalArgumentException("invalid surface-river flood block effect");
            ownership=Collections.unmodifiableMap(new TreeMap<>(ownership));
            add=Collections.unmodifiableSet(new TreeSet<>(add));remove=Collections.unmodifiableSet(new TreeSet<>(remove));
            if(!Collections.disjoint(add,remove)||identity!=fingerprint(routeIntentIdentity,projectionIdentity,throughTick,
                    riverFingerprint,ownership,add,remove))
                throw new IllegalArgumentException("surface-river flood block effect identity mismatch");
        }
    }
    private SurfaceRiverFloodBlockEffect() {}

    static Intent prepare(SurfaceRiverFloodProjectionIntent.View view,
                          Map<Long,SurfaceRiverStageOwnership.State> previous,
                          Map<Long,SurfaceRiverStageOwnership.Survey> surveys) {
        if(view==null||previous==null||surveys==null||!previous.keySet().equals(view.stages().keySet())
                ||!surveys.keySet().equals(view.stages().keySet()))
            throw new IllegalArgumentException("incomplete surface-river flood ownership input");
        var ownership=new TreeMap<Long,SurfaceRiverStageOwnership.State>();var add=new TreeSet<SurfaceRiverStage.Cell>();
        var remove=new TreeSet<SurfaceRiverStage.Cell>();var claimed=new HashSet<SurfaceRiverStage.Cell>();
        for(var entry:view.stages().entrySet()) {
            long reach=entry.getKey();var prior=previous.get(reach);var stage=entry.getValue();
            if(prior==null||prior.geometryFingerprint()!=stage.geometryFingerprint())
                throw new IllegalArgumentException("surface-river flood ownership geometry changed");
            var plan=SurfaceRiverStageOwnership.plan(stage,prior,surveys.get(reach));
            for(var cell:plan.next().generated())if(!claimed.add(cell))
                throw new IllegalArgumentException("surface-river flood cell has multiple reach owners");
            ownership.put(reach,plan.next());add.addAll(plan.add());remove.addAll(plan.remove());
        }
        if(add.size()+remove.size()>SurfaceRiverFloodProjectionIntent.MAX_PROJECTED_CELLS)
            throw new IllegalArgumentException("surface-river flood block effect exceeds cell bound");
        long identity=fingerprint(view.routeIntentIdentity(),view.identity(),view.throughTick(),view.riverFingerprint(),
                ownership,add,remove);
        return new Intent(view.routeIntentIdentity(),view.identity(),view.throughTick(),view.riverFingerprint(),
                ownership,add,remove,identity);
    }

    static byte[] encode(Intent intent) {
        try {
            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
            out.writeInt(MAGIC);out.writeInt(VERSION);out.writeLong(intent.routeIntentIdentity());
            out.writeLong(intent.projectionIdentity());out.writeLong(intent.throughTick());
            out.writeLong(intent.riverFingerprint());out.writeLong(intent.identity());out.writeInt(intent.ownership().size());
            for(var entry:intent.ownership().entrySet()) {
                out.writeLong(entry.getKey());out.writeLong(entry.getValue().geometryFingerprint());
                writeCells(out,entry.getValue().generated());writeCells(out,entry.getValue().playerModified());
            }
            writeCells(out,intent.add());writeCells(out,intent.remove());out.flush();
            if(bytes.size()>MAX_BYTES)throw new IllegalArgumentException("surface-river flood block effect exceeds byte bound");
            return bytes.toByteArray();
        } catch(IOException impossible) {throw new IllegalStateException(impossible);}
    }

    static Intent decode(byte[] encoded) {
        if(encoded==null||encoded.length<60||encoded.length>MAX_BYTES)
            throw new IllegalArgumentException("invalid surface-river flood block effect length");
        try {
            var in=new DataInputStream(new ByteArrayInputStream(encoded));
            if(in.readInt()!=MAGIC||in.readInt()!=VERSION)throw new IllegalArgumentException("unsupported flood block effect");
            long route=in.readLong(),projection=in.readLong(),through=in.readLong(),river=in.readLong(),identity=in.readLong();
            int count=in.readInt();if(count<1||count>org.realisticworldgen.planet.RiverVolumeRouter.MAX_REACHES)
                throw new IllegalArgumentException("invalid flood ownership count");
            var ownership=new TreeMap<Long,SurfaceRiverStageOwnership.State>();
            for(int i=0;i<count;i++) {
                long reach=in.readLong(),geometry=in.readLong();var generated=readCells(in);var modified=readCells(in);
                if(reach<0||geometry==0||ownership.put(reach,new SurfaceRiverStageOwnership.State(
                        geometry,generated,modified))!=null)throw new IllegalArgumentException("invalid flood reach owner");
            }
            var add=readCells(in);var remove=readCells(in);if(in.available()!=0)throw new IllegalArgumentException("trailing flood block effect bytes");
            return new Intent(route,projection,through,river,ownership,add,remove,identity);
        } catch(IOException e) {throw new IllegalArgumentException("truncated surface-river flood block effect",e);}
    }

    private static void writeCells(DataOutputStream out,Collection<SurfaceRiverStage.Cell> cells)throws IOException {
        out.writeInt(cells.size());for(var cell:new TreeSet<>(cells)){out.writeInt(cell.x());out.writeInt(cell.y());out.writeInt(cell.z());}
    }
    private static Set<SurfaceRiverStage.Cell> readCells(DataInputStream in)throws IOException {
        int count=in.readInt();if(count<0||count>SurfaceRiverFloodProjectionIntent.MAX_PROJECTED_CELLS)
            throw new IllegalArgumentException("invalid flood cell count");
        var cells=new TreeSet<SurfaceRiverStage.Cell>();for(int i=0;i<count;i++)
            if(!cells.add(new SurfaceRiverStage.Cell(in.readInt(),in.readInt(),in.readInt())))
                throw new IllegalArgumentException("duplicate flood cell");
        return cells;
    }
    private static long fingerprint(long route,long projection,long through,long river,
                                    Map<Long,SurfaceRiverStageOwnership.State> ownership,
                                    Set<SurfaceRiverStage.Cell> add,Set<SurfaceRiverStage.Cell> remove) {
        long hash=0xcbf29ce484222325L;hash=mix(hash,route);hash=mix(hash,projection);hash=mix(hash,through);hash=mix(hash,river);
        for(var entry:new TreeMap<>(ownership).entrySet()) {hash=mix(hash,entry.getKey());hash=mix(hash,entry.getValue().geometryFingerprint());
            for(var cell:new TreeSet<>(entry.getValue().generated()))hash=cell(hash,cell,1);
            for(var cell:new TreeSet<>(entry.getValue().playerModified()))hash=cell(hash,cell,2);}
        for(var value:new TreeSet<>(add))hash=cell(hash,value,3);for(var value:new TreeSet<>(remove))hash=cell(hash,value,4);
        return hash==0?1:hash;
    }
    private static long cell(long hash,SurfaceRiverStage.Cell cell,long kind){return mix(mix(mix(mix(hash,kind),cell.x()),cell.y()),cell.z());}
    private static long mix(long hash,long value){return (hash^value)*0x100000001b3L;}
}
