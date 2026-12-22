package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PanFloodFrameTests {
    private static WeatherFrame frame(int step) {
        var grid=new AtmosGrid(1,8,512,1,4096,Topology.BOUNDED);
        return FrameQuantizer.build(new AtmosState(step,1,grid.count()),new AtmosDiagnostics(grid.count()),
                grid,847,.25f,.5f,0);
    }

    private static RainPuddleService.RainFrame rain(Health health,int a,int b,long target) {
        var snapshot=new AtmosphereService.AtmosphereSnapshot(health,"fixture",frame(a),frame(b),null,
                b,target,a*100L,Long.MIN_VALUE,0,0,0,0,0,0,0,0,null,null,null);
        return new RainPuddleService.RainFrame(snapshot,target);
    }

    private static GoldPanSavedData reload(GoldPanSavedData data) {
        var tag=GoldPanSavedData.CODEC.encodeStart(NbtOps.INSTANCE,data).getOrThrow();
        return GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
    }

    @Test void unavailableSweepsPreserveSavedFloodUntilNextLiveReading() {
        var data=new GoldPanSavedData();
        data.stock().pan(10,20,0);
        for(int step=0;step<5;step++) {
            int a=step*2;
            long now=PanStock.SWEEP_PHASE+step*PanStock.SWEEP_PERIOD;
            GoldPanStockService.sweep(data,now,rain(Health.RUNNING,a,a+1,now),(x,z)->600);
        }
        data=reload(data);
        assertEquals(1000,data.stock().entry(10,20).wetTicks());
        long now=1037;
        for(var unavailable:new RainPuddleService.RainFrame[]{
                new RainPuddleService.RainFrame(null,1037),
                rain(Health.RUNNING,12,12,1200),
                rain(Health.RUNNING,12,13,1437),
                rain(Health.CATCHING_UP,16,17,1637)}) {
            long prior=data.now();
            GoldPanStockService.sweep(data,now,unavailable,(x,z)->fail("sampled unavailable weather"));
            assertFalse(data.isDirty());
            assertEquals(prior,data.now());
            data=reload(data);
            assertEquals(1000,data.stock().entry(10,20).wetTicks());
            now+=PanStock.SWEEP_PERIOD;
        }
        GoldPanStockService.sweep(data,now,rain(Health.RUNNING,18,19,now),(x,z)->600);
        assertTrue(data.isDirty());
        assertEquals(0,reload(data).stock().size());
    }

    @Test void missingFrameDoesNotSkipColumnsAndRealDryReadingDebitsOnlyOnce() {
        var data=new GoldPanSavedData();
        for(int x=0;x<=PanStock.SWEEP_BUDGET;x++)
            data.stock().put(PanStock.key(x,20),new PanStock.Entry(.4f,0,(short)1000));
        data=reload(data);
        GoldPanStockService.sweep(data,1037,new RainPuddleService.RainFrame(null,1037),(x,z)->0);
        data=reload(data);
        assertEquals(Long.MIN_VALUE,data.stock().sweepCursor());
        var samples=new AtomicInteger();
        GoldPanStockService.sweep(data,1237,rain(Health.RUNNING,12,13,1237),(x,z)->{
            samples.incrementAndGet();
            return 0;
        });
        assertEquals(PanStock.SWEEP_BUDGET,samples.get());
        data=reload(data);
        assertEquals(PanStock.key(PanStock.SWEEP_BUDGET-1,20),data.stock().sweepCursor());
        assertEquals(800,data.stock().entry(0,20).wetTicks());
        assertEquals(1000,data.stock().entry(PanStock.SWEEP_BUDGET,20).wetTicks());
    }
}
