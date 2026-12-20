package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.chunk.CarvingMask;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CarvingMaskTests {
    record Run(int x,int z,int bottom,int top) {}

    @Test void verticalRunsIncludeTheLimitsAndSeparateSolidGaps() {
        var mask=new CarvingMask(-63,703);
        mask.carve(15,703,0);
        mask.carve(15,702,0);
        mask.carve(15,700,0);
        mask.carve(15,-63,0);
        mask.carve(0,0,15);
        var runs=new ArrayList<Run>();
        CarverWater.visitRuns(mask,(x,z,lo,hi)->runs.add(new Run(x,z,lo,hi)));
        assertEquals(List.of(new Run(0,15,0,0),new Run(15,0,702,703),
                new Run(15,0,700,700),new Run(15,0,-63,-63)),runs);
    }

    @Test void aShieldedCellSplitsTheWaterPath() {
        var mask=new CarvingMask(-4,4);
        for(int y=-4;y<=4;y++) mask.carve(2,y,13);
        mask.applyFilter((x,y,z)->y!=0);
        var runs=new ArrayList<Run>();
        CarverWater.visitRuns(mask,(x,z,lo,hi)->runs.add(new Run(x,z,lo,hi)));
        assertEquals(List.of(new Run(2,13,1,4),new Run(2,13,-4,-1)),runs);
    }
}
