package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverVolumeRouter;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RiverStorageValidationTests {
    private static RiverVolumeRouter graph(double capacity) {
        return new RiverVolumeRouter(List.of(new RiverVolumeRouter.Reach(9,1,capacity,.1),
                new RiverVolumeRouter.Reach(1,RiverVolumeRouter.EXPORT,12,.2)));
    }

    @Test void stableLedgerReusesTheImmutableSnapshotWithoutChangingTheSave() {
        var router=graph(4);
        var source=new SurfaceRiverFlowSavedData();
        source.set(7,new RiverVolumeRouter.Snapshot(20,Map.of(1L,2.5,9L,4.0)));
        var codec=SurfaceRiverFlowSavedData.CODEC;
        var tag=codec.encodeStart(NbtOps.INSTANCE,source).getOrThrow();
        var data=codec.parse(NbtOps.INSTANCE,tag).getOrThrow();
        var expected=router.restore(data.snapshot());
        for(int i=0;i<200;i++)assertSame(data.snapshot(),data.validatedSnapshot(router));
        assertFalse(data.isDirty());
        assertEquals(tag,codec.encodeStart(NbtOps.INSTANCE,data).getOrThrow());
        var inflow=Map.of(1L,0.0,9L,.1);
        assertEquals(router.advance(expected,220,inflow),router.advance(data.validatedSnapshot(router),220,inflow));
    }

    @Test void replacementAtTheSameTickStillRequiresACompleteValidGraph() {
        var data=new SurfaceRiverFlowSavedData();
        var router=graph(4);
        for(var damaged:List.of(Map.of(1L,1.0),Map.of(1L,1.0,8L,0.0),Map.of(1L,1.0,9L,4.01))) {
            data.set(7,router.empty(20));
            assertEquals(router.empty(20),data.validatedSnapshot(router));
            data.set(7,new RiverVolumeRouter.Snapshot(20,damaged));
            for(int attempt=0;attempt<2;attempt++)
                assertThrows(IllegalArgumentException.class,()->data.validatedSnapshot(router));
        }
    }

    @Test void identicalReachIdsDoNotProveEqualCapacity() {
        var data=new SurfaceRiverFlowSavedData();
        data.set(7,new RiverVolumeRouter.Snapshot(20,Map.of(1L,0.0,9L,4.0)));
        var large=graph(4);
        var small=graph(3);
        data.validatedSnapshot(large);
        assertThrows(IllegalArgumentException.class,()->data.validatedSnapshot(small));
        assertSame(data.snapshot(),data.validatedSnapshot(large));
    }
}
