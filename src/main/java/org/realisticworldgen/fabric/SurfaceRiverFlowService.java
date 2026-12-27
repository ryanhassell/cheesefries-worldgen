package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CanopyPreparedSliceCoordinator;
import org.realisticworldgen.planet.FullFieldCanopyRunoffSlice;
import org.realisticworldgen.planet.HydrologySliceRecord;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.RiverFlowState;
import org.realisticworldgen.planet.FullFieldCanopyRunoffDay;
import org.realisticworldgen.planet.FullFieldCanopyWater;
import org.realisticworldgen.planet.ModelCanopyForcing;
import org.realisticworldgen.planet.PhysicalPrecipitationEvents;
import org.realisticworldgen.planet.RiverVolumeRouter;
import org.realisticworldgen.planet.SurfaceRiverFlowModel;
import org.realisticworldgen.planet.SurfaceRiverRunoffForcing;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ForkJoinPool;

/** Server-thread owner of persistent surface-river routing. It never requests or examines a chunk. */
public final class SurfaceRiverFlowService {
    /** At most this many fixed integration steps are performed for one level in one server tick. */
    public static final int MAX_CATCH_UP_STEPS=64;
    /** Ten seconds: live enough for authored current physics while amortizing immutable reach-map construction. */
    public static final int ROUTE_INTERVAL_STEPS=10;
    public static final long ROUTE_INTERVAL_TICKS=RiverVolumeRouter.STEP_TICKS*(long)ROUTE_INTERVAL_STEPS;
    private static final Map<ServerLevel,Optional<SurfaceRiverFlowModel>> MODELS=new WeakHashMap<>();
    private static final Map<ServerLevel,Map<Long,Double>> CURRENT_SCALE=new WeakHashMap<>();
    private static final Map<ServerLevel,Long> CURRENT_REVISION=new WeakHashMap<>();
    private static final Map<ServerLevel,Long> CURRENT_REVISION_TICK=new WeakHashMap<>();
    private static final Map<ServerLevel,RiverFlowState> FLOW_STATE=new WeakHashMap<>();
    /** Constant per-tick reach rates of the slice record being routed (rebuilt when the record or identity changes). */
    private record SliceInflow(HydrologySliceRecord record,long authorityFingerprint,Map<Long,Double> rates) {}
    private record PendingSlice(long authorityFingerprint,CanopyPreparedSliceCoordinator.Request request,
                                java.util.concurrent.CompletableFuture<CanopyPreparedSliceCoordinator.Candidate> future) {}
    private static final class RiverCursor {
        volatile long tick;
        long packetOnlyRevision;
        long tickValue(){return tick;}
    }
    private static final String CONSUMER="river";
    private static final Map<ServerLevel,SliceInflow> SLICE_INFLOW=new WeakHashMap<>();
    private static final Map<ServerLevel,PendingSlice> PENDING_SLICE=new WeakHashMap<>();
    private static final Map<ServerLevel,CanopyPreparedSliceCoordinator> SLICE_COORDINATORS=new WeakHashMap<>();
    private static final Map<ServerLevel,RiverCursor> RIVER_CURSOR=new WeakHashMap<>();
    private static final Map<ServerLevel,Long> DRY_TICKS=new WeakHashMap<>();
    private static final String CANOPY_SOURCE="surface-river-canopy-v1";
    private static final ForkJoinPool CANOPY_WORKERS=new ForkJoinPool(1);
    private static final java.util.Set<ServerLevel> REVISION_DIRTY=java.util.Collections.newSetFromMap(new WeakHashMap<>());

    private SurfaceRiverFlowService() {}

    public static void register() {
        ServerLevelEvents.UNLOAD.register((server,level)->{MODELS.remove(level);CURRENT_SCALE.remove(level);
            CURRENT_REVISION.remove(level);CURRENT_REVISION_TICK.remove(level);REVISION_DIRTY.remove(level);
            FLOW_STATE.remove(level);SLICE_INFLOW.remove(level);PENDING_SLICE.remove(level);SLICE_COORDINATORS.remove(level);
            RIVER_CURSOR.remove(level);DRY_TICKS.remove(level);DERIVED_RECORD.remove(level);});
        ServerTickEvents.END_SERVER_TICK.register(server->{
            for(ServerLevel level:server.getAllLevels())tick(level);
        });
    }

    static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        if(SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.SPARSE)return;
        SurfaceRiverFlowModel flow=MODELS.computeIfAbsent(level,
                l->Optional.ofNullable(SurfaceRiverFlowModel.of(generator.model()))).orElse(null);
        if(flow==null)return;
        var weatherAdvance=WeatherClockService.observe(level);long now=weatherAdvance.canonicalProcessedTick();
        // The ledger is the only precipitation authority: a level whose router answers nothing from it has no river to route.
        var router=PrecipitationRouterService.router(level);
        if(router==null||!SurfaceSnowService.routed(router))return;
        SurfaceRiverFlowSavedData data=level.getDataStorage().computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
        registerRiverConsumer(level,data);
        tickRouted(level,generator,flow,weatherAdvance,now,router,data);
    }

    /** One commit of a routed river: the revision spacing is counted on the weather clock {@code now}, not the cursor. */
    static void publishRouted(ServerLevel level,SurfaceRiverFlowModel flow,long graphFingerprint,long tick,long now,
                                      RiverVolumeRouter.Result result) {
        var scales=SurfaceRiverSliceRoute.scales(flow.router(),result.outflowPerTick());
        SurfaceRiverSliceRoute.commitRouted(CURRENT_SCALE,CURRENT_REVISION,CURRENT_REVISION_TICK,FLOW_STATE,
                REVISION_DIRTY,level,graphFingerprint,tick,now,scales,result.outflowPerTick());
    }

    // ---- the LEDGER route (phase 3): one hydrology slice at a time, routed over its own span ----

    /** FULL can wait a whole slice between commits. Keep the immutable reach snapshot lazy on a packet-only bump. */
    static void pollFullRevision(ServerLevel level,long now) {
        var cursor=RIVER_CURSOR.get(level);
        if(cursor!=null&&SurfaceRiverSliceRoute.pollPacketRevision(CURRENT_REVISION,CURRENT_REVISION_TICK,
                FLOW_STATE,REVISION_DIRTY,level,now))cursor.packetOnlyRevision=currentRevision(level);
    }

    static void registerRiverConsumer(ServerLevel level,SurfaceRiverFlowSavedData data) {
        var cursor=RIVER_CURSOR.get(level);
        if(cursor==null) {
            var created=new RiverCursor();RIVER_CURSOR.put(level,created);cursor=created;
            PrecipitationRouterService.registerConsumer(level,CONSUMER,created::tickValue);
        }
        cursor.tick=data.snapshot().tick();
    }

    private static void tickRouted(ServerLevel level,PlanetChunkGenerator generator,SurfaceRiverFlowModel flow,
            WeatherClockService.Advance clock,long now,PrecipitationRouter router,SurfaceRiverFlowSavedData data) {
        // A due client-visible bump fires on any server tick: the river commits in bursts, so the 1,280-tick spacing is
        // counted on the weather clock and never waits for the next commit.
        SurfaceRiverSliceRoute.pollRevision(CURRENT_REVISION,CURRENT_REVISION_TICK,FLOW_STATE,REVISION_DIRTY,level,now);
        var model=generator.model();
        long ledgerFingerprint=authorityFingerprint(flow,clock,router.identity());
        long edge=now-Math.floorMod(now,FullFieldCanopyWater.CURSOR_QUANTUM);
        RiverVolumeRouter.Snapshot state=restoreOrReconstruct(flow,data,now,ledgerFingerprint,edge);
        long cursor=state.tick();if(cursor>=now)return;
        var mode=router.modeAt(cursor);
        var precipitation=PhysicalPrecipitationEvents.climatologyPolicy();var wind=ModelCanopyForcing.prevailingWind(model);
        var expected=new FullFieldCanopyRunoffDay.Authority(CANOPY_SOURCE,model.fingerprint(),
                ModelCanopyForcing.ledgerPolicyId(model.fingerprint(),router.identity(),precipitation,wind));
        var held=heldRecord(level,data);
        HydrologySliceRecord record=held!=null&&cursor>=held.routeFrom()&&cursor<held.routeTo()?held:null;
        if(record==null) {
            record=installNext(level,model,router,data,state,mode,ledgerFingerprint,expected,held,precipitation,wind);
            if(record==null)return;
            SurfaceRiverSliceRoute.commitRouted(CURRENT_SCALE,CURRENT_REVISION,CURRENT_REVISION_TICK,FLOW_STATE,
                    REVISION_DIRTY,level,ledgerFingerprint,cursor,now,null,null);
            SLICE_INFLOW.remove(level);
        }
        if(cursor%org.realisticworldgen.planet.Year.TICKS_A_DAY==0&&record.routeFrom()==cursor) {
            SurfaceSnowMigrationLifecycle.atDayBoundary(level);
            if(SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.SPARSE)return;
        }
        long target=SurfaceRiverSliceRoute.target(cursor,record.routeTo(),now);if(target<0)return;
        var inflow=SLICE_INFLOW.get(level);
        if(inflow==null||inflow.record()!=record||inflow.authorityFingerprint()!=ledgerFingerprint) {
            inflow=new SliceInflow(record,ledgerFingerprint,
                    flow.localInflow(record.canopy().forcing(record.routeFrom(),record.routeTo())));
            SLICE_INFLOW.put(level,inflow);
        }
        var result=SurfaceRiverSliceRoute.route(flow.router(),state,inflow.rates(),target);
        data.set(ledgerFingerprint,result.snapshot());
        publishRouted(level,flow,ledgerFingerprint,target,now,result);
    }

    record DerivedRecord(long identity,HydrologySliceRecord record) {}
    private static final Map<ServerLevel,DerivedRecord> DERIVED_RECORD=new WeakHashMap<>();

    /** The held record; a schema-6 day checkpoint is turned into its day-long record once, not decoded on every tick. */
    private static HydrologySliceRecord heldRecord(ServerLevel level,SurfaceRiverFlowSavedData data) {
        return heldRecord(DERIVED_RECORD,level,data);
    }

    /**
     * The held record of a ledger, whether it holds a schema-7 record or only a schema-6 day checkpoint (for which
     * {@code slice()} is empty by design: the held canopy water, bridge and pending melt are in the derived record).
     * Package-private with the cache as a parameter so the restart case can be driven without a ServerLevel.
     */
    static <K> HydrologySliceRecord heldRecord(Map<K,DerivedRecord> cache,K key,SurfaceRiverFlowSavedData data) {
        var installed=data.slice().orElse(null);if(installed!=null)return installed;
        if(!data.hasCanopyDay())return null;
        long identity=data.canopyCheckpointIdentity();var derived=cache.get(key);
        if(derived==null||derived.identity()!=identity) {
            derived=new DerivedRecord(identity,data.sliceRecord().orElse(null));cache.put(key,derived);
        }
        return derived.record();
    }

    /**
     * Installs the hydrology slice that starts at the river cursor: a dry record over a GAP or a dropped ledger slice
     * (credited dry and counted), or the prepared canopy slice of the closed ledger slice. Null means wait.
     */
    static HydrologySliceRecord installNext(ServerLevel level,org.realisticworldgen.planet.PlanetModel model,
            PrecipitationRouter router,SurfaceRiverFlowSavedData data,RiverVolumeRouter.Snapshot state,
            PrecipitationRouter.Mode mode,long ledgerFingerprint,FullFieldCanopyRunoffDay.Authority expected,
            HydrologySliceRecord held,PhysicalPrecipitationEvents.SourcePolicy precipitation,
            ModelCanopyForcing.WindSource wind) {
        long cursor=state.tick();
        if(Math.floorMod(cursor,FullFieldCanopyWater.CURSOR_QUANTUM)!=0)return null;
        var previous=SurfaceRiverSliceRoute.carry(expected,cursor,held==null?null:held.canopy().terminal(),model.grid.count);
        var slice=mode==PrecipitationRouter.Mode.LEDGER?router.slice(cursor):null;
        var view=AtmosphereService.ledgerView(level);
        boolean dropped=mode==PrecipitationRouter.Mode.LEDGER&&slice==null&&view!=null&&cursor<view.firstRetainedTick();
        if(mode==PrecipitationRouter.Mode.GAP||dropped) {
            long span=mode==PrecipitationRouter.Mode.GAP?SurfaceRiverSliceRoute.gapSpan(cursor,router.segmentEnd(cursor))
                    :FullFieldCanopyWater.CURSOR_QUANTUM;
            if(span<=0)return null;
            var dry=SurfaceRiverSliceRoute.dry(expected,cursor,span,previous);
            data.installSlice(ledgerFingerprint,state,dry,true);
            long total=DRY_TICKS.merge(level,span,Long::sum);
            RealisticWorldgen.LOGGER.info("River route credited {} ticks dry from tick {} ({}); running total {} for this level",
                    span,cursor,dropped?"ledger slice no longer held":"router GAP",total);
            return dry;
        }
        if(slice==null)return null;
        var statics=AtmosphereService.staticsOf(level);if(statics==null||statics.modelCount()!=model.grid.count)return null;
        var pending=PENDING_SLICE.get(level);
        if(pending!=null&&(pending.authorityFingerprint()!=ledgerFingerprint||pending.request().snapshot().sliceStart()!=cursor)) {
            PENDING_SLICE.remove(level);pending=null;
        }
        if(pending==null) {
            var request=CanopyPreparedSliceCoordinator.captureSlice(CANOPY_SOURCE,model.fingerprint(),router.identity(),model,
                    statics.grid(),precipitation,wind,slice,previous);
            PENDING_SLICE.put(level,new PendingSlice(ledgerFingerprint,request,
                    CanopyPreparedSliceCoordinator.prepareAsync(request,CANOPY_WORKERS)));
            return null;
        }
        if(!pending.future().isDone())return null;
        var current=CanopyPreparedSliceCoordinator.captureSlice(CANOPY_SOURCE,model.fingerprint(),router.identity(),model,
                statics.grid(),precipitation,wind,slice,previous);
        if(!pending.request().snapshot().equals(current.snapshot())){PENDING_SLICE.remove(level);return null;}
        try {
            var coordinator=SLICE_COORDINATORS.computeIfAbsent(level,ignored->new CanopyPreparedSliceCoordinator());
            var ready=coordinator.authorize(pending.future().join(),current.snapshot()).orElse(null);
            var decision=SurfaceRiverCanopyRoute.decideSlice(cursor,expected,held,true,ready);
            if(decision.action()!=SurfaceRiverCanopyRoute.Action.INSTALL_PREPARED)return null;
            var record=SurfaceRiverCanopyRoute.installSlice(decision,r->data.installSlice(ledgerFingerprint,state,r,true),coordinator);
            PENDING_SLICE.remove(level);return record;
        } catch(CompletionException failure) {
            PENDING_SLICE.remove(level);
            throw new IllegalStateException("ledger canopy slice preparation failed",failure.getCause());
        }
    }

    /** The river's current published flow: never null, scale 1.0 for any reach not yet known. FROZEN API for RIVER-LIFE. */
    public static RiverFlowState flowState(ServerLevel level) {
        if(level==null)return RiverFlowState.EMPTY;
        var state=FLOW_STATE.get(level);var scales=CURRENT_SCALE.get(level);
        // A retained-intent install replaces the scales and revision directly: derive the state from them when they moved on.
        if(scales!=null&&(state==null||state.revision()!=currentRevision(level))) {
            // A packet-only bump did not advance the river cursor. Retained installs carry their own tick.
            var cursor=RIVER_CURSOR.get(level);
            long revision=currentRevision(level);
            long tick=state!=null&&cursor!=null&&cursor.packetOnlyRevision==revision
                    ?state.weatherTick():CURRENT_REVISION_TICK.getOrDefault(level,0L);
            state=new RiverFlowState(revision,tick,
                    state==null?0:state.graphFingerprint(),scales,state==null?Map.of():state.outflows());
            FLOW_STATE.put(level,state);
        }
        return state==null?RiverFlowState.EMPTY:state;
    }

    /** Installs a prepared catalog day; once a LEDGER segment has owned the checkpoint it is held as a day-shaped record. */
    static void installDayBytes(SurfaceRiverFlowSavedData data,RiverVolumeRouter.Snapshot river,byte[] bytes) {
        if(data.ledgerSegment()||data.slice().isPresent()) {
            data.installSlice(data.graphFingerprint(),river,
                    HydrologySliceRecord.ofDay(FullFieldCanopyRunoffSlice.decode(bytes),null,null),true);
            return;
        }
        data.prepareCanopyDay(data.graphFingerprint(),river,bytes);
    }

    /**
     * Latest routed discharge relative to generated baseline; one is used until the first live step is available.
     * Reads the same map {@link #flowState(ServerLevel)} publishes, under the same rule as {@link RiverFlowState#scale(long)}.
     */
    public static double currentScale(ServerLevel level,long reach) {
        return scaleOf(CURRENT_SCALE.get(level),reach);
    }
    /**
     * The one scale rule (RL-2 and the frozen P3-5b {@link RiverFlowState} contract): a reach missing from the router
     * map, or no map at all, reads 1.0 (full authored speed), never 0.0.
     */
    static double scaleOf(Map<Long,Double> scales,long reach) {return scales==null?1:scales.getOrDefault(reach,1.0);}
    /** The client-visible packet epoch: it changes at most once per 1,280 ticks of river commits. */
    public static long currentRevision(ServerLevel level){return CURRENT_REVISION.getOrDefault(level,0L);}

    record CurrentInstallAcknowledgement(long intentIdentity,long packetRevision,long throughTick,
                                         long riverFingerprint,boolean inMemoryOnly) {
        CurrentInstallAcknowledgement {
            if(intentIdentity==0||packetRevision!=intentIdentity||throughTick<0||riverFingerprint==0||!inMemoryOnly)
                throw new IllegalArgumentException("invalid river current installation acknowledgement");
        }
    }

    record RetainedCurrentAuthority(long graphFingerprint,long snowSourceIdentity,long packetRevision) {
        RetainedCurrentAuthority {
            if(graphFingerprint==0||snowSourceIdentity==0||packetRevision==0)
                throw new IllegalArgumentException("invalid retained river current authority");
        }
    }

    static Optional<RetainedCurrentAuthority> startupCurrentAuthority(SurfaceSnowMigrationRuntimeGate.Mode mode,
                                                                       SurfaceRiverFlowSavedData decoded) {
        if(mode!=SurfaceSnowMigrationRuntimeGate.Mode.FULL)return Optional.empty();
        if(decoded==null||!decoded.persistedCodecOrigin())
            throw new IllegalArgumentException("full-owner current startup requires decoded river state");
        var intent=decoded.riverEffectIntent();if(intent.isEmpty())return Optional.empty();
        var retained=intent.orElseThrow();
        if(retained.authority().graphFingerprint()!=decoded.graphFingerprint()
                ||retained.toTick()!=decoded.snapshot().tick())
            throw new IllegalArgumentException("retained current intent differs from river checkpoint");
        return Optional.of(new RetainedCurrentAuthority(decoded.graphFingerprint(),
                retained.authority().snowSourceIdentity(),retained.identity()));
    }

    /**
     * Explicit, unregistered full-owner startup hook. It installs assignment-only current state and does not clear or
     * acknowledge persistence of the retained intent.
     */
    static CurrentInstallAcknowledgement installRetainedCurrentIntent(ServerLevel level,long graphFingerprint,
                                                                       long snowSourceIdentity,long packetRevision) {
        if(level==null||level.getServer()==null||!level.getServer().isSameThread()
                ||SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.FULL)
            throw new IllegalArgumentException("river current installation requires full-owner server-thread startup");
        var data=level.getDataStorage().computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
        var capture=SurfaceRiverCurrentStartupHydration.capture(data,graphFingerprint,snowSourceIdentity,packetRevision);
        var view=SurfaceRiverCurrentStartupHydration.accept(capture,data);
        return installCurrentView(CURRENT_SCALE,CURRENT_REVISION,CURRENT_REVISION_TICK,level,view);
    }

    /** Level-load hook: installs only a decoded retained assignment; it never starts or resumes routing. */
    static Optional<CurrentInstallAcknowledgement> installRetainedCurrentIntentAtStartup(ServerLevel level) {
        if(level==null||level.getServer()==null||!level.getServer().isSameThread())
            throw new IllegalArgumentException("river current startup must run on the server thread");
        var mode=SurfaceSnowMigrationRuntimeGate.mode(level);
        var data=level.getDataStorage().computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
        var authority=startupCurrentAuthority(mode,data);if(authority.isEmpty())return Optional.empty();
        var exact=authority.orElseThrow();
        var acknowledgement=installRetainedCurrentIntent(level,exact.graphFingerprint(),exact.snowSourceIdentity(),
                exact.packetRevision());
        data.acknowledgeRiverCurrentIntent(acknowledgement);
        return Optional.of(acknowledgement);
    }

    /**
     * Opt-in full-owner mid-session publication. The just-committed river checkpoint retains the assignment intent,
     * so a failed or repeated install can reapply the same map without another route or another runoff credit.
     */
    static CurrentInstallAcknowledgement installCurrentIntentAfterRoute(ServerLevel level,long graphFingerprint,
                                                                        long snowSourceIdentity,long intentIdentity) {
        if(level==null||level.getServer()==null||!level.getServer().isSameThread()
                ||SurfaceSnowMigrationRuntimeGate.mode(level)!=SurfaceSnowMigrationRuntimeGate.Mode.FULL)
            throw new IllegalArgumentException("river current publication requires an active full-owner server thread");
        var data=level.getDataStorage().computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
        return installCommittedCurrentIntent(data,graphFingerprint,snowSourceIdentity,intentIdentity,
            CURRENT_SCALE,CURRENT_REVISION,CURRENT_REVISION_TICK,level);
    }

    /** Same-owner compare barrier before replacing all transient current state and acknowledging the exact intent. */
    static <K> CurrentInstallAcknowledgement installCommittedCurrentIntent(SurfaceRiverFlowSavedData data,
            long graphFingerprint,long snowSourceIdentity,long intentIdentity,
            Map<K,Map<Long,Double>> scales,Map<K,Long> revisions,Map<K,Long> revisionTicks,K key) {
        if(data==null||graphFingerprint==0||snowSourceIdentity==0||intentIdentity==0)
            throw new IllegalArgumentException("missing committed river current authority");
        var intent=data.riverEffectIntent().orElseThrow(()->new IllegalArgumentException("no retained river current intent"));
        var pending=data.pendingSnowMelt().orElseThrow(()->new IllegalArgumentException("no pending full snow day"));
        if(data.graphFingerprint()!=graphFingerprint||intent.identity()!=intentIdentity
                ||intent.authority().graphFingerprint()!=graphFingerprint
                ||intent.authority().snowSourceIdentity()!=snowSourceIdentity
                ||pending.sourceIdentity()!=snowSourceIdentity
                ||pending.dayStart()!=intent.authority().dayStart()
                ||pending.dayEnd()!=intent.authority().dayEnd()
                ||pending.meltDigest()!=intent.authority().meltDigest()
                ||pending.runoffFieldDigest()!=intent.authority().runoffFieldDigest()
                ||pending.creditedThroughTick()!=data.snapshot().tick()
                ||pending.currentRiverStateFingerprint()!=intent.toRiverFingerprint()
                ||intent.toTick()!=data.snapshot().tick())
            throw new IllegalArgumentException("river current intent differs from committed snow/river cursor");
        var view=SurfaceRiverCurrentIntentConsumer.consume(null,intent).view();
        var acknowledgement=installCurrentView(scales,revisions,revisionTicks,key,view);
        if(!data.riverEffectAcknowledged()||!data.riverEffectInstalledInProcess())
            data.acknowledgeRiverCurrentIntent(acknowledgement);
        return acknowledgement;
    }

    /** Purely testable map transaction; callers must serialize access on the server thread. */
    static <K> CurrentInstallAcknowledgement installCurrentView(Map<K,Map<Long,Double>> scales,Map<K,Long> revisions,
                                                                 Map<K,Long> revisionTicks,K key,
                                                                 SurfaceRiverCurrentIntentConsumer.View view) {
        if(scales==null||revisions==null||revisionTicks==null||key==null||view==null)
            throw new IllegalArgumentException("missing river current installation target");
        Map<Long,Double> replacement=Map.copyOf(view.currentScale());
        scales.put(key,replacement);revisions.put(key,view.packetRevision());revisionTicks.put(key,view.throughTick());
        if(scales.get(key)!=replacement||revisions.getOrDefault(key,0L)!=view.packetRevision()
                ||revisionTicks.getOrDefault(key,-1L)!=view.throughTick())
            throw new IllegalStateException("river current assignment was not installed");
        return new CurrentInstallAcknowledgement(view.intentIdentity(),view.packetRevision(),view.throughTick(),
                view.riverFingerprint(),true);
    }

    /** Restores only an exact graph match. Changed/corrupt graphs restart full at the current canonical boundary. */
    static RiverVolumeRouter.Snapshot restoreOrReconstruct(SurfaceRiverFlowModel flow,
                                                            SurfaceRiverFlowSavedData data,long canonicalNow) {
        return restoreOrReconstruct(flow,data,canonicalNow,flow.fingerprint());
    }

    static RiverVolumeRouter.Snapshot restoreOrReconstruct(SurfaceRiverFlowModel flow,
                                                            SurfaceRiverFlowSavedData data,long canonicalNow,
                                                            long authorityFingerprint) {
        return restoreOrReconstruct(flow,data,canonicalNow,authorityFingerprint,canonicalNow);
    }

    static RiverVolumeRouter.Snapshot restoreOrReconstruct(SurfaceRiverFlowModel flow,
                                                            SurfaceRiverFlowSavedData data,long canonicalNow,
                                                            long authorityFingerprint,long reconstructionTick) {
        if(reconstructionTick<0||reconstructionTick>canonicalNow
                ||reconstructionTick%RiverVolumeRouter.STEP_TICKS!=0)
            throw new IllegalArgumentException("invalid surface-river reconstruction boundary");
        if(data.graphFingerprint()==authorityFingerprint) {
            try {
                RiverVolumeRouter.Snapshot restored=data.validatedSnapshot(flow.router());
                if(restored.tick()<=canonicalNow)return restored;
            } catch(IllegalArgumentException ignored) {
                // A graph fingerprint collision or damaged payload cannot safely inherit stored water.
            }
        }
        RiverVolumeRouter.Snapshot initial=flow.initial(reconstructionTick);
        data.set(authorityFingerprint,initial);
        return initial;
    }

    static long authorityFingerprint(SurfaceRiverFlowModel flow,WeatherClockService.Advance weather,
                                             long forcingPolicyId) {
        long hash=flow.fingerprint();hash=(hash^weather.policyId())*0x100000001b3L;
        hash=(hash^weather.source().worldInstanceId())*0x100000001b3L;
        hash=(hash^weather.source().dimensionInstanceId())*0x100000001b3L;
        hash=(hash^weather.source().modelFingerprint())*0x100000001b3L;
        hash=(hash^weather.source().modelGeneration())*0x100000001b3L;
        return (hash^forcingPolicyId)*0x100000001b3L;
    }

    static long canonical(long gameTime) {
        if(gameTime<=0)return 0;
        return gameTime-gameTime%RiverVolumeRouter.STEP_TICKS;
    }
}
