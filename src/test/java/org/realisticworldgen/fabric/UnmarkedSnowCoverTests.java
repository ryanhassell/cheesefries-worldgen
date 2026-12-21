package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.WeatherLoggedCoverData.*;

class UnmarkedSnowCoverTests {
    private static final long MODEL=847;
    private final SurfaceSnowMarkerSavedData markers=new SurfaceSnowMarkerSavedData();
    private final SurfaceStormSnowSavedData storm=new SurfaceStormSnowSavedData();

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Entry snow() {
        return new Entry(new BlockPos(-1,70,0).asLong(),Blocks.OAK_SLAB.defaultBlockState(),
                Kind.SNOW,1,true,Timing.NONE);
    }

    private boolean eligible(Entry entry,long pending) {
        return SurfaceWeatherThawService.unmarkedSnowCover(entry,markers,storm,MODEL,13,pending);
    }

    @Test void waitForWeatherClockAfterThreeDaysOfSleep() {
        var policy=WeatherClockService.POLICY;
        var source=new WeatherClock.Source(1,2,MODEL,243);
        var state=WeatherClock.initial(policy,source,9*Year.TICKS_A_DAY,0);
        var entry=snow();
        long wake=12*Year.TICKS_A_DAY;
        state=WeatherClock.advance(policy,source,state,wake,1).state();
        assertTrue(state.pendingTicks()>0);
        while(state.pendingTicks()>0) {
            assertFalse(eligible(entry,state.pendingTicks()));
            state=WeatherClock.advance(policy,source,state,wake,1).state();
        }
        assertEquals(wake,state.processedWeatherTick());
        assertTrue(eligible(entry,state.pendingTicks()));
    }

    @Test void authorAndWeatherOwnershipSurviveReload() {
        var entry=snow();
        assertFalse(eligible(entry.withNatural(false),0));
        for(var kind:java.util.List.of(Kind.POWDER,Kind.ICE,Kind.PUDDLE))
            assertFalse(eligible(entry.withKind(kind,1),0));
        assertTrue(storm.record(MODEL,13,entry.position(),1));
        assertFalse(eligible(entry,0));
        storm.retire(entry.position());
        assertTrue(eligible(entry,0));
        for(int owner:new int[]{13,14}) {
            markers.set(new SurfaceSnowMarkerSavedData.State(MODEL,
                    Map.of(owner,new SurfaceSnowMarkerSavedData.Cell(9,Map.of(entry.position(),1)))));
            var codec=SurfaceSnowMarkerSavedData.CODEC;
            var saved=codec.parse(NbtOps.INSTANCE,codec.encodeStart(NbtOps.INSTANCE,markers).getOrThrow()).getOrThrow();
            assertFalse(SurfaceWeatherThawService.unmarkedSnowCover(entry,saved,storm,MODEL,13,0));
        }
    }
}
