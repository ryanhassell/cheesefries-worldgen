package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.atlas.AtlasSample.*;

class AtlasRiverNamesTests {
    private static AtlasStore.Cell cell(int x,String biome,int flags) {
        return new AtlasStore.Cell(new AtlasSample(x,0,68,65,0,0,biome,
                0,0,0,0,0,0,0,0,0,0,flags).publicView(),1);
    }
    private static AtlasStore.Cell bank(int x) {
        return cell(x,"realistic_worldgen:clear_river",0);
    }
    private static AtlasStore.Cell channel(int x) {
        return cell(x,"minecraft:plains",RIVER);
    }

    @Test void scarceLabelSlotsFavourMoreSurveyedChannelCellsBeforeBiomeCoverage() {
        var page=List.of(bank(0),bank(1),bank(2),bank(3),bank(4),
                bank(-96),bank(-95),channel(-94),channel(-93),
                channel(96),channel(97),channel(98));
        for(var order:List.of(page,page.reversed())) {
            var names=AtlasPlaces.names(order,63);
            assertEquals(List.of(1,-1,0),names.stream().map(AtlasPlaces.Place::col).toList());
            assertTrue(names.stream().allMatch(p->p.type().equals("river")&&p.water()));
        }
    }

    @Test void existingNameFollowsTheNearestMeasuredChannelEvenWhenItsCentreIsDryOrFrozen() {
        var old=AtlasPlaces.names(List.of(bank(0),bank(1)),63).getFirst();
        var page=List.of(bank(0),bank(1),channel(8),cell(3,"minecraft:plains",RIVER|SNOW));
        for(var order:List.of(page,page.reversed())) {
            var p=AtlasPlaces.names(order,63).getFirst();
            assertEquals(old.text(),p.text());
            assertEquals(old.col(),p.col());
            assertEquals(old.row(),p.row());
            assertEquals(16*3+8,p.x());
            assertEquals(8,p.z());
        }
    }

    @Test void legacySurveysStillUseCoverageAndProximityWithNoNewSingletons() {
        var page=List.of(bank(96),bank(97),bank(0),bank(1),bank(2),channel(-96));
        var names=AtlasPlaces.names(page,63);
        assertEquals(List.of(8,16*96+8),names.stream().map(AtlasPlaces.Place::x).toList());
    }

    @Test void waterfallDoesNotDoubleCountAndOtherLandmarkPrioritiesSurvive() {
        var page=List.of(cell(0,"realistic_worldgen:cascade_gorge",WATERFALL|RIVER),
                channel(1),channel(96),channel(97),cell(8,"realistic_worldgen:volcano",0),
                cell(24,"minecraft:plains",LAKE),cell(25,"minecraft:plains",LAKE));
        var names=AtlasPlaces.names(page,63);
        assertEquals(List.of("falls","volcano","river","lake"),names.stream().map(AtlasPlaces.Place::type).toList());
        assertEquals(1,names.get(2).col());
    }
}
