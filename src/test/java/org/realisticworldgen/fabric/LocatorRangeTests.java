package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.BlockFields;
import org.realisticworldgen.planet.GeyserBasins;
import org.realisticworldgen.planet.HotSprings;
import org.realisticworldgen.planet.PeatBogs;
import org.realisticworldgen.planet.PrairiePotholes;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocatorRangeTests {
    private final PlanetModel model=new PlanetModel(99,PlanetConfig.Size.SMALL.config());

    @Test void missingHabitatGeneratorCannotOfferModelOnlyDamsOrHolts() {
        org.junit.jupiter.api.Assumptions.assumeFalse(AnimalHabitats.enabled());
        for(String name:List.of("beaver_dam","otter_holt")) {
            var search=PlanetSites.kind(name).search();
            var q=new PlanetSites.Query(model,0,0,PlanetSites.wholePlanet(model),1,Long.MAX_VALUE);
            var result=search.find(q);
            assertTrue(result.complete());
            assertTrue(result.hits().isEmpty());
            assertNotNull(result.absence());
            assertEquals(0,result.examined());
            assertEquals(0,result.candidates());
            var expired=search.find(new PlanetSites.Query(model,0,0,16,1,Long.MIN_VALUE));
            assertFalse(expired.complete());
            assertNull(expired.absence());
        }
    }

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

    private record BogTarget(int x,int z,PeatBogs.Column column) {}

    /** Pick dry peat independently of the locator. The last spoke ends at 80% of the
     *  radius. Leave a full query radius plus a block for rounding beyond it. */
    private BogTarget dryBogEdge() {
        var bogs=model.peatBogs();
        for(var b:bogs.bogs()) for(int a=0;a<16;a++) {
            double angle=a*Math.PI/8,r=.8*b.radius()+20;
            int x=PlanetSites.centre((int)Math.floor(b.x()+r*Math.cos(angle)));
            int z=PlanetSites.centre((int)Math.floor(b.z()+r*Math.sin(angle)));
            if(Math.hypot(x+.5-b.x(),z+.5-b.z())<=.8*b.radius()+17) continue;
            var c=bogs.column(x,z);
            if(c!=null&&c.bog.id()==b.id()&&!c.pool()&&bogs.claims(x,PlanetSites.centre(c.top+1),z))
                return new BogTarget(x,z,c);
        }
        return fail("SMALL 99 has no dry, claimed quart beyond the outer peat sampling ring");
    }

    @Test void aSingleWinningQuartOffTheOriginIsFoundAndTheRangeIsEnforced() {
        var target=dryBogEdge();
        int x=target.x(),z=target.z(),y=target.column().top+1;
        var search=PlanetSites.kind("peat_bogs").search();
        PlanetSites.Claim claim=(qx,qy,qz)->qx==(x>>2)&&qy==(y>>2)&&qz==(z>>2);
        var in=search.find(new PlanetSites.Query(model,x+12.5,z+.5,16,3,Long.MAX_VALUE,claim));
        assertTrue(in.complete());
        assertEquals(1,in.hits().size());
        var hit=in.hits().getFirst();
        assertEquals(x,hit.site().x());
        assertEquals(z,hit.site().z());
        assertEquals(y,hit.site().y());
        assertEquals(12,hit.distance());
        var out=search.find(new PlanetSites.Query(model,x+20.5,z+.5,16,3,Long.MAX_VALUE,claim));
        assertTrue(out.complete());
        assertTrue(out.hits().isEmpty());
    }

    @Test void dryPeatBeyondTheLastSamplingSpokeStillCounts() {
        var target=dryBogEdge();
        var bogs=model.peatBogs();
        var q=new PlanetSites.Query(model,target.x()+.5,target.z()+.5,16,3,Long.MAX_VALUE,
                (qx,qy,qz)->bogs.claims(qx*4+2,qy*4+2,qz*4+2));
        var result=PlanetSites.kind("peat_bogs").search().find(q);
        assertTrue(result.complete());
        assertFalse(result.hits().isEmpty());
        var hit=result.hits().getFirst();
        assertTrue(hit.distance()<=16);
        var s=hit.site();var col=bogs.column(s.x(),s.z());
        assertNotNull(col);
        assertEquals(target.column().bog.id(),col.bog.id());
        assertFalse(col.pool());
        assertEquals(col.top+1,s.y());
        assertTrue(q.matches(s.x(),s.y(),s.z()));
    }

    @Test void aGeyserSearchOverWaterFindsDryGroundAndRespectsBiomeExclusions() {
        var basins=model.geyserBasins();
        var pool=basins.fields().stream().flatMap(b->b.geysers().stream().filter(g->
                !g.spouter()&&Math.hypot(g.x()-b.x(),g.z()-b.z())>18
                        &&basins.pool(b,(int)Math.floor(g.x()),(int)Math.floor(g.z()))))
                .findFirst().orElseThrow(()->new AssertionError("No outlying wet pool in SMALL 99"));
        int x=(int)Math.floor(pool.x()),z=(int)Math.floor(pool.z());
        var f=basins.nearest(x,z);
        assertTrue(basins.pool(f,x,z));
        var search=PlanetSites.kind("geyser_basins").search();
        var near=new PlanetSites.Query(model,x+.5,z+.5,16,1,Long.MAX_VALUE);
        var result=search.find(near);
        assertTrue(result.complete());
        assertEquals(1,result.hits().size());
        var hit=result.hits().getFirst();
        assertTrue(hit.distance()>0&&hit.distance()<=16);
        var s=hit.site();
        assertSame(f,basins.nearest(s.x(),s.z()));
        assertTrue(basins.claims(f,s.x(),s.z()));
        var cover=basins.cover(f,s.x(),s.z());
        assertNotEquals(GeyserBasins.Cover.POOL,cover);
        assertNotEquals(GeyserBasins.Cover.VENT,cover);
        assertNotEquals(GeyserBasins.Cover.SKIN,cover);
        assertEquals(basins.top(f,s.x(),s.z())+1,s.y());
        var denied=new PlanetSites.Query(model,near.x(),near.z(),16,1,Long.MAX_VALUE,(qx,qy,qz)->false);
        assertTrue(search.find(denied).hits().isEmpty());
    }

    static PlanetSites.Site dryLanding(PlanetModel model,String name,int x,int z,int radius) {
        var search=PlanetSites.kind(name).search();
        var near=new PlanetSites.Query(model,x+.5,z+.5,radius,1,Long.MAX_VALUE);
        var result=search.find(near);
        assertTrue(result.complete());
        assertEquals(1,result.hits().size());
        var hit=result.hits().getFirst();
        assertTrue(hit.distance()<=radius);
        var denied=new PlanetSites.Query(model,near.x(),near.z(),radius,1,Long.MAX_VALUE,(qx,qy,qz)->false);
        assertTrue(search.find(denied).hits().isEmpty());
        return hit.site();
    }

    @Test void hotSpringArrivalClearsThePoolAndVent() {
        var springs=model.hotSprings();
        var g=springs.groups().getFirst();
        var s=dryLanding(model,"hot_springs",g.x(),g.z(),16);
        assertSame(g,springs.nearest(s.x(),s.z()));
        assertTrue(springs.claims(g,s.x(),s.z()));
        var kind=springs.kind(g,s.x(),s.z());
        assertNotEquals(HotSprings.Kind.WATER,kind);
        assertNotEquals(HotSprings.Kind.VENT,kind);
        assertTrue(springs.spout(g).filter(v->v.x()==s.x()&&v.z()==s.z()).isEmpty());
        assertEquals(springs.top(g,s.x(),s.z())+1,s.y());
    }

    @Test void mineralTreadIsDryEvenWhenTheSourceIsFlooded() {
        var terraces=model.travertineTerraces();
        var f=terraces.fields().stream().filter(t->terraces.pool(t,t.springX(),t.springZ())).findFirst().orElseThrow();
        var s=dryLanding(model,"travertine_terraces",f.springX(),f.springZ(),16);
        assertSame(f,terraces.nearest(s.x(),s.z()));
        assertTrue(terraces.claims(f,model.column(s.x(),s.z()),s.x(),s.z()));
        assertFalse(terraces.pool(f,s.x(),s.z()));
        assertEquals(terraces.top(f,s.x(),s.z())+1,s.y());
    }

    // Core restricts this constructor to snapshot recovery. Keep that API internal.
    static PlanetModel preShelf(long seed,PlanetConfig config) throws ReflectiveOperationException {
        var ctor=PlanetModel.class.getDeclaredConstructor(long.class,PlanetConfig.class,Consumer.class,
                RiverFormOptions.class,boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(seed,config,(Consumer<String>)s->{},RiverFormOptions.PRODUCTION,false);
    }

    private void checkLocalLanding(String kind,int x,int y,int z) {
        checkLocalLanding(model,kind,x,y,z);
    }

    private static void checkLocalLanding(PlanetModel model,String kind,int x,int y,int z) {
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
        checkPinnacle(model,102,105);
    }

    @Test void preShelfRecoveryKeepsOriginalPinnacleLanding() throws ReflectiveOperationException {
        checkPinnacle(preShelf(99,PlanetConfig.Size.SMALL.config()),105,102);
    }

    private static void checkPinnacle(PlanetModel model,int y,int otherY) {
        int x=-2170,z=-141;
        var forests=model.stoneForests();
        var column=forests.column(x,z);
        assertNotNull(column);
        assertTrue(column.pinnacle);
        assertTrue(Math.hypot(column.field.x()-x-.5,column.field.z()-z-.5)>16);
        var ground=model.column(x,z);
        assertFalse(Double.isFinite(ground.water()));
        assertTrue(column.top>ground.top(model.config.seaLevel()));
        assertEquals(column.top+1,y);
        assertTrue(forests.claims(PlanetSites.centre(x),PlanetSites.centre(y),PlanetSites.centre(z)));
        checkLocalLanding(model,"stone_forests",x,y,z);

        // A winning quart at the other terrain version's height must not authorize this landing.
        PlanetSites.Claim other=(qx,qy,qz)->qx==(x>>2)&&qy==(otherY>>2)&&qz==(z>>2);
        var query=new PlanetSites.Query(model,x+.5,z+.5,16,1,Long.MAX_VALUE,other);
        var refused=PlanetSites.kind("stone_forests").search().find(query);
        assertTrue(refused.complete());
        assertTrue(refused.hits().isEmpty());
    }

    @Test void retiredChimneysHaveNoSiteOrBiomeLocator() {
        assertNull(PlanetSites.kind("fairy_chimneys"));
        assertNull(PlanetSites.byBiome("realistic_worldgen:fairy_chimneys"));
        assertNotNull(PlanetSites.kind("stone_forests"));
        assertNotNull(PlanetSites.kind("obsidian_flows"));
    }

    @Test void insideAGlassLobeAwayFromTheMainTongueSample() {
        checkLocalLanding("obsidian_flows",-1663,84,1365);
    }
}

// Use a separate model because not every SMALL planet contains prairie potholes.
class PrairieLandingTests {
    @Test void prairieLandingStaysOutsideThePondsAndReeds() {
        var model=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var prairie=model.prairiePotholes();
        var f=prairie.fields().getFirst();
        var s=LocatorRangeTests.dryLanding(model,"prairie_potholes",(int)Math.floor(f.x()),(int)Math.floor(f.z()),16);
        var g=prairie.ground(s.x(),s.z());
        assertNotNull(g);
        assertSame(f,g.field());
        assertFalse(g.inPond());
        assertTrue(g.water()<=g.top());
        assertEquals(0,g.erratic());
        assertNotEquals(PrairiePotholes.Plant.REED,g.plant());
        assertEquals(g.top()+1,s.y());
    }
}
