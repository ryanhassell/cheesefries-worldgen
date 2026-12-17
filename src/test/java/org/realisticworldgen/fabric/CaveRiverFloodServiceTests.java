package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveRiverFloodCoordinator.*;
import org.realisticworldgen.planet.CaveRiverFloodJournal;
import org.realisticworldgen.planet.CaveRiverFloodRuntime;
import org.realisticworldgen.planet.CaveRiverFloodStage.WetCell;
import org.realisticworldgen.planet.CaveRiverRoutedReaches.*;
import org.realisticworldgen.planet.PrecipitationRouter;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodServiceTests {
    private static Flow flow(int x,double depth) {
        var cell=new Cell(x,30,20);
        var face=new Outlet(new Cell(10,30,20),-1,0,List.of(new Cell(9,30,20)));
        return new Flow(1,new WetCell(cell,depth),face);
    }

    @Test void unloadedAndObstructedCellsAreExcludedAndOverlapsPushOnce() {
        var frame=new Frame(0,List.of(),List.of(flow(11,.1),flow(11,.3),flow(12,.75),flow(32,.4)));
        var open=CaveRiverFloodService.eligible(frame,cell->cell.x()<16&&cell.x()!=12);
        assertEquals(List.of(flow(11,.3)),open);
        assertTrue(CaveRiverFloodService.eligible(frame,c->false).isEmpty());
        var push=CaveRiverFloodService.impulse(open.getFirst());
        assertEquals(-SlotCanyonFlood.CARRY*.3,push.x(),1e-10);
        assertEquals(0,push.z());
        assertEquals(0,push.y());
    }

    @Test void delayedPreparationReplaysOneSavedIntervalPerTick() {
        var journals=Map.of(5,new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(0,80,250))));
        var saved=new CaveRiverFloodRuntime.Persisted(journals,Map.of());
        long cursor=CaveRiverFloodService.lastCursor(saved,245);
        assertEquals(80,cursor);
        assertEquals(200,CaveRiverFloodService.lastCursor(CaveRiverFloodRuntime.Persisted.empty(),245));
        var runtime=new CaveRiverFloodRuntime(new CaveRiverFloodRuntime.WorldKey("test",847,1),1,40,saved);
        var coordinator=new org.realisticworldgen.planet.CaveRiverFloodCoordinator(runtime);
        var rain=new CaveRiverFloodRain(cursor);
        var router=PrecipitationRouter.gapFromZero(55);
        for(int tick=80;tick<240;tick+=40) {
            var next=rain.sample(router,245,coordinator,List.of(),head->fail()).orElseThrow();
            assertEquals(tick,next.tick());
            assertEquals(tick+40,rain.cursor());
        }
        assertTrue(rain.sample(router,245,coordinator,List.of(),head->fail()).isEmpty());
    }
}
