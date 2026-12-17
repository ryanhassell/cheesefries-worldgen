package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.SnowRunoffBridge;
import org.realisticworldgen.planet.Year;

import java.nio.charset.StandardCharsets;

/** Dormant prepared-day receipt. It owns no snow advance, runoff credit, or river mutation. */
public final class SurfaceFullSnowDayInstallSavedData extends SavedData {
    public static final int SCHEMA=1;
    record Receipt(long sourceIdentity,long fromTick,long toTick,long migrationIdentity,long runoffAuthority,
                   long runoffCreditedThroughTick,long runoffStateFingerprint,long clockAuthority,
                   long forcingSourceIdentity,long canopyAuthority,long preparedIdentity,long meltDigest) {
        Receipt {
            long expectedTo;
            try {expectedTo=Math.addExact(fromTick,Year.TICKS_A_DAY);}
            catch(ArithmeticException e){throw new IllegalArgumentException("full snow day tick overflow",e);}
            if(sourceIdentity==0||fromTick<0||fromTick%Year.TICKS_A_DAY!=0||toTick!=expectedTo||migrationIdentity==0||runoffAuthority==0
                    ||runoffCreditedThroughTick!=fromTick||runoffStateFingerprint==0||clockAuthority==0
                    ||forcingSourceIdentity==0||canopyAuthority==0||preparedIdentity==0)
                throw new IllegalArgumentException("invalid full snow day install receipt");
        }
    }
    private record Raw(int schema,boolean installed,long sourceIdentity,long fromTick,long toTick,long migrationIdentity,
                       long runoffAuthority,long runoffCreditedThroughTick,long runoffStateFingerprint,long clockAuthority,
                       long forcingSourceIdentity,long canopyAuthority,long preparedIdentity,long meltDigest) {}
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),Codec.BOOL.fieldOf("installed").forGetter(Raw::installed),
            Codec.LONG.fieldOf("source_identity").forGetter(Raw::sourceIdentity),Codec.LONG.fieldOf("from_tick").forGetter(Raw::fromTick),
            Codec.LONG.fieldOf("to_tick").forGetter(Raw::toTick),Codec.LONG.fieldOf("migration_identity").forGetter(Raw::migrationIdentity),
            Codec.LONG.fieldOf("runoff_authority").forGetter(Raw::runoffAuthority),
            Codec.LONG.fieldOf("runoff_credited_through_tick").forGetter(Raw::runoffCreditedThroughTick),
            Codec.LONG.fieldOf("runoff_state_fingerprint").forGetter(Raw::runoffStateFingerprint),
            Codec.LONG.fieldOf("clock_authority").forGetter(Raw::clockAuthority),
            Codec.LONG.fieldOf("forcing_source_identity").forGetter(Raw::forcingSourceIdentity),
            Codec.LONG.fieldOf("canopy_authority").forGetter(Raw::canopyAuthority),
            Codec.LONG.fieldOf("prepared_identity").forGetter(Raw::preparedIdentity),
            Codec.LONG.fieldOf("melt_digest").forGetter(Raw::meltDigest)).apply(i,Raw::new));
    public static final Codec<SurfaceFullSnowDayInstallSavedData> CODEC=RAW_CODEC.flatXmap(
            SurfaceFullSnowDayInstallSavedData::decode,data->DataResult.success(data.raw()));
    public static final SavedDataType<SurfaceFullSnowDayInstallSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_full_snow_day_install"),
            SurfaceFullSnowDayInstallSavedData::new,CODEC,DataFixTypes.LEVEL);

    private Receipt receipt;
    public SurfaceFullSnowDayInstallSavedData() {}
    private SurfaceFullSnowDayInstallSavedData(Receipt receipt){this.receipt=receipt;}
    boolean installed(){return receipt!=null;}

    void install(SurfaceSnowMigrationJournalSavedData journal,SnowRunoffBridge.State current,
                 SurfaceFullSnowDayRuntime.Prepared prepared) {
        if(receipt!=null||journal==null||!journal.fullOwnerActive()||current==null||prepared==null
                ||prepared.bridgeReference()!=current||prepared.daily().day().snow().initial()!=current.snow())
            throw new IllegalArgumentException("full snow day cannot install");
        receipt=receipt(current,prepared);setDirty();
    }

    /** O(1) replay guard. Full routing must still install an atomic river pending-day receipt separately. */
    SnowRunoffBridge.PreparedDay ready(SurfaceSnowMigrationJournalSavedData journal,
                                       SnowRunoffBridge.State current,
                                       SurfaceFullSnowDayRuntime.Prepared replay) {
        if(receipt==null||journal==null||!journal.fullOwnerActive()||current==null||replay==null
                ||replay.bridgeReference()!=current||replay.daily().day().snow().initial()!=current.snow()
                ||!receipt.equals(receipt(current,replay)))
            throw new IllegalArgumentException("full snow day metadata is missing or inexact");
        return replay.daily().day();
    }

    /** Clears metadata only after the authoritative river state has finalized its exact day. */
    void retireFinalized(SurfaceSnowMigrationJournalSavedData journal,SurfaceRiverFlowSavedData river) {
        if(receipt==null||journal==null||!journal.fullOwnerActive()||river==null
                ||river.pendingSnowMelt().isPresent()||river.snowRunoffBridge().isEmpty())
            throw new IllegalArgumentException("full snow day receipt cannot retire");
        var current=river.snowRunoffBridge().orElseThrow();
        if(current.snow().source().identity()!=receipt.sourceIdentity()||current.snow().nextWeatherTick()!=receipt.toTick()
                ||current.migrationIdentity()!=receipt.migrationIdentity()||current.runoffAuthority()!=receipt.runoffAuthority()
                ||current.runoffCreditedThroughTick()!=receipt.toTick()||river.snapshot().tick()!=receipt.toTick()
                ||current.runoffStateFingerprint()!=SnowRunoffBridge.riverStateFingerprint(river.graphFingerprint(),river.snapshot()))
            throw new IllegalArgumentException("river has not finalized the installed full snow day");
        receipt=null;setDirty();
    }

    private static Receipt receipt(SnowRunoffBridge.State current,SurfaceFullSnowDayRuntime.Prepared prepared) {
        var capture=prepared.capture();var day=prepared.daily().day();
        return new Receipt(day.sourceIdentity(),day.fromTick(),day.toTick(),current.migrationIdentity(),
                current.runoffAuthority(),current.runoffCreditedThroughTick(),current.runoffStateFingerprint(),
                clockIdentity(capture),capture.forcingSourceIdentity(),canopyIdentity(capture),prepared.daily().identity(),day.meltDigest());
    }
    private static long clockIdentity(SurfaceFullSnowDayRuntime.Capture capture) {
        var source=capture.clockSource();long hash=Noise.mix(capture.clockPolicyId()^source.worldInstanceId()
                ^Long.rotateLeft(source.dimensionInstanceId(),11)^Long.rotateLeft(source.modelFingerprint(),29)^source.modelGeneration());
        return hash==0?1:hash;
    }
    private static long canopyIdentity(SurfaceFullSnowDayRuntime.Capture capture) {
        var a=capture.canopyAuthority();long hash=0xcbf29ce484222325L;
        for(byte value:a.sourceId().getBytes(StandardCharsets.UTF_8))hash=(hash^(value&255))*0x100000001b3L;
        hash=(hash^a.modelFingerprint())*0x100000001b3L;hash=(hash^a.forcingPolicyId())*0x100000001b3L;
        hash=(hash^capture.dayStart())*0x100000001b3L;hash=Noise.mix(hash);return hash==0?1:hash;
    }
    private Raw raw() {
        if(receipt==null)return new Raw(SCHEMA,false,0,0,0,0,0,0,0,0,0,0,0,0);
        return new Raw(SCHEMA,true,receipt.sourceIdentity(),receipt.fromTick(),receipt.toTick(),receipt.migrationIdentity(),
                receipt.runoffAuthority(),receipt.runoffCreditedThroughTick(),receipt.runoffStateFingerprint(),receipt.clockAuthority(),
                receipt.forcingSourceIdentity(),receipt.canopyAuthority(),receipt.preparedIdentity(),receipt.meltDigest());
    }
    private static DataResult<SurfaceFullSnowDayInstallSavedData> decode(Raw raw) {
        try {
            if(raw.schema()!=SCHEMA)return DataResult.error(()->"unsupported full snow day install schema "+raw.schema());
            if(!raw.installed()) {
                if(raw.sourceIdentity()!=0||raw.fromTick()!=0||raw.toTick()!=0||raw.migrationIdentity()!=0||raw.runoffAuthority()!=0
                        ||raw.runoffCreditedThroughTick()!=0||raw.runoffStateFingerprint()!=0||raw.clockAuthority()!=0
                        ||raw.forcingSourceIdentity()!=0||raw.canopyAuthority()!=0||raw.preparedIdentity()!=0||raw.meltDigest()!=0)
                    throw new IllegalArgumentException("empty full snow day install carries state");
                return DataResult.success(new SurfaceFullSnowDayInstallSavedData());
            }
            return DataResult.success(new SurfaceFullSnowDayInstallSavedData(new Receipt(raw.sourceIdentity(),raw.fromTick(),raw.toTick(),
                    raw.migrationIdentity(),raw.runoffAuthority(),raw.runoffCreditedThroughTick(),raw.runoffStateFingerprint(),
                    raw.clockAuthority(),raw.forcingSourceIdentity(),raw.canopyAuthority(),raw.preparedIdentity(),raw.meltDigest())));
        } catch(IllegalArgumentException e){return DataResult.error(()->"invalid full snow day install: "+e.getMessage());}
    }
}
