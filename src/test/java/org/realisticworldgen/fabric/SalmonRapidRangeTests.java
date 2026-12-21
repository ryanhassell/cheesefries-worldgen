package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SalmonRapidRangeTests {
    // RiverLifeCommandTests fixture. No Level, chunk source, mobs or server.
    private final PlanetModel model=new PlanetModel(847,new PlanetConfig(4096,96,12,.50,.65,.45,63,
            PlanetConfig.Topology.BOUNDED,true,1.2,.5));
    private final PlanetSites.Search search=PlanetSites.kind("salmon_rapid").search();

    private PlanetSites.Result find(double x,double z,double radius,int limit) {
        return search.find(new PlanetSites.Query(model,x,z,radius,limit,Long.MAX_VALUE));
    }

    @Test void outsideLandingNeverRequestsItsChannelAndTheBoundaryIsInclusive() {
        var miss=find(-494.25,937.5,16,3);
        assertTrue(miss.complete());
        assertTrue(miss.hits().isEmpty());
        assertEquals(0,miss.examined(),"A landing 16.25 blocks away cannot qualify for a 16-block radius");
        var edge=find(-494.5,937.5,16,3);
        assertEquals(1,edge.examined());
        var hit=edge.hits().getFirst();
        assertEquals(16,hit.distance());
        assertEquals(-511,hit.site().x());
        assertEquals(937,hit.site().z());
        assertEquals(81,hit.site().y());
    }

    @Test void nearestNeedsOnlyOneValidProbeAndKeepsMidpointTieOrder() {
        double radius=PlanetSites.wholePlanet(model);
        // Both block centres are equidistant. The raw midpoint in the east was closer.
        var tied=find(-598.5,943,radius,3);
        assertEquals(2,tied.hits().size());
        assertEquals(tied.hits().getFirst().distance(),tied.hits().getLast().distance());
        assertEquals(-511,tied.hits().getFirst().site().x());
        assertEquals(-687,tied.hits().getLast().site().x());
        var first=find(-598.5,943,radius,1);
        assertEquals(tied.hits().getFirst(),first.hits().getFirst());
        assertEquals(1,first.examined());
        // A tenth of a block west reverses landing order before it reverses midpoint order.
        var west=find(-598.6,943,radius,1);
        assertEquals(tied.hits().getLast().site(),west.hits().getFirst().site());
        assertEquals(1,west.examined());
    }
}
