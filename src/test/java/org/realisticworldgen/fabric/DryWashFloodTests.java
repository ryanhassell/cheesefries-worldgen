package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.DryWashSurge;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** P3-10: the dry-wash flood's seams and column rule, without a running game. */
class DryWashFloodTests {
    private static final PlanetConfig WRAPPED=
            new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
    private static final PlanetConfig BOUNDED=
            new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
    private static final double B=FlashFloodTrigger.BEGIN_RATE;

    // ---- Only wash columns ----
    private record Found(PlanetModel model,StonyDesert desert,List<int[]> wash,List<int[]> stone,List<int[]> pale,List<int[]> other) {}

    private static Found find() {
        for(long seed:new long[]{847,1,2,3,5,8,13,21}) {
            var model=new PlanetModel(seed,PlanetConfig.Size.SMALL.config());
            var desert=StonyDesert.of(model);
            if(desert.cells()==0) continue;
            var found=new Found(model,desert,new ArrayList<>(),new ArrayList<>(),new ArrayList<>(),new ArrayList<>());
            for(int i=0;i<model.grid.count&&(found.wash.size()<12||found.stone.size()<12||found.pale.size()<12);i++) {
                if(desert.cellPotential(i)<=StonyDesert.BAR) continue;
                var at=model.grid.block(model.grid.face(i),model.grid.x(i),model.grid.z(i));
                int cw=(int)model.config.cellWidth();
                for(int dz=-cw/2;dz<cw/2;dz+=3) for(int dx=-cw/2;dx<cw/2;dx+=3) {
                    int bx=(int)at[0]+dx,bz=(int)at[1]+dz;
                    double w=desert.weight(model.column(bx,bz),bx,bz);
                    if(w<=0) {if(found.other.size()<12) found.other.add(new int[]{bx,bz});continue;}
                    var cover=desert.cover(bx+.5,bz+.5,w);
                    var into=cover==StonyDesert.Cover.WASH?found.wash:cover==StonyDesert.Cover.STONE?found.stone:found.pale;
                    if(into.size()<12) into.add(new int[]{bx,bz});
                }
            }
            if(!found.wash.isEmpty()&&!found.stone.isEmpty()&&!found.pale.isEmpty()) return found;
        }
        fail("no stony desert with a wash, stones and pale ground on SMALL for the seeds tried");
        return null;
    }

    @Test void onlyWashColumnsFlood() {
        var f=find();
        for(var c:f.wash) assertTrue(DryWashFlood.isWash(f.model,f.desert,c[0],c[1]),"a wash column floods: "+Arrays.toString(c));
        for(var c:f.stone) assertFalse(DryWashFlood.isWash(f.model,f.desert,c[0],c[1]),"the pavement does not");
        for(var c:f.pale) assertFalse(DryWashFlood.isWash(f.model,f.desert,c[0],c[1]),"nor does the pale ground");
        for(var c:f.other) assertFalse(DryWashFlood.isWash(f.model,f.desert,c[0],c[1]),"nor a column that is not stony desert");
        // And the answer is the generator's own: the cover the blocks are laid by.
        for(var c:f.wash) {
            double w=f.desert.weight(f.model.column(c[0],c[1]),c[0],c[1]);
            assertEquals(StonyDesert.Cover.WASH,f.desert.cover(c[0]+.5,c[1]+.5,w));
        }
    }

    @Test void creativeFlyingAndSpectatorAreExemptAndTheFloodIsOnlyOverTheSheet() {
        double[] flow={0,1};
        double level=.8,surface=66+level;
        assertNull(DryWashSurge.carry(true,true,surface,66,level,flow),"creative, flying or spectator: exempt");
        assertNotNull(DryWashSurge.carry(true,false,surface,66,level,flow),"a walker in the sheet is carried");
        assertNull(DryWashSurge.carry(true,false,surface,surface,level,flow),"standing above the sheet is not");
        assertTrue(DryWashSurge.carry(true,false,surface,66,level,flow)[1]>0);
    }

    // ---- Places no block ----
    @Test void theFloodPlacesNoBlockAndDrownsNothing() throws IOException {
        for(Class<?> type:List.of(DryWashFlood.class,DryWashSurge.class)) {
            byte[] raw;
            try(var in=type.getResourceAsStream(type.getSimpleName()+".class")) {raw=in.readAllBytes();}
            String bytes=new String(raw,StandardCharsets.ISO_8859_1);
            for(String forbidden:List.of("setBlock","setBlockAndUpdate","destroyBlock","removeBlock","levelEvent","hurtServer","drown","setBlockState"))
                assertFalse(bytes.contains(forbidden),type.getSimpleName()+" must not reference "+forbidden);
        }
        // The nested seams too.
        for(Class<?> nested:DryWashFlood.class.getDeclaredClasses()) {
            byte[] raw;
            try(var in=nested.getResourceAsStream(nested.getName().substring(nested.getName().lastIndexOf('.')+1)+".class")) {raw=in.readAllBytes();}
            String bytes=new String(raw,StandardCharsets.ISO_8859_1);
            assertFalse(bytes.contains("setBlock"));
        }
    }

    // ---- The seam ----
    @Test void catalogLevelsUseTheLegacySeamAndLedgerLevelsTheBoundOne() {
        DryWashFlood.WashRain legacy=(x,z,now)->DryWashFlood.WashStorm.none(now,true);
        DryWashFlood.WashRain ledger=(x,z,now)->DryWashFlood.WashStorm.none(now,false);
        assertSame(legacy,DryWashFlood.choose(level->null,null,()->legacy));
        var asked=new AtomicInteger();
        assertSame(ledger,DryWashFlood.choose(level->ledger,null,()->{asked.incrementAndGet();return legacy;}));
        assertEquals(0,asked.get());
        DryWashFlood.bindLedgerRain(null);
    }

    @Test void theLegacySeamIsTheMeanRainOverNineCellsWithTheOldPerStormTimeline() {
        var grid=new PlanetGrid(WRAPPED);
        double[] rain={0};
        var asked=new AtomicInteger();
        var legacy=new DryWashFlood.LegacyWashRain(grid,(x,z)->{asked.incrementAndGet();return rain[0];});
        assertFalse(legacy.storm(0,0,100).storm().exists(),"clear sky");
        assertEquals(9,asked.get(),"nine cells read");
        rain[0]=.31;
        var began=legacy.storm(0,0,200);
        assertTrue(began.storm().raining());assertEquals(200,began.storm().began());assertEquals(0,began.storm().age());
        assertEquals(DryWashSurge.legacyRate(.31),began.rate(),1e-15);
        rain[0]=.9;
        var heavier=legacy.storm(0,0,300);
        assertEquals(200,heavier.storm().began(),"the same storm");assertEquals(100,heavier.storm().age());
        assertEquals(DryWashSurge.legacyRate(.9),heavier.rate(),1e-15,"the peak rises with the rain");
        rain[0]=.4;
        assertEquals(DryWashSurge.legacyRate(.9),legacy.storm(0,0,400).rate(),1e-15,"and is kept while it eases");
        int reads=asked.get();
        legacy.storm(0,0,400);
        assertEquals(reads,asked.get(),"answered once a tick however many players ask");
        rain[0]=.1;
        var over=legacy.storm(0,0,500);
        assertTrue(over.storm().exists()&&!over.storm().raining());
        assertEquals(500,over.storm().stopped());assertEquals(0,over.storm().since());
        assertEquals(60,legacy.storm(0,0,560).storm().since());
        // A catchment elsewhere is its own storm.
        assertFalse(legacy.storm(3000,3000,560).storm().exists());
        // The flood rule over that storm: 21 s of nothing.
        assertEquals(0,DryWashSurge.level(began.rate(),DryWashSurge.LAG,true,0));
        assertTrue(DryWashSurge.level(heavier.rate(),DryWashSurge.LAG+DryWashSurge.RISE,true,0)>.3);
    }

    // ---- The 3 x 3 catchment on a WRAPPED twin ----
    private static int cellX(PlanetGrid g,int c) {return g.x(c);}

    @Test void theCatchmentOnAWrappedTwinReadsTheSameCellsAcrossTheSeam() {
        var wrapped=new PlanetGrid(WRAPPED);
        var bounded=new PlanetGrid(BOUNDED);
        int n=WRAPPED.resolution();
        double half=WRAPPED.side()/2.0;
        // Interior columns: the twins read the same nine cells.
        for(double[] p:new double[][]{{0,0},{500,-700},{-1500,1200}})
            assertArrayEquals(DryWashSurge.catchment(bounded,p[0],p[1]),DryWashSurge.catchment(wrapped,p[0],p[1]),"interior "+Arrays.toString(p));
        // A column just inside the west edge reads the far east column of cells, a column just inside the east edge the west one.
        int[] west=DryWashSurge.catchment(wrapped,-half+3,0),east=DryWashSurge.catchment(wrapped,half-3,0);
        assertEquals(9,west.length);assertEquals(9,east.length);
        assertEquals(java.util.Set.of(0,1,n-1),java.util.Arrays.stream(west).mapToObj(c->cellX(wrapped,c)).collect(java.util.stream.Collectors.toSet()));
        assertEquals(java.util.Set.of(n-2,n-1,0),java.util.Arrays.stream(east).mapToObj(c->cellX(wrapped,c)).collect(java.util.stream.Collectors.toSet()));
        // The same cells from the two sides of the seam: the column on the east side of the seam and the one one cell width
        // inside the west read the far column in common.
        var common=new java.util.TreeSet<Integer>();
        for(int c:west) common.add(c);
        common.retainAll(Arrays.stream(east).boxed().collect(java.util.stream.Collectors.toSet()));
        assertEquals(6,common.size(),"two columns either side of the seam share the two columns of cells round it (3 rows)");
        // The BOUNDED twin has no cell across the seam.
        int[] wall=DryWashSurge.catchment(bounded,-half+3,0);
        assertEquals(6,wall.length);
        assertTrue(Arrays.stream(wall).noneMatch(c->bounded.x(c)==n-1));
        // The corner wraps in both axes.
        int[] corner=DryWashSurge.catchment(wrapped,-half+3,-half+3);
        assertEquals(9,corner.length);
        assertTrue(Arrays.stream(corner).anyMatch(c->wrapped.x(c)==n-1&&wrapped.z(c)==n-1));
    }

    /** A source whose only rain falls on the given cell: what the ring would say if only that cell were wet. */
    private static SlotCanyonFlood.RingCatchmentRain.Source rainOnlyOn(int wetCell,List<int[]> asked) {
        return new SlotCanyonFlood.RingCatchmentRain.Source() {
            @Override public List<FlashFloodTrigger.Step> steps(int[] cells,long now) {
                asked.add(cells.clone());
                double mean=Arrays.stream(cells).anyMatch(c->c==wetCell)?B*100*3*9/cells.length:0;
                return List.of(new FlashFloodTrigger.Step(0,100,mean),new FlashFloodTrigger.Step(100,200,mean),
                        new FlashFloodTrigger.Step(200,300,mean));
            }
            @Override public double[] slice(int[] cells,long now) {return null;}
        };
    }

    @Test void theRingSeamOnAWrappedTwinFeelsRainOnTheFarSideOfTheSeamAndABoundedOneDoesNot() {
        var wrapped=new PlanetGrid(WRAPPED);
        int n=WRAPPED.resolution();
        double west=-WRAPPED.side()/2.0+3;
        int wet=wrapped.index(0,n-1,wrapped.z(wrapped.cellAt(west,0)));// a cell on the far edge, across the seam from the west column
        var askedW=new ArrayList<int[]>();
        var ringW=new DryWashFlood.RingWashRain(wrapped,WRAPPED,rainOnlyOn(wet,askedW));
        var storm=ringW.storm((int)west,0,250);
        assertTrue(storm.storm().exists()&&storm.storm().raining(),"rain across the seam feeds the wash");
        assertTrue(storm.storm().timed());
        assertEquals(0,storm.storm().began());
        assertTrue(storm.rate()>=B,"rate "+storm.rate());
        assertTrue(Arrays.stream(askedW.get(0)).anyMatch(c->c==wet));
        // The bounded twin has no such cell in the catchment: clear.
        var bounded=new PlanetGrid(BOUNDED);
        var ringB=new DryWashFlood.RingWashRain(bounded,BOUNDED,rainOnlyOn(bounded.index(0,n-1,bounded.z(bounded.cellAt(west,0))),new ArrayList<>()));
        assertFalse(ringB.storm((int)west,0,250).storm().exists());
        // A cube is refused: no storm and no cell read.
        var cube=new PlanetConfig(8192,32,16,.70,1,.45,63,PlanetConfig.Topology.CUBE,true);
        var asked=new ArrayList<int[]>();
        var ringC=new DryWashFlood.RingWashRain(new PlanetGrid(cube),cube,rainOnlyOn(0,asked));
        assertFalse(ringC.storm(0,0,250).storm().exists());
        assertTrue(asked.isEmpty());
    }

    /** P3-11: the 3 x 3 ring over the router's closed slices; a cube has no storm (the ledger refuses it). */
    @Test void theLedgerWashReadsTheRouterRingOverTheThreeByThreeCellsAndACubeHasNoStorm() {
        var grid=new PlanetGrid(WRAPPED);
        var router=org.realisticworldgen.planet.PrecipitationRouter.ledgerFromZero(5);
        router.bind(new SlotCanyonFloodTriggerTests.WetLedger(0,.004,.002));
        var source=new SlotCanyonFlood.RouterRingSource(router);
        var wet=new DryWashFlood.RingWashRain(grid,WRAPPED,source).storm(0,0,4200);
        assertTrue(wet.storm().raining());assertTrue(wet.storm().timed());assertTrue(wet.rate()>0);
        var cube=new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.CUBE,true);
        var none=new DryWashFlood.RingWashRain(new PlanetGrid(cube),cube,source).storm(0,0,4200);
        assertFalse(none.storm().exists());
    }

    /** The wash surges from the step the rain starts in, not from the start of the slice that holds it. */
    @Test void theLedgerWashStartsAtTheHundredTickStepTheRainStartsIn() {
        var grid=new PlanetGrid(WRAPPED);
        var router=org.realisticworldgen.planet.PrecipitationRouter.ledgerFromZero(5);
        router.bind(new SlotCanyonFloodTriggerTests.WetLedger(2500,.004,.002));
        var wash=new DryWashFlood.RingWashRain(grid,WRAPPED,new SlotCanyonFlood.RouterRingSource(router)).storm(0,0,2700);
        assertTrue(wash.storm().raining());assertTrue(wash.storm().timed());
        assertEquals(2500,wash.storm().began());assertTrue(wash.rate()>0);
    }

    @Test void theRingSeamFallsBackToTheSliceWhenTheRingHasNoCoverage() {
        var grid=new PlanetGrid(WRAPPED);
        var ring=new DryWashFlood.RingWashRain(grid,WRAPPED,new SlotCanyonFlood.RingCatchmentRain.Source() {
            @Override public List<FlashFloodTrigger.Step> steps(int[] cells,long now) {return null;}
            @Override public double[] slice(int[] cells,long now) {return new double[]{B*1000*4,0,1000};}
        });
        var storm=ring.storm(0,0,400);
        assertTrue(storm.storm().raining());assertFalse(storm.storm().timed());
        assertEquals(4*B,storm.rate(),1e-12);
        assertEquals(1.0,DryWashSurge.depth(storm.rate()),1e-9);
    }
}
