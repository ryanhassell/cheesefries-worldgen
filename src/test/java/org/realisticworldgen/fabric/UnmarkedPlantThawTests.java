package org.realisticworldgen.fabric;

import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.SnowloggedVegetationBlock.Kind;

import static org.junit.jupiter.api.Assertions.*;

class UnmarkedPlantThawTests {
    private static final long POS=new BlockPos(31,70,0).asLong();
    private final SurfaceStormSnowSavedData storm=new SurfaceStormSnowSavedData();
    private SurfaceSnowMarkerSavedData markers=new SurfaceSnowMarkerSavedData();

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private int target(Kind kind,int depth,long pending) {
        return SurfaceWeatherThawService.unmarkedPlantTarget(kind,depth,POS,markers,storm,847,13,pending);
    }

    @Test void lastUnmarkedLayerCanRestoreItsPlantOnADryDay() {
        assertEquals(0,SurfaceSnowProjectionService.accumulationTarget(1,0,false));
        for(int depth=8;depth>0;depth--) assertEquals(depth-1,target(Kind.SNOW,depth,0));
        for(int invalid:new int[]{0,9,16}) assertEquals(-1,target(Kind.SNOW,invalid,0));
        assertEquals(-1,target(null,1,0));
        assertEquals(-1,target(Kind.POWDER,1,0));
        assertEquals(-1,target(Kind.SNOW,1,1));
    }

    @Test void savedOwnershipInEitherCellAndStormFloorsKeepControl() {
        assertTrue(storm.record(847,13,POS,1));
        assertEquals(-1,target(Kind.SNOW,1,0));
        storm.retire(POS);
        assertEquals(0,target(Kind.SNOW,1,0));
        for(int owner:new int[]{13,14}) {
            markers.set(new SurfaceSnowMarkerSavedData.State(847,
                    Map.of(owner,new SurfaceSnowMarkerSavedData.Cell(9,Map.of(POS,1)))));
            var codec=SurfaceSnowMarkerSavedData.CODEC;
            markers=codec.parse(NbtOps.INSTANCE,codec.encodeStart(NbtOps.INSTANCE,markers).getOrThrow()).getOrThrow();
            assertEquals(-1,target(Kind.SNOW,2,0));
        }
    }
}
