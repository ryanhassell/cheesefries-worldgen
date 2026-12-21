package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceModelOwnershipTests {
    @Test void oldRuntimeCannotSupplyTheNextPlanetsBeachOrHeadwaters() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var config=new PlanetConfig(4096,32,8,.55,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var previous=new PlanetModel(848,config);
        var current=new PlanetModel(847,config);
        var old=new PlanetChunkGenerator.SurfaceDetails(previous);
        var sand=old.sands();
        var heads=old.riverHeads();
        var active=new PlanetChunkGenerator.SurfaceDetails(current);
        assertNull(current.derived(Sands.class));

        int x=-896,z=-624;
        var beach=current.column(x,z);
        assertEquals(Shores.Kind.BEACH,Shores.at(current,x,z,beach));
        assertEquals(Sediment.SAND,Shores.sediment(current,x,z,beach));
        assertEquals(Sands.Kind.CORAL,GroundCover.sand(sand,63,x,z,beach));
        assertEquals(Sands.Kind.TAN,GroundCover.sand(active.sands(),63,x,z,beach));
        assertSame(Sands.of(current),active.sands());
        assertNotEquals(heads.planCount(),active.riverHeads().planCount());
        assertEquals(new RiverHeadDecoration(current).planCount(),active.riverHeads().planCount());

        // Late reads from the previous runtime cannot evict or populate current data.
        var currentHeads=active.riverHeads();
        assertSame(sand,old.sands());
        assertSame(heads,old.riverHeads());
        assertSame(currentHeads,active.riverHeads());
        assertSame(Sands.of(current),active.sands());
    }
}
