package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.*;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CompletionException;

/** One complete thermal and wind-transport snow day, then bounded river batches, under one persistent owner. */
final class SurfaceFullSnowLifecycle {
    private static final Map<ServerLevel,Optional<SurfaceRiverFlowModel>> MODELS=new WeakHashMap<>();
    private static final Map<ServerLevel,Long> RETRY=new WeakHashMap<>();
    private static final Map<ServerLevel,String> BLOCKED=new WeakHashMap<>();
    private static final Map<ServerLevel,Boolean> CONSUMERS=new WeakHashMap<>();
    static final String CONSUMER="surface_snowpack_full";
    /**
     * True since the snow-to-river handoff of a ledger slice exists ({@link SurfaceFullSnowSliceHandoff}, LW-12). The migration of a LEDGER-from-0 level
     * ({@link SurfaceSnowMigrationLifecycle#startFor}) starts only then: a full owner whose river water nothing routes would
     * freeze the river and the snow of its level, because the river service stands down while the full owner is active.
     */
    static final boolean LEDGER_HANDOFF=true;

    record WindPlan(int policy,PlanetSnowDailyCoordinator.WindSource source) {
        WindPlan {if(source==null)throw new IllegalArgumentException("missing full snow wind source");}
    }
    private SurfaceFullSnowLifecycle() {}

    static void register() {
        ServerLevelEvents.UNLOAD.register((server,level)->{
            MODELS.remove(level);RETRY.remove(level);BLOCKED.remove(level);
            CONSUMERS.remove(level);SurfaceFullSnowSliceHandoff.forget(level);
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{for(var level:server.getAllLevels())tick(level);});
    }

    private static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)
                ||SurfaceSnowMigrationLifecycle.preparing(level)
                ||!level.getDataStorage().computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE).fullOwnerActive()
                ||level.getGameTime()<RETRY.getOrDefault(level,0L))return;
        var flow=MODELS.computeIfAbsent(level,ignored->Optional.ofNullable(SurfaceRiverFlowModel.of(generator.model())))
                .orElse(null);
        if(flow==null)return;
        var clock=WeatherClockService.observe(level);
        var router=PrecipitationRouterService.router(level);
        // The ledger is the only precipitation authority: the full owner hands its melt to the river one slice at a time.
        if(router==null||!SurfaceSnowService.routed(router))return;
        registerConsumer(level);
        try {
            SurfaceFullSnowSliceHandoff.tick(level,generator,flow,clock,router);
            // A closed slice may still be preparing when the last commit becomes due for clients.
            SurfaceRiverFlowService.pollFullRevision(level,clock.canonicalProcessedTick());
            BLOCKED.remove(level);
        }
        catch(CompletionException|IllegalArgumentException|IllegalStateException failure) {
            pause(level,"full snow slice preparation or checkpoint is incompatible",failure);
        }
    }

    static boolean blocked(ServerLevel level){return BLOCKED.containsKey(level);}

    private static void registerConsumer(ServerLevel level) {
        if(CONSUMERS.put(level,Boolean.TRUE)!=null)return;
        PrecipitationRouterService.registerConsumer(level,CONSUMER,()->level.getDataStorage()
                .computeIfAbsent(SurfaceRiverFlowSavedData.TYPE).snowRunoffBridge()
                .map(b->b.snow().nextWeatherTick()).orElse(0L));
    }
    /**
     * The wind of a ledger day (LW-11): with the pending-policy rule of the day's wind policy, with the day's spatial wind taken
     * from the closed ledger slices the router answers. A day whose last slice is missing (a GAP at its end, a dropped slice)
     * has no wind to take and is calm, so a lost slice never stops the snow.
     */
    static WindPlan ledgerWindPlan(PlanetModel model,LedgerSnowForcing ledger,PrecipitationRouter router,long dayStart,
                                   SnowMeltRoutingLedger.State pending) {
        int policy=pending==null?PlanetBlowingSnowForcing.SPATIAL_POLICY_V1:pending.windPolicy();
        if(pending!=null&&pending.dayStart()!=dayStart)
            throw new IllegalArgumentException("pending snow wind day differs from physical snow cursor");
        return switch(policy) {
            case PlanetBlowingSnowForcing.LEGACY_CALM_POLICY ->
                    new WindPlan(policy,ignored->PlanetSnowDailyCoordinator.WindDay.calm());
            case PlanetBlowingSnowForcing.SPATIAL_POLICY_V1 -> {
                var slices=new java.util.ArrayList<org.realisticworldgen.planet.atmosphere.LedgerSlice>();
                for(long from=dayStart;from<dayStart+Year.TICKS_A_DAY;from+=PrecipitationRouter.SLICE) {
                    var closed=router.modeAt(from)==PrecipitationRouter.Mode.LEDGER?router.slice(from):null;
                    if(closed!=null)slices.add(closed);
                }
                boolean covered=!slices.isEmpty()&&slices.get(slices.size()-1).endTick()==dayStart+Year.TICKS_A_DAY;
                yield covered?new WindPlan(policy,PlanetBlowingSnowForcing.sourceFromSlices(model,ledger,slices,dayStart))
                        :new WindPlan(policy,ignored->PlanetSnowDailyCoordinator.WindDay.calm());
            }
            default -> throw new IllegalArgumentException("unsupported pending snow wind policy "+policy);
        };
    }
    private static void pause(ServerLevel level,String reason,RuntimeException failure) {
        RETRY.put(level,level.getGameTime()+200);
        if(!reason.equals(BLOCKED.put(level,reason)))
            RealisticWorldgen.LOGGER.warn("Full snow routing paused: {}",reason,failure);
    }

    /** Even a fully routed pending day still needs its old canopy to replay/finalize after a crash. */
    static FullFieldCanopyRunoffDay.Checkpoint pendingCanopy(SurfaceRiverFlowSavedData river) {
        if(river.pendingSnowMelt().isEmpty())throw new IllegalArgumentException("no pending snow day");
        var canopy=FullFieldCanopyRunoffDay.decode(river.canopyDay());
        if(canopy.dayStart()!=river.snowRunoffBridge().orElseThrow().snow().nextWeatherTick())
            throw new IllegalArgumentException("pending canopy differs from physical snow cursor");
        return canopy;
    }
}
