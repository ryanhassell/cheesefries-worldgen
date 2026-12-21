package org.realisticworldgen.fabric;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.AtlasReveal;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.RiverNetwork;

import static org.junit.jupiter.api.Assertions.*;

class AtlasWaterfallIndexTests {
    private static AtlasSample sample(int x,int z) {
        return new AtlasSample(x,z,72,64,0,0,"minecraft:river",1,2,3,4,5,6,7,8,9,10,AtlasSample.RIVER);
    }
    private static AtlasWaterfalls waterfall(PlanetConfig config,double bx,double bz) {
        double x=(bx+config.side()*.5)/config.cellWidth()-.5;
        double z=(bz+config.side()*.5)/config.cellWidth()-.5;
        var fall=new RiverNetwork.Waterfall(0,2,.25,x,z,84,75,180,RiverNetwork.FallClass.MEDIUM,
                64,List.of(new RiverNetwork.Drop(2,.25,84,75)),RiverNetwork.Cause.RESISTANT);
        return new AtlasWaterfalls(new PlanetGrid(config),List.of(fall));
    }
    private static boolean marked(AtlasStore.Cell c) {return c.sample().has(AtlasSample.WATERFALL);}

    @Test void anOlderSurveyGainsAFallWithoutChangingTheStoredObservation(@TempDir Path root) throws IOException {
        var config=PlanetConfig.Size.SMALL.config();
        var index=waterfall(config,-.25,16);
        try(var store=new AtlasStore(root,config.side(),s->fail(s))) {
            store.record(sample(-1,1));
            store.record(sample(0,1));
        }
        try(var store=new AtlasStore(root,config.side(),s->fail(s))) {
            var entries=store.view(0,0,0);
            assertEquals(2,entries.size());
            for(var entry:entries) {
                var visible=index.forView(entry,0,false);
                assertEquals(entry.sample().chunkX()==-1,marked(visible));
                assertEquals(visible.sample(),index.forView(entry,0,true).sample().publicView());
                assertEquals(entry.explored(),visible.explored());
            }
            assertEquals(sample(-1,1),store.known(-1,1));
        }
    }

    @Test void onlyTheDrawnFootprintCanRevealTheFall() {
        var index=waterfall(PlanetConfig.Size.SMALL.config(),31,31);
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(0,0,0,1));
        var partial=AtlasReveal.window(List.of(),grant,1024,1,0,0,AtlasWaterfallIndexTests::sample);
        assertEquals(1,partial.size());
        assertFalse(marked(index.forView(partial.getFirst(),1,false)));
        var recorded=new AtlasStore.Cell(sample(0,0),3);
        assertFalse(marked(index.forView(recorded,1,false)));
        assertTrue(marked(index.forView(new AtlasStore.Cell(sample(1,1),1),1,false)));
        var complete=AtlasReveal.window(List.of(recorded),AtlasReveal.everything(),1024,1,0,0,AtlasWaterfallIndexTests::sample);
        var hits=complete.stream().map(cell->index.forView(cell,1,false)).filter(AtlasWaterfallIndexTests::marked).toList();
        assertEquals(1,hits.size());
        assertEquals(sample(0,0).publicView().withWaterfall(),hits.getFirst().sample());
        assertEquals(4,hits.getFirst().explored());
        assertSame(recorded,AtlasReveal.window(List.of(recorded),new AtlasReveal(),1024,1,0,0,
                (x,z)->fail("withdrawn grant")).getFirst());
    }

    @Test void wrappedEdgeAndFullWidthUseTheSameChunkAlignmentAsTheStore() {
        var wrapped=new PlanetConfig(4096,64,12,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
        var edge=waterfall(wrapped,2048.5,-2048.5);
        assertTrue(marked(edge.forView(new AtlasStore.Cell(sample(-128,127),1),0,false)));
        assertFalse(marked(edge.forView(new AtlasStore.Cell(sample(127,-128),1),0,false)));
        var large=waterfall(PlanetConfig.Size.VERY_LARGE.config(),524287.5,524287.5);
        assertTrue(marked(large.forView(new AtlasStore.Cell(sample(0,0),1L<<32),16,false)));
        assertFalse(marked(large.forView(new AtlasStore.Cell(sample(0,0),(1L<<32)-1),16,false)));
        assertTrue(marked(large.forView(new AtlasStore.Cell(sample(32767,32767),1),0,false)));
    }
}
