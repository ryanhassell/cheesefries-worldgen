package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.WinterIce.Stage.*;

class WinterIceTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyProperColdAndSlowChannelsCanStartFreezing() {
        assertTrue(WinterIce.starts(-1));
        assertFalse(WinterIce.starts(-.5));
        assertFalse(WinterIce.starts(0));
        assertFalse(WinterIce.starts(Double.NEGATIVE_INFINITY));
        assertFalse(WinterIce.starts(Double.NaN));
        assertTrue(SeasonalIceService.calmEnough(.012));
        assertFalse(SeasonalIceService.calmEnough(.0121));
        assertFalse(SeasonalIceService.calmEnough(Double.NaN));
    }

    @Test void coldAndThawAlwaysPassThroughBrittleIce() {
        var thin=new WinterIce(6,62,FREEZING,0);
        assertSame(thin,thin.advance(WinterIce.FREEZE-1,-3,false));
        var thick=thin.advance(WinterIce.FREEZE,-3,false);
        assertEquals(SOLID,thick.stage());
        assertTrue(thick.stage().solid());
        var mild=thick.advance(Year.TICKS,6,false);
        assertEquals(SOFTENING,mild.stage());
        assertTrue(mild.stage().solid());
        assertSame(mild,mild.advance(mild.since()+WinterIce.SOFTEN-1,2,false));
        var weak=mild.advance(mild.since()+WinterIce.SOFTEN,2,false);
        assertEquals(THAWING,weak.stage());
        assertFalse(weak.stage().solid());
        assertSame(weak,weak.advance(weak.since()+WinterIce.MELT-1,1,false));
        assertNull(weak.advance(weak.since()+WinterIce.MELT,1,false));
    }

    @Test void coldSnapSpeedsHardeningButCannotSkipThinIceAndWarmSpellsResetIt() {
        var thin=new WinterIce(1,-5,FREEZING,0);
        assertSame(thin,thin.advance(WinterIce.DEEP_FREEZE-1,-15,true));
        assertEquals(SOLID,thin.advance(WinterIce.DEEP_FREEZE,-15,true).stage());
        assertSame(thin,thin.advance(WinterIce.DEEP_FREEZE,-1,false));
        var mild=thin.advance(WinterIce.FREEZE,1,false);
        assertEquals(THAWING,mild.stage());
        var renewed=mild.advance(mild.since()+100,-7,true);
        assertEquals(FREEZING,renewed.stage());
        assertSame(renewed,renewed.advance(renewed.since()+200,-7,true));
        var thick=renewed.advance(renewed.since()+WinterIce.FREEZE,-5,false);
        var brief=thick.advance(thick.since()+100,2,false);
        assertEquals(SOLID,brief.advance(brief.since()+50,-1,false).stage());
        assertSame(brief,brief.advance(Long.MAX_VALUE,Double.NaN,false));
        assertEquals(0,brief.advance(0,4,false).since());
    }

    @Test void aFullChunkPreservesEachLocalColumnHeightStageAndClockOnReload() {
        var chunk=new ChunkPos(-23,7);
        var entries=new ArrayList<WinterIce>();
        for(int i=0;i<256;i++) {
            var pos=new BlockPos(-368+i%16,i-53,112+i/16);
            var row=new WinterIce(WinterIce.column(pos),pos.getY(),WinterIce.Stage.values()[i%4],i+3200000000L);
            assertTrue(row.at(pos));
            assertFalse(row.at(pos.above()));
            assertEquals(pos,row.position(chunk));
            entries.add(row);
        }
        var encoded=WinterIce.CODEC.encodeStart(JsonOps.INSTANCE,List.copyOf(entries)).getOrThrow();
        assertEquals(entries,WinterIce.CODEC.parse(JsonOps.INSTANCE,encoded).getOrThrow());
        assertEquals(256,entries.stream().map(WinterIce::column).distinct().count());
    }
}
