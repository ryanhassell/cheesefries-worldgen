package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import java.util.BitSet;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class StonyDesertJoinTests {
    private static final long SEED=-8017371772679740918L;
    private static final PlanetConfig CONFIG=new PlanetConfig(4096,128,8,.5,.5,.45,63,
            PlanetConfig.Topology.BOUNDED,true,.25,0);

    @Test void negativeBoundaryIncludesTheSouthernContinuationInEitherOrder() {
        // The current terrain widens both runs across z=-545/-544, leaving a gap between them.
        assertJoin(()->new PlanetModel(SEED,CONFIG),
                new int[]{-400,-399,-398,-393,-392,-391,-390,-389,-388,-387},34);
    }

    @Test void preShelfWorldKeepsTheOriginalSouthernContinuationInEitherOrder() {
        assertJoin(StonyDesertJoinTests::preShelf,new int[]{-399,-392,-391,-390,-389,-388},22);
    }

    // Core keeps the recovery constructor package-private. Exercise it only for the old snapshot layout.
    private static PlanetModel preShelf() {
        try {
            var ctor=PlanetModel.class.getDeclaredConstructor(long.class,PlanetConfig.class,Consumer.class,
                    RiverFormOptions.class,boolean.class);
            ctor.setAccessible(true);
            return ctor.newInstance(SEED,CONFIG,(Consumer<String>)s->{},RiverFormOptions.PRODUCTION,false);
        } catch(ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void assertJoin(Supplier<PlanetModel> models,int[] expectedPairs,int southernColumns) {
        var forward=footprint(models.get(),false);
        assertEquals(forward,footprint(models.get(),true));
        var pairs=forward.get(15*16,16*16);
        pairs.and(forward.get(16*16,17*16));
        assertArrayEquals(expectedPairs,pairs.stream().map(i->i-400).toArray());
        assertEquals(southernColumns,forward.get(16*16,32*16).cardinality());
    }

    private static BitSet footprint(PlanetModel model,boolean reverse) {
        var desert=StonyDesert.of(model);
        var hits=new BitSet(512);
        for(int step=0;step<2;step++) {
            int start=reverse?1-step:step;
            int minZ=-560+16*start;
            boolean admitted=StonyDesertBlocks.reachesChunk(model,desert,-400,minZ);
            // Keep the regression meaningful: the old corner and centre probes miss the entire south chunk.
            if(start==1) assertFalse(desert.reaches(-400,minZ)||desert.reaches(-385,minZ)||desert.reaches(-400,minZ+15)
                    ||desert.reaches(-385,minZ+15)||desert.reaches(-392,minZ+8));
            for(int z=minZ;z<minZ+16;z++) for(int x=-400;x<-384;x++) {
                if(desert.weight(model.column(x,z),x,z)<=0) continue;
                assertTrue(admitted,"Skipped stony ground at "+x+", "+z);
                hits.set((z+560)*16+x+400);
            }
        }
        assertFalse(StonyDesertBlocks.reachesChunk(model,desert,0,0));
        return hits;
    }
}
