package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.FullFieldCanopyRunoffDay;
import org.realisticworldgen.planet.FullFieldCanopyRunoffSlice;
import org.realisticworldgen.planet.ModelCanopyForcing;
import org.realisticworldgen.planet.PhysicalPrecipitationEvents;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetSnowForcingAdapter;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowOwnershipMigration;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asynchronous owner of the sparse-to-full snow migration. Every phase advances only after exact disk readback;
 * no restart or blocking disk wait is required. Full-owner daily routing is registered alongside this service.
 */
final class SurfaceSnowMigrationLifecycle {
    private enum Phase {DISCOVER,SAVING_INPUTS,ALIGNING,PREPARING,SAVING_TRANSITION,QUARANTINED,ACTIVE}
    private record Pending(SurfaceSnowMigrationPlanRuntime.Capture capture,
                           CompletableFuture<SurfaceSnowMigrationPlanRuntime.Candidate> future) {}
    private static final class State {
        Phase phase=Phase.DISCOVER;
        Pending pending;
        SurfaceSnowMigrationPlanRuntime.Capture capture;
        SurfaceSnowOwnershipMigration.PreparedDays days;
        SurfaceSnowDayEdgeMigration.Plan plan;
        CompletableFuture<SurfaceSnowMigrationDiskBarrier.Verified> disk;
        CompletableFuture<SurfaceSnowMigrationPlanRuntime.Alignment> alignment;
        boolean aligned;
        long retryAfterDay=-1,retryAfterTick;
    }

    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(r->{
        var thread=new Thread(r,"realistic-worldgen-snow-migration");thread.setDaemon(true);return thread;
    });
    private static final Map<ServerLevel,State> STATES=new WeakHashMap<>();
    private SurfaceSnowMigrationLifecycle() {}

    static void register() {
        ServerLevelEvents.LOAD.register((server,level)->load(level));
        ServerLevelEvents.UNLOAD.register((server,level)->STATES.remove(level));
        ServerTickEvents.END_SERVER_TICK.register(server->{for(var level:server.getAllLevels())tick(level);});
    }

    static boolean preparing(ServerLevel level) {
        var state=STATES.get(level);return state!=null&&state.phase!=Phase.DISCOVER&&state.phase!=Phase.ACTIVE;
    }

    /** True when the level has a router that is scheduled to switch, or does not answer from the ledger from tick 0. */
    static boolean routerBlocksMigration(org.realisticworldgen.planet.PrecipitationRouter router) {
        return router!=null&&startFor(router,false)==Start.BLOCKED;
    }

    /** Which authority a migration would start from: the ledger via the router (LW-11), or none (BLOCKED: no router, not yet, or never). */
    enum Start {LEDGER,BLOCKED}

    /**
     * The start rule. No router: nothing starts (BLOCKED). A scheduled switch blocks (two water authorities for the same
     * ticks). Only a LEDGER-from-0 router (its first segment is LEDGER) starts once {@code ledgerOwnerReady}: the migration
     * reads the ledger days through the router and keys the sparse source on {@code router.identity()}. Any other router
     * stays blocked here.
     */
    static Start startFor(org.realisticworldgen.planet.PrecipitationRouter router,boolean ledgerOwnerReady) {
        if(router==null)return Start.BLOCKED;
        if(router.pendingSwitch()>=0)return Start.BLOCKED;
        return ledgerOwnerReady&&router.modeAt(0)==org.realisticworldgen.planet.PrecipitationRouter.Mode.LEDGER
                ?Start.LEDGER:Start.BLOCKED;
    }

    /** True when the river holds a canopy checkpoint (a ledger slice or a day) that starts exactly at its cursor. */
    static boolean canopyAtBoundary(SurfaceRiverFlowSavedData river) {
        if(!river.hasCanopyDay())return false;
        try {return FullFieldCanopyRunoffSlice.decode(river.canopyDay()).sliceStart()==river.snapshot().tick();}
        catch(IllegalArgumentException unreadable){return false;}
    }

    /** The canopy authority a LEDGER router implies: the stored source id, this model, the ledger forcing policy of the router. */
    static FullFieldCanopyRunoffDay.Authority ledgerCanopyAuthority(PlanetModel model,
            org.realisticworldgen.planet.PrecipitationRouter router,FullFieldCanopyRunoffDay.Authority stored) {
        return new FullFieldCanopyRunoffDay.Authority(stored.sourceId(),model.fingerprint(),
                ModelCanopyForcing.ledgerPolicyId(model.fingerprint(),router.identity(),
                        PhysicalPrecipitationEvents.climatologyPolicy(),ModelCanopyForcing.prevailingWind(model)));
    }

    /** Called before the legacy router can leave a newly installed canopy day boundary. */
    static void atDayBoundary(ServerLevel level){tick(level);}

    private static void load(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))return;
        var journal=level.getDataStorage().computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE);
        var state=new State();if(journal.fullOwnerActive())state.phase=Phase.ACTIVE;
        STATES.put(level,state);
    }

    private static void tick(ServerLevel level) {
        var state=STATES.get(level);if(state==null||state.phase==Phase.ACTIVE||state.phase==Phase.QUARANTINED)return;
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        if(state.phase==Phase.SAVING_INPUTS||state.phase==Phase.SAVING_TRANSITION){acceptDisk(level,state);return;}
        if(state.phase==Phase.PREPARING) {accept(level,state);return;}
        if(state.phase==Phase.ALIGNING) {acceptAlignment(level,state);return;}
        var storage=level.getDataStorage();var journal=storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE);
        if(journal.fullOwnerActive()){state.phase=Phase.ACTIVE;return;}
        // One authority per tick: a level whose router has a switch scheduled, or that does not answer LEDGER from tick 0,
        // never starts a migration. A LEDGER-from-0 level (LW-11) starts it from the router.
        var router=PrecipitationRouterService.router(level);
        var start=startFor(router,SurfaceFullSnowLifecycle.LEDGER_HANDOFF);
        if(start!=Start.LEDGER)return;
        var river=storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
        if(river.graphFingerprint()==0||!river.hasCanopyDay()||river.snapshot().tick()%org.realisticworldgen.planet.Year.TICKS_A_DAY!=0)
            return;
        if(!canopyAtBoundary(river))return;
        long day=river.snapshot().tick()/org.realisticworldgen.planet.Year.TICKS_A_DAY;
        if(!journal.present()&&day<=state.retryAfterDay)return;
        var model=generator.model();
        // The ledger forcing of the router is the only source of the migration's days.
        var ledgerForcing=SurfaceSnowService.ledgerForcing(level,model);
        if(ledgerForcing==null)return;
        var forcing=new PlanetSnowForcingAdapter(model,ledgerForcing,router,
                PlanetSnowForcingAdapter.TemperaturePolicy.surfaceMicroclimate());
        long sparseSourceId=SurfaceSnowService.sourceId(router);
        var canopy=ledgerCanopyAuthority(model,router,FullFieldCanopyRunoffSlice.decode(river.canopyDay()).authority());
        var policy=SurfaceSnowBudget.Policy.temperate();
        var sparseSource=new SurfaceSnowOwnershipMigration.SparseSource(model.fingerprint(),sparseSourceId,policy);
        try {
            var sparse=storage.computeIfAbsent(SurfaceSnowSavedData.TYPE);
            var markers=storage.computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE);
            if(!markers.initialized()&&!journal.present())
                markers.set(new SurfaceSnowMarkerSavedData.State(generator.model().fingerprint(),Map.of()));
            var capture=journal.present()
                    ?SurfaceSnowMigrationPlanRuntime.captureForRecovery(journal,river,sparse,markers,
                        forcing.checkpointSource(policy),sparseSource,canopy,
                        SurfaceSnowOwnershipMigration.MAX_CATCH_UP_DAYS_PER_CELL)
                    :SurfaceSnowMigrationPlanRuntime.capture(journal,river,sparse,markers,forcing.checkpointSource(policy),
                        sparseSource,canopy,SurfaceSnowOwnershipMigration.MAX_CATCH_UP_DAYS_PER_CELL);
            state.capture=capture;state.aligned=journal.present();
            if(state.aligned)state.days=forcing::prepare; // Recover an existing journal with its original policy.
            else {
                var calendar=AtmosphereService.calendar(level,WeatherClockService.observe(level));
                state.days=tick->forcing.prepareForAlignment(tick,calendar);
            }
            state.retryAfterDay=day;
            // Persist source ownership before a journal can reference it. A partial later save can always recover it.
            state.phase=Phase.SAVING_INPUTS;save(level,state);
        } catch(IllegalArgumentException unavailable) {
            state.retryAfterDay=day;
            if(journal.present())quarantine(state,unavailable);
        }
    }

    private static void accept(ServerLevel level,State state) {
        var pending=state.pending;if(!pending.future().isDone())return;
        var storage=level.getDataStorage();var journal=storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE);
        try {
            var candidate=pending.future().join();
            var river=storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE);
            var sparse=storage.computeIfAbsent(SurfaceSnowSavedData.TYPE);
            var markers=storage.computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE);
            if(!journal.present())SurfaceSnowMigrationPlanRuntime.stage(journal,candidate,river,sparse,markers);
            state.plan=candidate.plan();state.pending=null;state.capture=null;state.days=null;
            if(journal.fullOwnerActive()){state.phase=Phase.ACTIVE;return;}
            state.phase=Phase.SAVING_TRANSITION;save(level,state);
        } catch(CompletionException|IllegalArgumentException failure) {
            if(journal.present()){quarantine(state,failure);return;}
            // Nothing durable changed. Release sparse callbacks and wait for a later exact day edge before retrying.
            state.phase=Phase.DISCOVER;state.pending=null;state.capture=null;state.days=null;
        }
    }

    private static void save(ServerLevel level,State state) {
        try {state.disk=SurfaceSnowMigrationDiskBarrier.saveAndVerify(level,WORKER);}
        catch(RuntimeException failure){retrySave(level,state,failure);}
    }

    private static void acceptDisk(ServerLevel level,State state) {
        if(state.disk==null){if(level.getGameTime()>=state.retryAfterTick)save(level,state);return;}
        if(!state.disk.isDone())return;
        try {
            state.disk.join().accept(level.getDataStorage());state.disk=null;
            if(state.phase==Phase.SAVING_INPUTS) {
                if(!state.aligned) {
                    state.alignment=SurfaceSnowMigrationPlanRuntime.alignAsync(state.capture,state.days,WORKER);
                    state.phase=Phase.ALIGNING;return;
                }
                state.pending=new Pending(state.capture,SurfaceSnowMigrationPlanRuntime.prepareAsync(
                        state.capture,state.days,WORKER));
                state.phase=Phase.PREPARING;return;
            }
        } catch(CompletionException|IllegalStateException failure) {
            retrySave(level,state,failure);return;
        }
        try {
            var storage=level.getDataStorage();
            var result=SurfaceSnowMigrationStartupCoordinator.recoverBeforeEffects(
                    storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE),state.plan,
                    storage.computeIfAbsent(SurfaceSnowSavedData.TYPE),storage.computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE),
                    storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE));
            if(result.owner()==SurfaceSnowMigrationStartupCoordinator.Owner.FULL) {
                state.phase=Phase.ACTIVE;state.plan=null;
                SurfaceRiverFlowService.installRetainedCurrentIntentAtStartup(level);
            } else save(level,state);
        } catch(RuntimeException failure){quarantine(state,failure);}
    }

    private static void retrySave(ServerLevel level,State state,RuntimeException failure) {
        state.disk=null;state.retryAfterTick=level.getGameTime()+200;
        RealisticWorldgen.LOGGER.warn("Snow migration is waiting for a verified checkpoint; retrying in 10 seconds",failure);
    }

    private static void quarantine(State state,RuntimeException failure) {
        state.phase=Phase.QUARANTINED;
        RealisticWorldgen.LOGGER.error("Snow migration checkpoint is incompatible; preserving both owners without routing",failure);
    }

    private static void acceptAlignment(ServerLevel level,State state) {
        if(!state.alignment.isDone())return;
        try {
            var aligned=state.alignment.join();var storage=level.getDataStorage();
            state.capture=SurfaceSnowMigrationPlanRuntime.installAlignment(aligned,
                    storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE),
                    storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE),storage.computeIfAbsent(SurfaceSnowSavedData.TYPE),
                    storage.computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE));
            state.aligned=aligned.complete();state.alignment=null;
            state.phase=Phase.SAVING_INPUTS;save(level,state);
        } catch(CompletionException|IllegalArgumentException failure) {
            // No journal yet: the sparse owner retains every successfully saved catch-up step.
            state.phase=Phase.DISCOVER;state.alignment=null;state.capture=null;state.days=null;
        }
    }
}
