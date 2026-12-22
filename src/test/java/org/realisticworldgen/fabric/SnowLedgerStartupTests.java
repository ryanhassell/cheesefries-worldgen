package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

/** No level or workers required. A small snowpack held 1,000 ticks into a 1,200-tick span. */
class SnowLedgerStartupTests {
    static final long START=777600, STOP=778800, CURSOR=778600, GRAPH=371;
    static final SurfaceSnowBudget.Policy POLICY=SurfaceSnowBudget.Policy.temperate();
    final PlanetConfig config=new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
    final PlanetModel model=new PlanetModel(103L,config);
    final SurfaceRiverFlowModel flow=SurfaceRiverFlowModel.of(model);
    final AtmosGrid grid=AtmosGrid.of(config);
    final AtmosStatics statics=AtmosStatics.of(model,grid,AtmosTopology.of(grid,config));
    final LedgerSnowForcing ledger=LedgerSnowForcing.of(statics,model);
    final WeatherRunoffAdapter runoff=new WeatherRunoffAdapter(model);
    final PrecipitationRouter router=PrecipitationRouter.ledgerFromZero(131);
    final PlanetSnowForcingAdapter adapter=new PlanetSnowForcingAdapter(model,ledger,router,
            PlanetSnowForcingAdapter.TemperaturePolicy.surfaceMicroclimate());
    final SurfaceRiverFlowSavedData river=new SurfaceRiverFlowSavedData();

    SnowLedgerStartupTests(){
        var auth=new FullFieldCanopyRunoffDay.Authority("test",model.fingerprint(),router.identity());
        var canopy=SurfaceRiverSliceRoute.dry(auth,START,STOP-START,
                SurfaceRiverSliceRoute.carry(auth,START,null,model.grid.count)).canopy();
        var source=adapter.checkpointSource(POLICY);
        var snow=PlanetSnowpackCheckpoint.advanceSlice(POLICY,
                PlanetSnowpackCheckpoint.empty(source,START-1200),source,START,
                i->new PlanetSnowpackCheckpoint.Day(new org.realisticworldgen.planet.CellPrecipitation(25,0),-2)).state();
        var begin=flow.router().empty(START);
        var bridge=new SnowRunoffBridge.State(snow,GRAPH,START,SnowRunoffBridge.riverStateFingerprint(GRAPH,begin),7);
        river.installSlice(GRAPH,begin,new HydrologySliceRecord(START,STOP,canopy,bridge,null),true);
    }
    LedgerView weather(long from,boolean close,double temp){
        var rain=PrecipitationLedger.of(statics,model,from);
        if(close){
            for(int i=0;i<grid.count();i++)rain.store().addMeans(i,1200,temp,.5,0,0,0,0);
            rain.store().close(from+1200);
        }
        return rain.view(1,0);
    }
    private RiverVolumeRouter.Result route(SurfaceRiverFlowSavedData data,
            SurfaceFullSnowRiverPendingBoundary.SliceResult result,long target) {
        var session=SurfaceFullSnowRouteTransaction.openSlice(data,GRAPH,result);
        var rates=SurfaceFullSnowRouteTransaction.prepareSliceInflow(flow,result.slice());
        var routed=SurfaceFullSnowRouteTransaction.routeSliceBatch(session,flow,target,rates);
        assertTrue(routed.localInflow()>0);
        assertEquals(0,routed.balanceError(),1e-9*Math.max(1,routed.localInflow()));
        return routed;
    }

    private SurfaceFullSnowRiverPendingBoundary.SlicePrepared request(SurfaceRiverFlowSavedData data,LedgerView view) {
        router.bind(view);
        return SurfaceFullSnowSliceHandoff.requestSlice(model,ledger,router,view,data.slice().orElseThrow(),runoff,Runnable::run).join();
    }

    @Test void waitBeforeSchedulingThenResumeOnlyUncreditedTicks() {
        // A reload before any pending credit must not install a spurious dry record either.
        var initial=river.slice().orElseThrow();
        assertNull(SurfaceFullSnowSliceHandoff.requestSlice(model,ledger,router,null,initial,runoff,
                task->fail("first preparation cannot run ahead of the ledger")));
        assertSame(initial,river.slice().orElseThrow());
        var view=weather(START,true,22);
        var original=request(river,view);
        var first=SurfaceFullSnowRiverPendingBoundary.reconcileSlice(river,GRAPH,original);
        route(river,first,CURSOR);
        var tag=SurfaceRiverFlowSavedData.CODEC.encodeStart(NbtOps.INSTANCE,river).getOrThrow();
        var saved=SurfaceRiverFlowSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        var held=saved.slice().orElseThrow();
        for(var unavailable:new LedgerView[]{null,weather(START,false,0)}) {
            router.bind(unavailable);
            assertNull(SurfaceFullSnowSliceHandoff.requestSlice(model,ledger,router,unavailable,held,runoff,
                    task->fail("an unpublished or still-open slice scheduled a worker")));
            assertEquals(tag,SurfaceRiverFlowSavedData.CODEC.encodeStart(NbtOps.INSTANCE,saved).getOrThrow());
        }
        // A real discrepancy must still stop routing, not overwrite the saved pending ledger.
        var incompatible=request(saved,weather(START,true,-25));
        var error=assertThrows(IllegalArgumentException.class,()->
                SurfaceFullSnowRiverPendingBoundary.reconcileSlice(saved,GRAPH,incompatible));
        assertTrue(error.getMessage().contains("persisted pending melt slice differs"));
        assertSame(held,saved.slice().orElseThrow());

        router.bind(view);
        var queue=new java.util.ArrayList<Runnable>();
        var future=SurfaceFullSnowSliceHandoff.requestSlice(model,ledger,router,view,held,runoff,queue::add);
        router.bind(null); // Simulate another publication after the server's decision.
        queue.getFirst().run();
        var resumed=SurfaceFullSnowRiverPendingBoundary.reconcileSlice(saved,GRAPH,future.join());
        assertEquals(CURSOR,resumed.creditedThroughTick());
        var budget=resumed.slice().runoff().budget();
        assertEquals(original.slice().runoff().budget(),budget);
        assertTrue(budget.deliveredM3()>0&&budget.closes());
        var end=route(saved,resumed,STOP);
        var uninterrupted=SurfaceFullSnowRiverPendingBoundary.reconcileSlice(river,GRAPH,original);
        assertEquals(route(river,uninterrupted,STOP),end);
        SurfaceSnowRunoffBoundary.finalizeSlice(saved,GRAPH,resumed.slice());
        var done=saved.slice().orElseThrow();
        assertEquals(STOP,done.bridge().snow().nextWeatherTick());
        assertEquals(STOP,done.bridge().runoffCreditedThroughTick());
        assertNull(done.pending());
        assertThrows(IllegalArgumentException.class,()->SurfaceSnowRunoffBoundary.finalizeSlice(saved,GRAPH,resumed.slice()));
    }

    @Test void genuineGapAndDroppedSliceStillCountMeltWithoutDelivery() {
        for(var source:new PrecipitationRouter[]{PrecipitationRouter.gapFromZero(131),router}) {
            var view=source==router?weather(STOP,false,0):null;
            source.bind(view);
            var dry=SurfaceFullSnowSliceHandoff.requestSlice(model,ledger,source,view,
                    river.slice().orElseThrow(),runoff,Runnable::run).join().slice().runoff();
            assertTrue(dry.gap());
            assertTrue(dry.budget().releasedM3()>0&&dry.budget().closes());
            assertEquals(0.0,dry.budget().deliveredM3());
            assertEquals(dry.budget().releasedM3(),dry.budget().countedM3());
        }
    }
}
