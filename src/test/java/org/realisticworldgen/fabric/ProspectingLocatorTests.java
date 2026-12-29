package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProspectingLocatorTests {
    // One minimum-grid planet, no bootstrap, loaded chunks, or command / server fixture.
    private static final int SIDE=4096;
    private static final BlockPos EAST=new BlockPos(SIDE/2-3,68,0);
    private final PlanetModel model=new PlanetModel(847,
            new PlanetConfig(SIDE,32,8,.55,1,.45,63,PlanetConfig.Topology.WRAPPED,true));

    @Test void cancelledBeforeIndexOrDuringSearchNeverReturnsAnOrder() {
        assertNull(ProspectingLocator.find(model,EAST,Ore.DIAMOND,()->true));
        var polls=new AtomicInteger();
        assertNull(ProspectingLocator.find(model,EAST,Ore.DIAMOND,()->polls.incrementAndGet()>=7));
        assertEquals(7,polls.get());
    }

    @Test void distantGuaranteedPipeNeedsADiamondNotACapOrBarrenCentre() {
        var hit=locate(Ore.DIAMOND);
        var pos=hit.surface();
        assertTrue(Math.abs(pos.getZ())>MineralSurvey.EXTENDED);
        var pipe=Deposits.of(model).guaranteed(Ore.DIAMOND);
        assertNotNull(pipe);
        assertTrue(pipe.anchor);
        assertEquals(Deposits.Part.ORE,pipe.part(pos.getX(),pos.getY()-hit.depth(),pos.getZ()));
        assertTrue(hit.depth()<=MineralSurvey.DEPTH);
        assertTrue(MineralSurvey.onPaper(pos.getX())&&MineralSurvey.onPaper(pos.getZ()));
        assertEquals(hit,locate(Ore.DIAMOND));
    }

    @Test void contactPodGivesDifferentPrimaryAndSecondaryBlocks() {
        var lead=locate(Ore.LEAD);
        var zinc=locate(Ore.ZINC);
        var pod=body(lead);
        assertEquals(Deposits.Type.SKARN_LEAD_ZINC,pod.type);
        assertEquals(pod.seed,body(zinc).seed);
        assertEquals(Deposits.Part.ORE,part(pod,lead));
        assertEquals(Deposits.Part.SECOND,part(pod,zinc));
        assertNotEquals(lead.surface().below(lead.depth()),zinc.surface().below(zinc.depth()));
        assertNull(ProspectingLocator.find(model,EAST,Ore.SILVER,()->false));
    }

    @Test void nearestAcrossSeamReturnsTheCanonicalColumnEvenFromAnotherImage() {
        var iron=locate(Ore.IRON);
        var pos=iron.surface();
        assertTrue(pos.getX()<0);
        assertTrue(Math.hypot(pos.getX()+SIDE-EAST.getX(),pos.getZ())<100);
        assertEquals(iron,ProspectingLocator.find(model,EAST.offset(-SIDE,0,0),Ore.IRON,()->false));
        // From directly above a proven column no other vein, including an anchor, is closer.
        assertEquals(iron,ProspectingLocator.find(model,pos,Ore.IRON,()->false));
    }

    @Test void depletedColumnIsExcludedAcrossWrappedImagesForThisSearchOnly() {
        var first=locate(Ore.IRON);
        var p=first.surface();
        // A different surface height must not make the same X available again.
        var excluded=List.of(p.above());
        var next=ProspectingLocator.find(model,EAST,Ore.IRON,()->false,excluded);
        assertNotNull(next);
        assertEquals(Ore.IRON,next.ore());
        assertTrue(next.surface().getX()!=p.getX()||next.surface().getZ()!=p.getZ());
        assertNotNull(body(next));
        assertEquals(next,ProspectingLocator.find(model,EAST.offset(-SIDE,0,0),Ore.IRON,()->false,excluded));
        assertEquals(first,locate(Ore.IRON));
    }

    @Test void onlyPlayableColumnsCanWinEvenAcrossTheSeam() {
        var first=locate(Ore.IRON);
        var next=ProspectingLocator.find(model,EAST,Ore.IRON,()->false,List.of(first.surface()));
        assertNotNull(next);
        int x=next.surface().getX(),z=next.surface().getZ();
        var limits=new ProspectingLocator.Bounds(x,x+1,z,z+1);
        assertFalse(limits.contains(first.surface().getX(),first.surface().getZ()));
        assertEquals(next,ProspectingLocator.find(model,EAST,Ore.IRON,()->false,List.of(),limits));
        assertNull(ProspectingLocator.find(model,EAST,Ore.IRON,()->false,List.of(next.surface()),limits));
        assertEquals(first,locate(Ore.IRON));
    }

    private MineralSurvey.Find locate(Ore requested) {
        var hit=ProspectingLocator.find(model,EAST,requested,()->false);
        assertNotNull(hit);
        assertEquals(requested,hit.ore());
        var pos=hit.surface();
        int x=pos.getX(),z=pos.getZ();
        assertTrue(x>=-SIDE/2&&x<SIDE/2&&z>=-SIDE/2&&z<SIDE/2);
        assertEquals(model.column(x,z).top(model.config.seaLevel()),pos.getY());
        assertTrue(hit.depth()>0&&pos.getY()-hit.depth()>=Deposits.FLOOR);
        var d=body(hit);
        assertTrue(d.promoted||d.type.hosts.contains(model.geology.at(x+.5,z+.5)));
        return hit;
    }

    private static Deposits.Part part(Deposit d,MineralSurvey.Find hit) {
        var pos=hit.surface();
        return d.part(pos.getX(),pos.getY()-hit.depth(),pos.getZ());
    }

    private Deposit body(MineralSurvey.Find hit) {
        int x=hit.surface().getX(),z=hit.surface().getZ();
        return Deposits.of(model).near(x,z,x,z).stream().filter(d->switch(part(d,hit)) {
            case ORE -> d.type.ore==hit.ore();
            case SECOND -> d.type.second==hit.ore();
            default -> false;
        }).findFirst().orElseThrow();
    }
}
