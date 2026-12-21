package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;

import static org.junit.jupiter.api.Assertions.*;

class SodaShallowsTests {
    @Test void adjacentChunksCanShareALakeAcrossACoarseBoundary() {
        for(var size:PlanetConfig.Size.values()) {
            var grid=new PlanetGrid(size.config());
            int lake=grid.cellAt(0,8);
            assertTrue(DryColdDecoration.nearHotLake(grid,-16,0,i->i==lake));
            assertTrue(DryColdDecoration.nearHotLake(grid,0,0,i->i==lake));
            int far=grid.neighbor(lake,6,0);
            assertFalse(DryColdDecoration.nearHotLake(grid,0,0,i->i==far));
            assertFalse(DryColdDecoration.nearHotLake(grid,0,0,i->false));
        }
    }

    @Test void narrowCellsIncludeTheLakeRingBeyondBothEndsOfTheChunk() {
        var grid=new PlanetGrid(new PlanetConfig(4096,1024,8,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        int west=grid.neighbor(grid.cellAt(-2048,0),-1,0);
        int east=grid.neighbor(grid.cellAt(-2033,15),1,0);
        assertTrue(DryColdDecoration.nearHotLake(grid,-2048,0,i->i==west));
        assertTrue(DryColdDecoration.nearHotLake(grid,-2048,0,i->i==east));
    }
}
