package org.realisticworldgen.fabric;

import java.util.Comparator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class YardangLocatorTests {
    private final PlanetModel model=new PlanetModel(20,
            new PlanetConfig(16384,64,16,.5,.7,.45,63,PlanetConfig.Topology.BOUNDED,true));
    private final PlanetSites.Kind kind=PlanetSites.kind("yardangs");

    private PlanetSites.Result find(PlanetModel model,double x,double z,double radius,int limit) {
        var result=kind.search().find(new PlanetSites.Query(model,x,z,radius,limit,Long.MAX_VALUE));
        assertTrue(result.complete());
        return result;
    }

    @Test void nearUsesTheCrestEvenWhenTheFieldCentreIsOutsideTheRadius() {
        // Six fields, five with claimed crests on the locator's sampling spokes.
        checkCrests(model,5);
    }

    @Test void preShelfRecoveryKeepsOriginalCrestsAndRanking() throws ReflectiveOperationException {
        var legacy=LocatorRangeTests.preShelf(46,model.config);
        checkCrests(legacy,4);
        checkNearest(legacy,4598.5,-4819.5,4,5122,-5248,Math.hypot(524,428));
    }

    private void checkCrests(PlanetModel model,int expected) {
        var fields=model.yardangs().fields();
        var all=find(model,0,0,PlanetSites.wholePlanet(model),fields.size());
        assertEquals(expected,all.hits().size());
        for(var hit:all.hits()) {
            var s=hit.site();
            double x=s.x()+.5,z=s.z()+.5;
            assertTrue(model.yardangs().claims(s.x(),s.y()-1,s.z()));
            assertTrue(model.yardangs().claims(PlanetSites.centre(s.x()),PlanetSites.centre(s.y()),PlanetSites.centre(s.z())));
            assertTrue(fields.stream().noneMatch(f->Math.hypot(f.x()-x,f.z()-z)<=16));
            assertEquals(java.util.List.of(new PlanetSites.Hit(s,0)),find(model,x,z,16,1).hits());
            assertEquals(java.util.List.of(new PlanetSites.Hit(s,16)),find(model,x+16,z,16,1).hits());
            assertTrue(find(model,x+16.01,z,16,1).hits().isEmpty());
        }
    }

    @Test void nearestCannotStopAtTheFirstFieldCentre() {
        // The two centres are 490 and 553 blocks away. Their crests are 650 and 374 away.
        checkNearest(model,-3101.5,2720.5,6,-3102,2346,374);
    }

    private void checkNearest(PlanetModel model,double x,double z,int examined,int bx,int bz,double distance) {
        double radius=PlanetSites.nearestRadius(kind,model,x,z);
        var fields=model.yardangs().fields().stream()
                .sorted(Comparator.comparingDouble(f->Math.hypot(f.x()-x,f.z()-z))).toList();
        var all=find(model,x,z,radius,fields.size());
        assertEquals(examined,all.examined());
        var best=all.hits().getFirst();
        assertEquals(bx,best.site().x());
        assertEquals(bz,best.site().z());
        assertEquals(distance,best.distance(),1e-9);
        // The winner must lie outside the first field's probe reach and inside the second's.
        assertTrue(Math.hypot(fields.get(0).x()-bx-.5,fields.get(0).z()-bz-.5)>200);
        assertTrue(Math.hypot(fields.get(1).x()-bx-.5,fields.get(1).z()-bz-.5)<=200);
        var other=all.hits().get(1);
        assertTrue(Math.hypot(fields.get(0).x()-other.site().x()-.5,fields.get(0).z()-other.site().z()-.5)<=200);
        assertTrue(other.distance()>best.distance());
        assertEquals(best,find(model,x,z,radius,1).hits().getFirst());
    }
}
