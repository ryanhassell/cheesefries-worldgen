package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.SurfaceSnowBudget;

import java.util.Map;

/**
 * Dormant two-barrier journal for the sparse-to-full snow owner switch.
 * Sparse SWE is retained, so every staged crash can finish forward without reconstructing lost mass.
 */
public final class SurfaceSnowMigrationJournalSavedData extends SavedData {
    public static final int SCHEMA=1;
    enum Phase {STAGED,COMMITTED,ACTIVE}
    enum Next {WAIT_FOR_JOURNAL_RELOAD,INSTALL_TARGETS,WAIT_FOR_TARGET_RELOAD,PERSIST_COMMIT,WAIT_FOR_COMMIT_RELOAD,
        PERSIST_ACTIVATION,WAIT_FOR_ACTIVATION_RELOAD,ACTIVE_FULL}
    record Entry(Phase phase,long planIdentity,long oldSparseDigest,long oldMarkerDigest,
                 long targetMarkerDigest,long targetCombinedDigest) {
        Entry {
            if(phase==null||planIdentity==0||oldSparseDigest==0||oldMarkerDigest==0
                    ||targetMarkerDigest==0||targetCombinedDigest==0)
                throw new IllegalArgumentException("invalid snow migration journal entry");
        }
    }
    record Recovery(Next next,boolean installCombined,boolean installMarkers) {}
    private record Raw(int schema,String phase,long planIdentity,long oldSparseDigest,long oldMarkerDigest,
                       long targetMarkerDigest,long targetCombinedDigest) {}
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),Codec.STRING.fieldOf("phase").forGetter(Raw::phase),
            Codec.LONG.fieldOf("plan_identity").forGetter(Raw::planIdentity),
            Codec.LONG.fieldOf("old_sparse_digest").forGetter(Raw::oldSparseDigest),
            Codec.LONG.fieldOf("old_marker_digest").forGetter(Raw::oldMarkerDigest),
            Codec.LONG.fieldOf("target_marker_digest").forGetter(Raw::targetMarkerDigest),
            Codec.LONG.fieldOf("target_combined_digest").forGetter(Raw::targetCombinedDigest)).apply(i,Raw::new));
    public static final Codec<SurfaceSnowMigrationJournalSavedData> CODEC=RAW_CODEC.flatXmap(
            SurfaceSnowMigrationJournalSavedData::decode,data->DataResult.success(data.raw()));
    public static final SavedDataType<SurfaceSnowMigrationJournalSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_snow_migration"),
            SurfaceSnowMigrationJournalSavedData::new,CODEC,DataFixTypes.LEVEL);

    private Entry entry;
    /** True only for state reconstructed by the codec, standing in for the required save/reload boundary. */
    private boolean persistedBarrier;

    public SurfaceSnowMigrationJournalSavedData() {}
    private SurfaceSnowMigrationJournalSavedData(Entry entry){this.entry=entry;this.persistedBarrier=true;}
    boolean present(){return entry!=null;}
    boolean fullOwnerActive(){return entry!=null&&entry.phase()==Phase.ACTIVE&&persistedBarrier;}

    void stage(SurfaceSnowDayEdgeMigration.Plan plan,SurfaceSnowSavedData sparse,
               SurfaceSnowMarkerSavedData markers,SurfaceRiverFlowSavedData river) {
        if(entry!=null||plan==null||sparse==null||markers==null||river==null||!markers.initialized()
                ||river.snowRunoffBridge().isPresent())throw new IllegalArgumentException("snow migration cannot be staged");
        long oldSparse=digestSparse(sparse.cells()),oldMarkers=digestMarkers(markers.state());
        entry=new Entry(Phase.STAGED,plan.identity(),oldSparse,oldMarkers,digestMarkers(plan.markers()),
                digestCombined(plan.combined()));
        persistedBarrier=false;setDirty();
    }

    Recovery recover(SurfaceSnowDayEdgeMigration.Plan plan,SurfaceSnowSavedData sparse,
                     SurfaceSnowMarkerSavedData markers,SurfaceRiverFlowSavedData river) {
        if(entry!=null&&entry.phase()==Phase.ACTIVE)
            return new Recovery(persistedBarrier?Next.ACTIVE_FULL:Next.WAIT_FOR_ACTIVATION_RELOAD,false,false);
        if(entry==null||plan==null||sparse==null||markers==null||river==null||plan.identity()!=entry.planIdentity()
                ||digestSparse(sparse.cells())!=entry.oldSparseDigest())
            throw new IllegalArgumentException("snow migration recovery authority mismatch");
        long marker=digestMarkers(markers.state());
        boolean markerOld=marker==entry.oldMarkerDigest(),markerTarget=marker==entry.targetMarkerDigest();
        if(!markerOld&&!markerTarget)throw new IllegalArgumentException("snow marker owner is neither journal state");
        boolean combinedMissing=river.snowRunoffBridge().isEmpty();
        boolean combinedTarget=!combinedMissing&&digestCombined(river.snowRunoffBridge().orElseThrow())==entry.targetCombinedDigest();
        if(!combinedMissing&&!combinedTarget)throw new IllegalArgumentException("river snow owner is not the journal target");
        if(!persistedBarrier)return new Recovery(entry.phase()==Phase.STAGED?Next.WAIT_FOR_JOURNAL_RELOAD:Next.WAIT_FOR_COMMIT_RELOAD,false,false);
        if(entry.phase()==Phase.COMMITTED) {
            if(combinedMissing||!markerTarget)return new Recovery(Next.INSTALL_TARGETS,combinedMissing,!markerTarget);
            if(!river.persistedCodecOrigin()||!markers.persistedCodecOrigin())return new Recovery(Next.WAIT_FOR_TARGET_RELOAD,false,false);
            return new Recovery(Next.PERSIST_ACTIVATION,false,false);
        }
        if(combinedMissing||!markerTarget)return new Recovery(Next.INSTALL_TARGETS,combinedMissing,!markerTarget);
        if(!river.persistedCodecOrigin()||!markers.persistedCodecOrigin())return new Recovery(Next.WAIT_FOR_TARGET_RELOAD,false,false);
        return new Recovery(Next.PERSIST_COMMIT,false,false);
    }

    void commit(SurfaceSnowDayEdgeMigration.Plan plan,SurfaceSnowSavedData sparse,
                SurfaceSnowMarkerSavedData markers,SurfaceRiverFlowSavedData river) {
        var recovery=recover(plan,sparse,markers,river);
        if(recovery.next()!=Next.PERSIST_COMMIT)throw new IllegalArgumentException("snow migration targets are not durably recovered");
        entry=new Entry(Phase.COMMITTED,entry.planIdentity(),entry.oldSparseDigest(),entry.oldMarkerDigest(),
                entry.targetMarkerDigest(),entry.targetCombinedDigest());
        persistedBarrier=false;setDirty();
    }

    void activate(SurfaceSnowDayEdgeMigration.Plan plan,SurfaceSnowSavedData sparse,
                  SurfaceSnowMarkerSavedData markers,SurfaceRiverFlowSavedData river) {
        var recovery=recover(plan,sparse,markers,river);
        if(recovery.next()!=Next.PERSIST_ACTIVATION)throw new IllegalArgumentException("snow migration is not ready for activation");
        entry=new Entry(Phase.ACTIVE,entry.planIdentity(),entry.oldSparseDigest(),entry.oldMarkerDigest(),
                entry.targetMarkerDigest(),entry.targetCombinedDigest());
        persistedBarrier=false;setDirty();
    }

    private Raw raw() {
        if(entry==null)return new Raw(SCHEMA,"",0,0,0,0,0);
        return new Raw(SCHEMA,entry.phase().name(),entry.planIdentity(),entry.oldSparseDigest(),entry.oldMarkerDigest(),
                entry.targetMarkerDigest(),entry.targetCombinedDigest());
    }
    private static DataResult<SurfaceSnowMigrationJournalSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported snow migration journal schema "+raw.schema());
            if(raw.phase().isEmpty()) {
                if(raw.planIdentity()!=0||raw.oldSparseDigest()!=0||raw.oldMarkerDigest()!=0
                        ||raw.targetMarkerDigest()!=0||raw.targetCombinedDigest()!=0)
                    throw new IllegalArgumentException("empty snow migration journal carries state");
                return DataResult.success(new SurfaceSnowMigrationJournalSavedData());
            }
            var entry=new Entry(Phase.valueOf(raw.phase()),raw.planIdentity(),raw.oldSparseDigest(),raw.oldMarkerDigest(),
                    raw.targetMarkerDigest(),raw.targetCombinedDigest());
            return DataResult.success(new SurfaceSnowMigrationJournalSavedData(entry));
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid snow migration journal: "+e.getMessage());}
    }

    private static long digestCombined(org.realisticworldgen.planet.SnowRunoffBridge.State state) {
        try{return digestBytes(org.realisticworldgen.planet.SnowRunoffBridge.encode(state));}
        catch(java.io.IOException e){throw new IllegalArgumentException("cannot encode combined snow owner",e);}
    }
    private static long digestSparse(Map<Integer,SurfaceSnowBudget.State> cells) {
        long hash=0xcbf29ce484222325L;
        for(var e:cells.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var s=e.getValue();hash=mix(hash,e.getKey());hash=mix(hash,s.sourceIdentity());hash=mix(hash,s.nextWeatherTick());
            hash=mix(hash,Double.doubleToLongBits(s.storedSweMm()));hash=mix(hash,Double.doubleToLongBits(s.cumulativeSnowfallSweMm()));
            hash=mix(hash,Double.doubleToLongBits(s.cumulativeMeltMm()));hash=mix(hash,Double.doubleToLongBits(s.bulkDensityKgM3()));
            hash=mix(hash,Double.doubleToLongBits(s.coldContentMJPerM2()));
        }
        return nonzero(hash);
    }
    private static long digestMarkers(SurfaceSnowMarkerSavedData.State state) {
        if(state==null)throw new IllegalArgumentException("missing snow marker state");long hash=mix(0xcbf29ce484222325L,state.modelFingerprint());
        for(var cell:state.cells().entrySet()){hash=mix(hash,cell.getKey());hash=mix(hash,cell.getValue().sourceIdentity());
            for(var marker:cell.getValue().markers().entrySet()){hash=mix(hash,marker.getKey());hash=mix(hash,marker.getValue());}}
        return nonzero(hash);
    }
    private static long digestBytes(byte[] bytes){long hash=0xcbf29ce484222325L;for(byte value:bytes)hash=(hash^(value&255))*0x100000001b3L;return nonzero(hash);}
    private static long mix(long hash,long value){return (hash^Noise.mix(value))*0x100000001b3L;}
    private static long nonzero(long value){return value==0?1:value;}
}
