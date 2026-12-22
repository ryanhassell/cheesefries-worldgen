package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PanStock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PanSweepReloadTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static GoldPanSavedData bed() {
        var data=new GoldPanSavedData();
        for(int i=0;i<26;i++) data.stock().pan(4*i-52,-3,0);
        assertEquals(130,data.stock().size());
        return data;
    }

    private static CompoundTag save(GoldPanSavedData data) {
        return GoldPanSavedData.CODEC.encodeStart(NbtOps.INSTANCE,data).getOrThrow().asCompound().orElseThrow();
    }

    private static GoldPanSavedData reload(CompoundTag tag) {
        return GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
    }

    private static List<Long> sweep(GoldPanSavedData data,int step) {
        var seen=new ArrayList<Long>();
        long now=PanStock.SWEEP_PHASE+(long)step*PanStock.SWEEP_PERIOD;
        data.touch(now);
        data.stock().sweep(now,PanStock.SWEEP_BUDGET,(x,z)->{
            seen.add(PanStock.key(x,z));
            return 600;
        });
        return seen;
    }

    @Test void reloadingCannotAccelerateFloodRestockOrStarveLaterColumns() {
        var continuous=bed();
        var resumed=bed();
        for(int step=0;step<6;step++) {
            var expected=sweep(continuous,step);
            var observed=sweep(resumed,step);
            assertEquals(PanStock.SWEEP_BUDGET,observed.size());
            assertEquals(expected.getFirst(),observed.getFirst(),"first column at sweep "+step);
            assertEquals(expected,observed);
            assertEquals(continuous.rows(),resumed.rows());
            resumed=reload(save(resumed));
        }
        assertEquals(130,resumed.stock().size());
    }

    @Test void cursorStillOrdersTheSweepAfterItsColumnRestocked() {
        var data=bed();
        var keys=new ArrayList<>(data.stock().entries().keySet());
        long last=keys.get(PanStock.SWEEP_BUDGET-1);
        data.stock().put(last,new PanStock.Entry(.4f,0,(short)(PanStock.FLOOD_TICKS-PanStock.SWEEP_TICKS)));
        sweep(data,0);
        assertFalse(data.stock().entries().containsKey(last));
        var resumed=reload(save(data));
        assertEquals(keys.get(PanStock.SWEEP_BUDGET),sweep(resumed,1).getFirst());
    }

    @Test void schemaOneWithoutCursorKeepsRowsAndStartsAtTheOriginalFirstColumn() {
        var data=bed();
        var first=sweep(data,0);
        var tag=save(data);
        tag.remove("sweep_cursor");
        var resumed=reload(tag);
        assertEquals(data.rows(),resumed.rows());
        assertEquals(first,sweep(resumed,1));
    }
}
