package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.BlockFields;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocatorRangeTests {
    private final PlanetModel model=new PlanetModel(99,PlanetConfig.Size.SMALL.config());

    @Test void expiredSearchDoesNotEnumerateOrReportAnEmptyPlanet() {
        var q=new PlanetSites.Query(model,0,0,2048,3,Long.MIN_VALUE);
        var calls=new AtomicInteger();
        var cells=PlanetSites.cells((m,c)->{calls.incrementAndGet();return false;},(m,c)->List.of(),m->"empty");
        var sites=PlanetSites.sites(m->{calls.incrementAndGet();return List.of();},(m,i)->new double[2],(m,i)->List.of(),0,m->"empty");
        for(var search:List.<PlanetSites.Search>of(cells,sites,PlanetSites::springSearch)) {
            var r=search.find(q);
            assertEquals(0,calls.get());
            assertFalse(r.complete());
            assertNull(r.absence());
            assertFalse(r.sampledMiss());
        }
    }

    @Test void aNearerLandingWinsEvenWhenTheFartherCellWasProbedFirst() {
        int a=model.grid.cellAt(1,1),b=model.grid.cellAt(65,1);
        assertNotEquals(a,b);
        var search=PlanetSites.cells((m,c)->c==a||c==b,
                (m,c)->List.of(new PlanetSites.Site(c==a?1:64,90,32,"")),m->"empty");
        for(int limit:new int[]{1,3}) {
            var r=search.find(new PlanetSites.Query(model,63.5,32.5,128,limit,Long.MAX_VALUE));
            assertEquals(1,r.hits().size());
            assertEquals(1,r.hits().getFirst().distance());
        }
    }

    @Test void timeoutAfterOneProbeKeepsItsNearestConfirmedLanding() {
        int origin=model.grid.cellAt(1,1),neighbour=model.grid.cellAt(65,1);
        var count=new AtomicInteger();
        var q=new PlanetSites.Query(model,32.5,32.5,2048,3,System.nanoTime()+250_000_000L);
        var search=PlanetSites.cells((m,c)->c==origin||c==neighbour,
                (m,c)->{
                    count.incrementAndGet();
                    while(!q.expired()) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L);
                    return List.of(new PlanetSites.Site(50,85,32,""),new PlanetSites.Site(33,87,32,""));
                },m->"empty");
        var result=search.find(q);
        assertEquals(1,count.get());
        assertFalse(result.complete());
        assertNull(result.absence());
        assertEquals(1,result.hits().size());
        assertEquals(1,result.hits().getFirst().distance());
    }

    @Test void warpedRubbleCanCrossTheCoarseCellBoundary() {
        int x=4232,z=4584;
        var fields=BlockFields.of(model);
        assertTrue(fields.cellPotential(model.grid.cellAt(x,z))<=BlockFields.BAR);
        assertTrue(fields.weight(model.column(x,z),x,z)>0);
        var q=new PlanetSites.Query(model,x+.5,z+.5,16,3,Long.MAX_VALUE,
                (qx,qy,qz)->fields.claims(qx*4+2,qy*4+2,qz*4+2));
        var hit=PlanetSites.kind("block_field").search().find(q).hits().getFirst();
        assertTrue(hit.distance()<=16);
        var s=hit.site();
        assertTrue(fields.weight(model.column(s.x(),s.z()),s.x(),s.z())>0);
    }

    @Test void aSingleWinningQuartOffTheOriginIsFoundAndTheRangeIsEnforced() {
        int x=2950,z=4666;
        var bogs=model.peatBogs();
        var search=PlanetSites.kind("peat_bogs").search();
        PlanetSites.Claim claim=(qx,qy,qz)->qx==(x>>2)&&qz==(z>>2)&&bogs.claims(qx*4+2,qy*4+2,qz*4+2);
        var in=search.find(new PlanetSites.Query(model,x+12.5,z+.5,16,3,Long.MAX_VALUE,claim));
        assertEquals(1,in.hits().size());
        var hit=in.hits().getFirst();
        assertEquals(x>>2,hit.site().x()>>2);
        assertEquals(z>>2,hit.site().z()>>2);
        assertTrue(hit.distance()>0&&hit.distance()<=16);
        var out=search.find(new PlanetSites.Query(model,x+20.5,z+.5,16,3,Long.MAX_VALUE,claim));
        assertTrue(out.complete());
        assertTrue(out.hits().isEmpty());
    }

    @Test void dryPeatBeyondTheLastSamplingSpokeStillCounts() {
        int x=2950,z=4666;
        var bogs=model.peatBogs();
        assertFalse(bogs.column(x,z).pool());
        var q=new PlanetSites.Query(model,x+.5,z+.5,16,3,Long.MAX_VALUE,
                (qx,qy,qz)->bogs.claims(qx*4+2,qy*4+2,qz*4+2));
        var hit=PlanetSites.kind("peat_bogs").search().find(q).hits().getFirst();
        assertTrue(hit.distance()<=16);
        var s=hit.site();var col=bogs.column(s.x(),s.z());
        assertFalse(col.pool());
        assertEquals(col.top+1,s.y());
    }

    private void checkLocalLanding(String kind,int x,int y,int z) {
        var search=PlanetSites.kind(kind).search();
        PlanetSites.Claim onlyHere=(qx,qy,qz)->qx==(x>>2)&&qy==(y>>2)&&qz==(z>>2);
        var result=search.find(new PlanetSites.Query(model,x+.5,z+.5,16,1,Long.MAX_VALUE,onlyHere));
        assertTrue(result.complete());
        assertEquals(1,result.hits().size());
        var site=result.hits().getFirst().site();
        assertEquals(x,site.x());
        assertEquals(y,site.y());
        assertEquals(z,site.z());
        var refused=search.find(new PlanetSites.Query(model,x+.5,z+.5,2048,1,Long.MAX_VALUE,(a,b,c)->false));
        assertTrue(refused.hits().isEmpty());
    }

    @Test void insideAStoneForestAwayFromTheFieldCentre() {
        checkLocalLanding("stone_forests",-2170,105,-141);
    }

    @Test void besideChimneysAwayFromTheTallestCap() {
        checkLocalLanding("fairy_chimneys",-6489,105,627);
    }

    @Test void insideAGlassLobeAwayFromTheMainTongueSample() {
        checkLocalLanding("obsidian_flows",-1663,84,1365);
    }
}
