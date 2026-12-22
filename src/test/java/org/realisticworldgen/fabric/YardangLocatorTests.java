package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class YardangLocatorTests {
    private final PlanetModel model=new PlanetModel(46,
            new PlanetConfig(16384,64,16,.5,.7,.45,63,PlanetConfig.Topology.BOUNDED,true));
    private final PlanetSites.Kind kind=PlanetSites.kind("yardangs");

    private PlanetSites.Result find(double x,double z,double radius,int limit) {
        var result=kind.search().find(new PlanetSites.Query(model,x,z,radius,limit,Long.MAX_VALUE));
        assertTrue(result.complete());
        return result;
    }

    @Test void nearUsesTheCrestEvenWhenTheFieldCentreIsOutsideTheRadius() {
        var fields=model.yardangs().fields();
        var all=find(0,0,PlanetSites.wholePlanet(model),fields.size());
        assertEquals(4,all.hits().size());
        for(var hit:all.hits()) {
            var s=hit.site();
            double x=s.x()+.5,z=s.z()+.5;
            assertTrue(model.yardangs().claims(s.x(),s.y()-1,s.z()));
            assertTrue(model.yardangs().claims(PlanetSites.centre(s.x()),PlanetSites.centre(s.y()),PlanetSites.centre(s.z())));
            assertTrue(fields.stream().noneMatch(f->Math.hypot(f.x()-x,f.z()-z)<=16));
            assertEquals(java.util.List.of(new PlanetSites.Hit(s,0)),find(x,z,16,1).hits());
            assertEquals(java.util.List.of(new PlanetSites.Hit(s,16)),find(x+16,z,16,1).hits());
            assertTrue(find(x+16.01,z,16,1).hits().isEmpty());
        }
    }

    @Test void nearestCannotStopAtTheFirstFieldCentre() {
        // The first centre is 734 blocks away but its crest is 719 away.
        // The second centre is 778 away and has the nearer crest, 677 away.
        double x=4598.5,z=-4819.5;
        double radius=PlanetSites.nearestRadius(kind,model,x,z);
        var all=find(x,z,radius,model.yardangs().fields().size());
        assertEquals(4,all.examined());
        var best=all.hits().getFirst();
        assertEquals(5122,best.site().x());
        assertEquals(-5248,best.site().z());
        assertEquals(Math.hypot(524,428),best.distance(),1e-9);
        assertEquals(best,find(x,z,radius,1).hits().getFirst());
    }
}
