package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;

import static org.junit.jupiter.api.Assertions.*;

class StonyDesertReachTests {
    @Test void warpedPavementContinuesIntoTheLastRowOfThePreviousChunk() {
        var model=new PlanetModel(848,new PlanetConfig(4096,192,8,.5,.6,.45,63,
                PlanetConfig.Topology.WRAPPED,true,.25,0));
        var desert=StonyDesert.of(model);
        // The field bends back across z=20496. Its source cell is beyond the
        // two-cell shortcut on the north side, but both rows have real cover.
        for(int x=-1256;x<-1232;x++) for(int z=20495;z<=20496;z++) {
            var s=model.column(x,z);
            assertTrue(desert.weight(s,x,z)>0);
        }
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1264,20496));
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1248,20496));
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1264,20480));
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1248,20480));
        assertFalse(StonyDesertBlocks.reachesChunk(model,desert,0,0));
    }
}
