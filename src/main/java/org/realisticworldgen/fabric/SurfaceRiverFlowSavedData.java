package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.RiverVolumeRouter;
import org.realisticworldgen.planet.FullFieldCanopyRunoffDay;
import org.realisticworldgen.planet.FullFieldCanopyRunoffSlice;
import org.realisticworldgen.planet.HydrologySliceRecord;
import org.realisticworldgen.planet.SnowRunoffBridge;
import org.realisticworldgen.planet.SnowMeltRoutingLedger;
import org.realisticworldgen.planet.SurfaceRiverEffectIntent;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Arrays;

/**
 * Durable, chunk-independent volume ledger for one level's surface-river graph.
 *
 * <p>Schema {@link #SCHEMA} (6) is the day payload and stays the one WRITTEN while the level's precipitation router has no
 * LEDGER segment, so an un-switched world keeps its bytes and the pre-P3 jar can still read it. Schema
 * {@link #SLICE_SCHEMA} (7) replaces the canopy-day blob, the snow bridge and the pending melt by one
 * {@link HydrologySliceRecord} (with explicit {@code routeFrom}/{@code routeTo}); it is written only after
 * {@link #installSlice} marked a LEDGER segment or installed a record that schema 6 cannot hold. Every decoder reads both:
 * a schema-6 payload is viewed as the day-long record with its route span set to the day itself ({@link #sliceRecord()}).
 */
public final class SurfaceRiverFlowSavedData extends SavedData {
    public static final int SCHEMA=6;
    public static final int SLICE_SCHEMA=7;

    private record RawReach(long id,double storage) {}
    private record Raw(int schema,long graphFingerprint,long tick,List<RawReach> reaches,
                       Optional<ByteBuffer> canopyDay,Optional<ByteBuffer> snowRunoffBridge,
                       Optional<ByteBuffer> pendingSnowMelt,Optional<ByteBuffer> riverEffectIntent,
                       long riverEffectAcknowledged,Optional<ByteBuffer> hydrologySlice) {}

    private static final Codec<RawReach> REACH_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("id").forGetter(RawReach::id),
            Codec.DOUBLE.fieldOf("storage").forGetter(RawReach::storage)
    ).apply(i,RawReach::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            Codec.LONG.fieldOf("graph_fingerprint").forGetter(Raw::graphFingerprint),
            Codec.LONG.fieldOf("tick").forGetter(Raw::tick),
            REACH_CODEC.listOf().fieldOf("reaches").forGetter(Raw::reaches),
            Codec.BYTE_BUFFER.optionalFieldOf("canopy_day").forGetter(Raw::canopyDay),
            Codec.BYTE_BUFFER.optionalFieldOf("snow_runoff_bridge").forGetter(Raw::snowRunoffBridge),
            Codec.BYTE_BUFFER.optionalFieldOf("pending_snow_melt").forGetter(Raw::pendingSnowMelt),
            Codec.BYTE_BUFFER.optionalFieldOf("river_effect_intent").forGetter(Raw::riverEffectIntent),
            Codec.LONG.optionalFieldOf("river_effect_acknowledged",0L).forGetter(Raw::riverEffectAcknowledged),
            Codec.BYTE_BUFFER.optionalFieldOf("hydrology_slice").forGetter(Raw::hydrologySlice)
    ).apply(i,Raw::new));

    public static final Codec<SurfaceRiverFlowSavedData> CODEC=RAW_CODEC.flatXmap(SurfaceRiverFlowSavedData::decode,
            data->DataResult.success(data.raw()));
    public static final SavedDataType<SurfaceRiverFlowSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_river_flow"),
            SurfaceRiverFlowSavedData::new,CODEC,DataFixTypes.LEVEL);

    private long graphFingerprint;
    private RiverVolumeRouter.Snapshot snapshot;
    private record Validation(RiverVolumeRouter router,RiverVolumeRouter.Snapshot value) {}
    private transient Validation validation;
    private byte[] canopyDay;
    private SnowRunoffBridge.State snowRunoffBridge;
    private SnowMeltRoutingLedger.State pendingSnowMelt;
    private SurfaceRiverEffectIntent.Intent riverEffectIntent;
    private long riverEffectAcknowledged;
    private boolean riverEffectInstalledInProcess;
    private boolean persistedCodecOrigin;
    private long canopyCheckpointIdentity;
    /** Schema 7 state: the held immutable record (never encoded before a save), and the LEDGER-segment write marker. */
    private HydrologySliceRecord slice;
    private boolean ledgerSegment;
    private byte[] sliceCanopyBytes;

    public SurfaceRiverFlowSavedData(){this(0,new RiverVolumeRouter.Snapshot(0,Map.of()),null,null);}
    private SurfaceRiverFlowSavedData(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,byte[] canopyDay,
                                      SnowRunoffBridge.State snowRunoffBridge) {
        this(graphFingerprint,snapshot,canopyDay,snowRunoffBridge,null);
    }
    private SurfaceRiverFlowSavedData(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,byte[] canopyDay,
                                      SnowRunoffBridge.State snowRunoffBridge,SnowMeltRoutingLedger.State pendingSnowMelt) {
        this.graphFingerprint=graphFingerprint;this.snapshot=snapshot;this.canopyDay=canopyDay==null?null:canopyDay.clone();
        this.snowRunoffBridge=snowRunoffBridge;this.pendingSnowMelt=pendingSnowMelt;
        this.canopyCheckpointIdentity=checkpointIdentity(this.canopyDay);
    }

    public long graphFingerprint(){return graphFingerprint;}
    public RiverVolumeRouter.Snapshot snapshot(){return snapshot;}
    /** Both the router graph and the snapshot are immutable. Snapshot's constructor
     *  already copies and sorts the storage, so after a successful graph check
     *  the saved value itself is canonical. Never reuse a check across routers,
     *  ledger writes or loads. The caller still checks authority and time on every tick. */
    RiverVolumeRouter.Snapshot validatedSnapshot(RiverVolumeRouter router) {
        if(router==null)throw new IllegalArgumentException("missing surface-river router");
        if(validation==null||validation.router()!=router||validation.value()!=snapshot) {
            router.restore(snapshot);
            validation=new Validation(router,snapshot);
        }
        return snapshot;
    }
    public boolean hasCanopyDay(){return canopyDay!=null||slice!=null;}
    public byte[] canopyDay(){
        if(slice!=null)return canopyBytesOfSlice().clone();
        return canopyDay==null?null:canopyDay.clone();
    }
    public Optional<SnowRunoffBridge.State> snowRunoffBridge(){return Optional.ofNullable(bridgeState());}
    public Optional<SnowMeltRoutingLedger.State> pendingSnowMelt(){return Optional.ofNullable(pendingState());}
    /** The installed schema-7 record, if any (never a derived view; see {@link #sliceRecord()} for that). */
    public Optional<HydrologySliceRecord> slice(){return Optional.ofNullable(slice);}
    /** True once a LEDGER segment owns this ledger: the encoder then writes schema 7 and no longer schema 6. */
    public boolean ledgerSegment(){return ledgerSegment;}
    /**
     * The hydrology slice this ledger holds: the installed record, or for a schema-6 world the day-long record built
     * from its canopy day, bridge and pending melt with {@code routeFrom} and {@code routeTo} set to the day itself.
     * The snapshot cursor says how much of that span is already routed.
     */
    public Optional<HydrologySliceRecord> sliceRecord() {
        if(slice!=null)return Optional.of(slice);
        if(canopyDay==null)return Optional.empty();
        return Optional.of(HydrologySliceRecord.ofDay(FullFieldCanopyRunoffSlice.decode(canopyDay),snowRunoffBridge,pendingSnowMelt));
    }
    private SnowRunoffBridge.State bridgeState(){return slice!=null?slice.bridge():snowRunoffBridge;}
    private SnowMeltRoutingLedger.State pendingState(){return slice!=null?slice.pending():pendingSnowMelt;}
    private byte[] canopyBytesOfSlice() {
        if(sliceCanopyBytes==null){sliceCanopyBytes=FullFieldCanopyRunoffSlice.encode(slice.canopy());
            canopyCheckpointIdentity=checkpointIdentity(sliceCanopyBytes);}
        return sliceCanopyBytes;
    }
    private void requireDayMode() {
        if(slice!=null||ledgerSegment)
            throw new IllegalStateException("a hydrology-slice record owns this checkpoint; use the slice installation");
    }
    public Optional<SurfaceRiverEffectIntent.Intent> riverEffectIntent(){return Optional.ofNullable(riverEffectIntent);}
    public boolean riverEffectAcknowledged(){return riverEffectIntent!=null&&riverEffectAcknowledged==riverEffectIntent.identity();}
    boolean riverEffectInstalledInProcess(){return riverEffectIntent!=null&&riverEffectInstalledInProcess;}
    boolean persistedCodecOrigin(){return persistedCodecOrigin;}
    long canopyCheckpointIdentity(){if(slice!=null)canopyBytesOfSlice();return canopyCheckpointIdentity;}
    private void changed(){validation=null;persistedCodecOrigin=false;setDirty();}

    /** Replaces the complete ledger only after routing has returned a validated, conservative snapshot. */
    public void set(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot) {
        if(snapshot==null)throw new IllegalArgumentException("missing surface-river snapshot");
        if(bridgeState()!=null)throw new IllegalStateException("combined snow-runoff authority requires an atomic update");
        if(this.graphFingerprint!=graphFingerprint){canopyDay=null;canopyCheckpointIdentity=0;slice=null;sliceCanopyBytes=null;}
        if(slice!=null) {
            if(snapshot.tick()<slice.routeFrom()||snapshot.tick()>slice.routeTo())
                throw new IllegalArgumentException("river cursor is outside the hydrology slice route span");
        } else if(canopyDay!=null) {
            var checkpoint=FullFieldCanopyRunoffDay.decode(canopyDay);
            long end=checkpoint.dayStart()+org.realisticworldgen.planet.Year.TICKS_A_DAY;
            if(snapshot.tick()<checkpoint.dayStart()||snapshot.tick()>end)
                throw new IllegalArgumentException("river cursor is outside prepared canopy day");
        }
        this.graphFingerprint=graphFingerprint;this.snapshot=snapshot;changed();
    }

    /** Atomically advances routed storage and the matching accepted snow-melt receipt. */
    public void setCombined(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,SnowRunoffBridge.State bridge) {
        requireDayMode();
        validateCombined(graphFingerprint,snapshot,bridge);
        validateCanopyCursor(snapshot,canopyDay);
        if(pendingSnowMelt!=null||snowRunoffBridge!=null
                &&(snapshot.tick()!=this.snapshot.tick()||bridge!=snowRunoffBridge))
            throw new IllegalArgumentException("combined snow runoff needs its exact migration or pending-day finalizer");
        this.graphFingerprint=graphFingerprint;this.snapshot=snapshot;this.snowRunoffBridge=bridge;changed();
    }

    /** Installs a reproducible pending melt day at the exact snow/river/canopy cursor. */
    public SnowMeltRoutingLedger.State prepareSnowMeltDay(long graphFingerprint,RiverVolumeRouter.Snapshot current,
                                                          SnowRunoffBridge.PreparedDay prepared,long runoffFieldDigest) {
        return prepareSnowMeltDay(graphFingerprint,current,prepared,runoffFieldDigest,
                org.realisticworldgen.planet.PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
    }

    /** Installs a reproducible pending melt day with the exact wind-transport policy used to prepare it. */
    public SnowMeltRoutingLedger.State prepareSnowMeltDay(long graphFingerprint,RiverVolumeRouter.Snapshot current,
                                                          SnowRunoffBridge.PreparedDay prepared,long runoffFieldDigest,
                                                          int windPolicy) {
        requireDayMode();
        if(this.graphFingerprint!=graphFingerprint||!this.snapshot.equals(current)||this.pendingSnowMelt!=null
                ||riverEffectIntent!=null&&!riverEffectAcknowledged())
            throw new IllegalArgumentException("pending snow-melt day does not own current river cursor");
        validateCombined(graphFingerprint,current,snowRunoffBridge);
        if(prepared==null||prepared.snow().initial()!=snowRunoffBridge.snow()
                ||prepared.fromTick()!=current.tick()
                ||prepared.sourceIdentity()!=snowRunoffBridge.snow().source().identity())
            throw new IllegalArgumentException("prepared snow does not own the persisted physical day");
        var pending=SnowMeltRoutingLedger.begin(prepared,runoffFieldDigest,graphFingerprint,
                snowRunoffBridge.runoffStateFingerprint(),windPolicy);
        validatePending(graphFingerprint,current,canopyDay,snowRunoffBridge,pending);
        this.pendingSnowMelt=pending;changed();return pending;
    }

    /** Advances the river snapshot and its exact pending melt cursor in one SavedData update. */
    public void advanceSnowMeltDay(long graphFingerprint,RiverVolumeRouter.Snapshot next,
                                   SnowMeltRoutingLedger.State pending) {
        advanceSnowMeltDay(graphFingerprint,next,pending,null);
    }

    /** Atomically stores the post-route snapshot, snow cursor, and its still-unpublished deterministic effect. */
    public void advanceSnowMeltDay(long graphFingerprint,RiverVolumeRouter.Snapshot next,
                                   SnowMeltRoutingLedger.State pending,SurfaceRiverEffectIntent.Intent effectIntent) {
        requireDayMode();
        var old=this.pendingSnowMelt;
        if(this.graphFingerprint!=graphFingerprint||old==null||pending==null||old.complete()
                ||riverEffectIntent!=null&&(riverEffectAcknowledged!=riverEffectIntent.identity()
                    ||!riverEffectInstalledInProcess||effectIntent==null))
            throw new IllegalArgumentException("pending snow-melt advance is stale or incompatible");
        var expected=SnowMeltRoutingLedger.advance(old,old.creditedThroughTick(),pending.creditedThroughTick(),
                old.runoffFieldDigest(),old.currentRiverStateFingerprint(),
                SnowRunoffBridge.riverStateFingerprint(graphFingerprint,next));
        if(!expected.equals(pending))
            throw new IllegalArgumentException("pending snow-melt advance did not follow the persisted route");
        validatePending(graphFingerprint,next,canopyDay,snowRunoffBridge,pending);
        if(effectIntent!=null)validateEffectIntent(graphFingerprint,old,pending,effectIntent);
        this.snapshot=next;this.pendingSnowMelt=pending;this.riverEffectIntent=effectIntent;
        this.riverEffectAcknowledged=0;this.riverEffectInstalledInProcess=false;changed();
    }

    /** Records only that the exact retained assignment was installed in this process; it is not a disk-save receipt. */
    public void acknowledgeRiverCurrentIntent(SurfaceRiverFlowService.CurrentInstallAcknowledgement acknowledgement) {
        if(acknowledgement==null||!acknowledgement.inMemoryOnly()||riverEffectIntent==null
                ||acknowledgement.intentIdentity()!=riverEffectIntent.identity()
                ||acknowledgement.packetRevision()!=riverEffectIntent.identity()
                ||acknowledgement.throughTick()!=riverEffectIntent.toTick()
                ||acknowledgement.riverFingerprint()!=riverEffectIntent.toRiverFingerprint())
            throw new IllegalArgumentException("river current acknowledgement differs from retained intent");
        riverEffectAcknowledged=riverEffectIntent.identity();riverEffectInstalledInProcess=true;changed();
    }

    /** Finalizes the full snow day in memory after its last routed step and exact melt digest agree. */
    public void finalizeSnowMeltDay(long graphFingerprint,RiverVolumeRouter.Snapshot current,
                                    SnowRunoffBridge.PreparedDay prepared) {
        finalizeSnowMeltDay(graphFingerprint,current,prepared,
                org.realisticworldgen.planet.PlanetBlowingSnowForcing.LEGACY_CALM_POLICY);
    }

    /** Finalizes only the exact thermal and wind-transport policy retained by the pending ledger. */
    public void finalizeSnowMeltDay(long graphFingerprint,RiverVolumeRouter.Snapshot current,
                                    SnowRunoffBridge.PreparedDay prepared,int windPolicy) {
        requireDayMode();
        if(this.graphFingerprint!=graphFingerprint||!this.snapshot.equals(current)||pendingSnowMelt==null
                ||!pendingSnowMelt.complete()||snowRunoffBridge==null
                ||pendingSnowMelt.windPolicy()!=windPolicy
                ||riverEffectIntent!=null&&(!riverEffectAcknowledged()||!riverEffectInstalledInProcess))
            throw new IllegalArgumentException("no complete snow-melt routing day owns this cursor");
        var receipt=SnowMeltRoutingLedger.finish(pendingSnowMelt,prepared);
        var next=SnowRunoffBridge.commit(snowRunoffBridge,prepared,receipt);
        validateCombined(graphFingerprint,current,next);
        validateCanopyCursor(current,canopyDay);
        this.snowRunoffBridge=next;this.pendingSnowMelt=null;changed();
    }

    /** Installs prepared-day metadata at the exact current river day boundary. */
    public void prepareCanopyDay(long graphFingerprint,RiverVolumeRouter.Snapshot current,byte[] encoded) {
        requireDayMode();
        if(current==null||encoded==null||this.graphFingerprint!=graphFingerprint||!this.snapshot.equals(current)
                ||pendingSnowMelt!=null)
            throw new IllegalArgumentException("prepared canopy day does not own current river snapshot");
        var checkpoint=FullFieldCanopyRunoffDay.decode(encoded);
        if(current.tick()!=checkpoint.dayStart())
            throw new IllegalArgumentException("prepared canopy day must begin at exact river cursor");
        if(canopyDay!=null&&!Arrays.equals(canopyDay,encoded)) {
            var installed=FullFieldCanopyRunoffDay.decode(canopyDay);
            long installedEnd=installed.dayStart()+org.realisticworldgen.planet.Year.TICKS_A_DAY;
            boolean sameAuthority=installed.authority().equals(checkpoint.authority());
            boolean exactState=sameAuthority?sameState(installed.terminal(),checkpoint.previous())
                    :sameRetainedAtBoundary(installed.terminal(),checkpoint.previous());
            if(current.tick()!=installedEnd||!exactState)
                throw new IllegalArgumentException("different canopy day is already installed for river cursor");
        }
        canopyDay=encoded.clone();canopyCheckpointIdentity=checkpointIdentity(canopyDay);changed();
    }

    /**
     * Installs one hydrology-slice record atomically with the river cursor: a pointer swap, no encoding (the bytes are
     * produced only when the world saves). {@code ledgerSegment} says the router now has a LEDGER segment, which is what
     * switches the writer to schema 7; without it the record must be day-shaped so schema 6 can hold it byte for byte.
     */
    public void installSlice(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,HydrologySliceRecord record,
                             boolean ledgerSegment) {
        if(snapshot==null||record==null)throw new IllegalArgumentException("missing river snapshot or hydrology slice");
        if(!ledgerSegment&&!record.dayShaped())
            throw new IllegalArgumentException("only a day-shaped slice can be written without a LEDGER segment");
        validateSlice(graphFingerprint,snapshot,record);
        this.graphFingerprint=graphFingerprint;this.snapshot=snapshot;this.ledgerSegment=ledgerSegment;
        if(!ledgerSegment) {
            // No LEDGER segment: schema 6 holds it, so it is held exactly as schema 6 decodes it (the day fields, slice()
            // empty). Holding the record itself here would make the in-memory state differ from the reloaded one:
            // slice() present before a restart and empty after it, and the day setters refused only before it.
            this.slice=null;this.sliceCanopyBytes=null;
            this.canopyDay=FullFieldCanopyRunoffSlice.encode(record.canopy());
            this.snowRunoffBridge=record.bridge();this.pendingSnowMelt=record.pending();
            this.canopyCheckpointIdentity=checkpointIdentity(this.canopyDay);changed();return;
        }
        this.slice=record;
        this.canopyDay=null;this.snowRunoffBridge=null;this.pendingSnowMelt=null;
        this.sliceCanopyBytes=null;this.canopyCheckpointIdentity=0;changed();
    }

    /**
     * Rewrites the river identity IN PLACE, without reanchor, reset or re-preparation: used when the router switches the
     * authority a world's river is bound to (the water, the cursor and the held record are all kept).
     */
    public void rebindGraph(long from,long to) {
        if(to==0||this.graphFingerprint!=from)throw new IllegalArgumentException("river identity differs from the rebind source");
        if(from==to)return;
        this.graphFingerprint=to;changed();
    }

    private static void validateSlice(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,HydrologySliceRecord record) {
        if(snapshot.tick()<record.routeFrom()||snapshot.tick()>record.routeTo())
            throw new IllegalArgumentException("river cursor is outside the hydrology slice route span");
        var canopy=record.canopy();
        if(record.pending()!=null)
            validatePending(graphFingerprint,snapshot,canopy.sliceStart(),canopy.cellCount(),record.bridge(),record.pending());
        else if(record.bridge()!=null)validateCombined(graphFingerprint,snapshot,record.bridge());
    }

    private Raw raw() {
        if(slice!=null&&(ledgerSegment||!slice.dayShaped()))
            return new Raw(SLICE_SCHEMA,graphFingerprint,snapshot.tick(),reachList(),Optional.empty(),Optional.empty(),
                    Optional.empty(),intentBytes(),riverEffectAcknowledged,
                    Optional.of(ByteBuffer.wrap(slice.encode()).asReadOnlyBuffer()));
        if(slice==null&&ledgerSegment)
            return new Raw(SLICE_SCHEMA,graphFingerprint,snapshot.tick(),reachList(),Optional.empty(),Optional.empty(),
                    Optional.empty(),intentBytes(),riverEffectAcknowledged,Optional.empty());
        // Day payload: held fields, or the day-shaped record rendered in exactly the bytes today's code writes.
        byte[] canopyBytes=slice!=null?FullFieldCanopyRunoffSlice.encode(slice.canopy()):canopyDay;
        var bridgeState=bridgeState();var pendingState=pendingState();
        Optional<ByteBuffer> bridge=Optional.empty();
        if(bridgeState!=null)try {
            bridge=Optional.of(ByteBuffer.wrap(SnowRunoffBridge.encode(bridgeState)).asReadOnlyBuffer());
        } catch(IOException e) {throw new IllegalStateException("could not encode snow-runoff bridge",e);}
        Optional<ByteBuffer> pending=Optional.empty();
        if(pendingState!=null)try {
            pending=Optional.of(ByteBuffer.wrap(SnowMeltRoutingLedger.encode(pendingState)).asReadOnlyBuffer());
        } catch(IOException e) {throw new IllegalStateException("could not encode pending snow-melt day",e);}
        return new Raw(SCHEMA,graphFingerprint,snapshot.tick(),reachList(),
                Optional.ofNullable(canopyBytes).map(bytes->ByteBuffer.wrap(bytes.clone()).asReadOnlyBuffer()),bridge,pending,
                intentBytes(),riverEffectAcknowledged,Optional.empty());
    }

    private List<RawReach> reachList() {
        return snapshot.storage().entrySet().stream().map(e->new RawReach(e.getKey(),e.getValue())).toList();
    }

    private Optional<ByteBuffer> intentBytes() {
        return Optional.ofNullable(riverEffectIntent).map(intent->ByteBuffer.wrap(SurfaceRiverEffectIntent.encode(intent)).asReadOnlyBuffer());
    }

    private static DataResult<SurfaceRiverFlowSavedData> decode(Raw raw) {
        try {
            if(raw.schema()<1||raw.schema()>SLICE_SCHEMA)
                return DataResult.error(()->"unsupported surface-river flow schema "+raw.schema());
            if(raw.schema()==SLICE_SCHEMA)return decodeSlice(raw);
            if(raw.hydrologySlice().isPresent())
                throw new IllegalArgumentException("day schema carries a hydrology slice");
            if(raw.schema()==1&&(raw.canopyDay().isPresent()||raw.snowRunoffBridge().isPresent()
                    ||raw.pendingSnowMelt().isPresent()))
                throw new IllegalArgumentException("schema 1 carries day checkpoint");
            if(raw.schema()==2&&(raw.snowRunoffBridge().isPresent()||raw.pendingSnowMelt().isPresent()))
                throw new IllegalArgumentException("schema 2 carries snow-runoff checkpoint");
            if(raw.schema()==3&&raw.pendingSnowMelt().isPresent())
                throw new IllegalArgumentException("schema 3 carries pending snow-melt checkpoint");
            if(raw.schema()<5&&raw.riverEffectIntent().isPresent())
                throw new IllegalArgumentException("old schema carries river effect intent");
            if(raw.schema()<6&&raw.riverEffectAcknowledged()!=0)
                throw new IllegalArgumentException("old schema carries river effect acknowledgement");
            var storage=new LinkedHashMap<Long,Double>();
            for(var reach:raw.reaches()) {
                if(reach.id()<0||!Double.isFinite(reach.storage())||reach.storage()<0
                        ||storage.putIfAbsent(reach.id(),reach.storage())!=null)
                    throw new IllegalArgumentException("invalid or duplicate reach "+reach.id());
            }
            byte[] canopy=null;
            if(raw.canopyDay().isPresent()) {
                var buffer=raw.canopyDay().get().duplicate();
                if(buffer.remaining()>FullFieldCanopyRunoffDay.MAX_CHECKPOINT_BYTES)
                    throw new IllegalArgumentException("saved canopy day exceeds byte bound");
                canopy=new byte[buffer.remaining()];buffer.get(canopy);
                var checkpoint=FullFieldCanopyRunoffDay.decode(canopy);
            }
            var snapshot=new RiverVolumeRouter.Snapshot(raw.tick(),storage);
            validateCanopyCursor(snapshot,canopy);
            SnowRunoffBridge.State bridge=null;
            if(raw.snowRunoffBridge().isPresent()) {
                var buffer=raw.snowRunoffBridge().orElseThrow().duplicate();
                if(buffer.remaining()>SnowRunoffBridge.MAX_ENCODED_BYTES)
                    throw new IllegalArgumentException("snow-runoff bridge exceeds byte bound");
                byte[] bytes=new byte[buffer.remaining()];buffer.get(bytes);bridge=SnowRunoffBridge.decode(bytes);
            }
            SnowMeltRoutingLedger.State pending=null;
            if(raw.pendingSnowMelt().isPresent()) {
                var buffer=raw.pendingSnowMelt().orElseThrow().duplicate();
                if(buffer.remaining()!=96)throw new IllegalArgumentException("pending snow-melt checkpoint length mismatch");
                byte[] bytes=new byte[buffer.remaining()];buffer.get(bytes);pending=SnowMeltRoutingLedger.decode(bytes);
                validatePending(raw.graphFingerprint(),snapshot,canopy,bridge,pending);
            } else if(bridge!=null)validateCombined(raw.graphFingerprint(),snapshot,bridge);
            var decoded=new SurfaceRiverFlowSavedData(raw.graphFingerprint(),snapshot,canopy,bridge,pending);
            if(raw.riverEffectIntent().isPresent()) {
                var buffer=raw.riverEffectIntent().orElseThrow().duplicate();
                if(buffer.remaining()>SurfaceRiverEffectIntent.MAX_ENCODED_BYTES)
                    throw new IllegalArgumentException("river effect intent exceeds byte bound");
                byte[] bytes=new byte[buffer.remaining()];buffer.get(bytes);
                decoded.riverEffectIntent=SurfaceRiverEffectIntent.decode(bytes);
                if(decoded.riverEffectIntent.toTick()!=snapshot.tick())
                    throw new IllegalArgumentException("river effect intent differs from saved snapshot cursor");
                if(pending!=null&&decoded.riverEffectIntent.authority().dayStart()==pending.dayStart())
                    validateEffectIntent(raw.graphFingerprint(),null,pending,decoded.riverEffectIntent);
                else validateFinalizedEffectIntent(raw.graphFingerprint(),snapshot,bridge,pending,
                        decoded.riverEffectIntent);
            }
            if(raw.riverEffectAcknowledged()!=0&&(decoded.riverEffectIntent==null
                    ||raw.riverEffectAcknowledged()!=decoded.riverEffectIntent.identity()))
                throw new IllegalArgumentException("river effect acknowledgement lacks exact retained intent");
            decoded.riverEffectAcknowledged=raw.riverEffectAcknowledged();
            decoded.persistedCodecOrigin=true;return DataResult.success(decoded);
        } catch(IllegalArgumentException|IOException e) {
            return DataResult.error(()->"invalid surface-river flow data: "+e.getMessage());
        }
    }

    /** Schema 7: one hydrology-slice record replaces the canopy-day blob, the snow bridge and the pending melt. */
    private static DataResult<SurfaceRiverFlowSavedData> decodeSlice(Raw raw) {
        if(raw.canopyDay().isPresent()||raw.snowRunoffBridge().isPresent()||raw.pendingSnowMelt().isPresent())
            throw new IllegalArgumentException("schema 7 carries day checkpoints beside its hydrology slice");
        var storage=new LinkedHashMap<Long,Double>();
        for(var reach:raw.reaches()) {
            if(reach.id()<0||!Double.isFinite(reach.storage())||reach.storage()<0
                    ||storage.putIfAbsent(reach.id(),reach.storage())!=null)
                throw new IllegalArgumentException("invalid or duplicate reach "+reach.id());
        }
        var snapshot=new RiverVolumeRouter.Snapshot(raw.tick(),storage);
        HydrologySliceRecord record=null;
        if(raw.hydrologySlice().isPresent()) {
            var buffer=raw.hydrologySlice().get().duplicate();
            if(buffer.remaining()>HydrologySliceRecord.MAX_ENCODED_BYTES)
                throw new IllegalArgumentException("saved hydrology slice exceeds byte bound");
            byte[] bytes=new byte[buffer.remaining()];buffer.get(bytes);
            record=HydrologySliceRecord.decode(bytes);
            validateSlice(raw.graphFingerprint(),snapshot,record);
        }
        var decoded=new SurfaceRiverFlowSavedData(raw.graphFingerprint(),snapshot,null,null,null);
        decoded.slice=record;decoded.ledgerSegment=true;
        var bridge=record==null?null:record.bridge();var pending=record==null?null:record.pending();
        if(raw.riverEffectIntent().isPresent()) {
            var buffer=raw.riverEffectIntent().orElseThrow().duplicate();
            if(buffer.remaining()>SurfaceRiverEffectIntent.MAX_ENCODED_BYTES)
                throw new IllegalArgumentException("river effect intent exceeds byte bound");
            byte[] bytes=new byte[buffer.remaining()];buffer.get(bytes);
            decoded.riverEffectIntent=SurfaceRiverEffectIntent.decode(bytes);
            if(decoded.riverEffectIntent.toTick()!=snapshot.tick())
                throw new IllegalArgumentException("river effect intent differs from saved snapshot cursor");
            if(pending!=null&&decoded.riverEffectIntent.authority().dayStart()==pending.dayStart())
                validateEffectIntent(raw.graphFingerprint(),null,pending,decoded.riverEffectIntent);
            else validateFinalizedEffectIntent(raw.graphFingerprint(),snapshot,bridge,pending,decoded.riverEffectIntent);
        }
        if(raw.riverEffectAcknowledged()!=0&&(decoded.riverEffectIntent==null
                ||raw.riverEffectAcknowledged()!=decoded.riverEffectIntent.identity()))
            throw new IllegalArgumentException("river effect acknowledgement lacks exact retained intent");
        decoded.riverEffectAcknowledged=raw.riverEffectAcknowledged();
        decoded.persistedCodecOrigin=true;return DataResult.success(decoded);
    }

    private static void validateCombined(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,
                                         SnowRunoffBridge.State bridge) {
        if(snapshot==null||bridge==null||bridge.runoffAuthority()!=graphFingerprint
                ||snapshot.tick()!=bridge.runoffCreditedThroughTick()
                ||bridge.runoffStateFingerprint()!=SnowRunoffBridge.riverStateFingerprint(graphFingerprint,snapshot))
            throw new IllegalArgumentException("combined snow and runoff checkpoints do not match");
    }

    static long checkpointIdentity(byte[] encoded) {
        if(encoded==null)return 0;long hash=0xcbf29ce484222325L;
        for(byte value:encoded)hash=(hash^(value&255))*0x100000001b3L;return hash==0?1:hash;
    }

    private static void validatePending(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,byte[] canopy,
                                        SnowRunoffBridge.State bridge,SnowMeltRoutingLedger.State pending) {
        if(canopy==null)throw new IllegalArgumentException("pending snow-melt and routed snapshot do not match");
        var prepared=FullFieldCanopyRunoffDay.decode(canopy);
        validatePending(graphFingerprint,snapshot,prepared.dayStart(),prepared.cellCount(),bridge,pending);
    }

    private static void validatePending(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,long canopyStart,
                                        int canopyCells,SnowRunoffBridge.State bridge,SnowMeltRoutingLedger.State pending) {
        if(snapshot==null||bridge==null||pending==null
                ||pending.runoffAuthority()!=graphFingerprint
                ||pending.sourceIdentity()!=bridge.snow().source().identity()
                ||pending.dayStart()!=bridge.snow().nextWeatherTick()
                ||pending.startingRiverStateFingerprint()!=bridge.runoffStateFingerprint()
                ||bridge.runoffCreditedThroughTick()!=pending.dayStart()
                ||pending.creditedThroughTick()!=snapshot.tick()
                ||pending.currentRiverStateFingerprint()!=SnowRunoffBridge.riverStateFingerprint(graphFingerprint,snapshot))
            throw new IllegalArgumentException("pending snow-melt and routed snapshot do not match");
        if(canopyStart!=pending.dayStart()||canopyCells!=bridge.snow().cells())
            throw new IllegalArgumentException("pending snow-melt and canopy day do not match");
    }

    private static void validateCanopyCursor(RiverVolumeRouter.Snapshot snapshot,byte[] encoded) {
        if(encoded==null)return;
        var checkpoint=FullFieldCanopyRunoffDay.decode(encoded);
        long end=checkpoint.dayStart()+org.realisticworldgen.planet.Year.TICKS_A_DAY;
        if(snapshot.tick()<checkpoint.dayStart()||snapshot.tick()>end)
            throw new IllegalArgumentException("river cursor is outside prepared canopy day");
    }

    private static void validateEffectIntent(long graphFingerprint,SnowMeltRoutingLedger.State before,
                                             SnowMeltRoutingLedger.State after,SurfaceRiverEffectIntent.Intent intent) {
        var authority=intent.authority();
        if(authority.graphFingerprint()!=graphFingerprint||authority.snowSourceIdentity()!=after.sourceIdentity()
                ||authority.dayStart()!=after.dayStart()||authority.dayEnd()!=after.dayEnd()
                ||authority.meltDigest()!=after.meltDigest()||authority.runoffFieldDigest()!=after.runoffFieldDigest()
                ||intent.toTick()!=after.creditedThroughTick()||intent.toRiverFingerprint()!=after.currentRiverStateFingerprint()
                ||before!=null&&(intent.fromTick()!=before.creditedThroughTick()
                    ||intent.fromRiverFingerprint()!=before.currentRiverStateFingerprint()))
            throw new IllegalArgumentException("river effect intent differs from pending route authority");
    }

    /** The last assignment survives finalization and the next day's uncredited pending state for restart hydration. */
    private static void validateFinalizedEffectIntent(long graphFingerprint,RiverVolumeRouter.Snapshot snapshot,
                                                       SnowRunoffBridge.State bridge,SnowMeltRoutingLedger.State pending,
                                                       SurfaceRiverEffectIntent.Intent intent) {
        if(bridge==null||intent.authority().graphFingerprint()!=graphFingerprint
                ||intent.authority().snowSourceIdentity()!=bridge.snow().source().identity()
                ||intent.authority().dayEnd()!=snapshot.tick()
                ||bridge.snow().nextWeatherTick()!=snapshot.tick()
                ||bridge.runoffStateFingerprint()!=intent.toRiverFingerprint()
                ||intent.toRiverFingerprint()!=SnowRunoffBridge.riverStateFingerprint(graphFingerprint,snapshot)
                ||pending!=null&&(pending.dayStart()!=snapshot.tick()
                    ||pending.startingRiverStateFingerprint()!=intent.toRiverFingerprint()))
            throw new IllegalArgumentException("retained river current intent differs from finalized snow day");
    }

    private static boolean sameState(org.realisticworldgen.planet.FullFieldCanopyWater.State a,
                                     org.realisticworldgen.planet.FullFieldCanopyWater.State b) {
        if(!a.sourceId().equals(b.sourceId())||a.endTick()!=b.endTick()||a.cellCount()!=b.cellCount())return false;
        for(int cell=0;cell<a.cellCount();cell++)
            if(Double.doubleToLongBits(a.retainedMm(cell))!=Double.doubleToLongBits(b.retainedMm(cell)))return false;
        return true;
    }

    private static boolean sameRetainedAtBoundary(org.realisticworldgen.planet.FullFieldCanopyWater.State a,
                                                   org.realisticworldgen.planet.FullFieldCanopyWater.State b) {
        if(a.endTick()!=b.endTick()||a.cellCount()!=b.cellCount())return false;
        for(int cell=0;cell<a.cellCount();cell++)
            if(Double.doubleToLongBits(a.retainedMm(cell))!=Double.doubleToLongBits(b.retainedMm(cell)))return false;
        return true;
    }
}
