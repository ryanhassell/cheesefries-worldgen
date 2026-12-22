package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;

import java.util.BitSet;

import static org.junit.jupiter.api.Assertions.*;

class StonyDesertJoinTests {
    @Test void negativeBoundaryIncludesTheSouthernContinuationInEitherOrder() {
        var forward=footprint(false);
        assertEquals(forward,footprint(true));
        // z=-545 and -544 straddle chunks -35 and -34. Six pairs
        // continue across the border, with gaps between the two runs.
        var pairs=forward.get(15*16,16*16);
        pairs.and(forward.get(16*16,17*16));
        assertArrayEquals(new int[]{-399,-392,-391,-390,-389,-388},pairs.stream().map(i->i-400).toArray());
        assertEquals(22,forward.get(16*16,32*16).cardinality());
    }

    private static BitSet footprint(boolean reverse) {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(4096,128,8,.5,.5,.45,63,
                PlanetConfig.Topology.BOUNDED,true,.25,0));
        var desert=StonyDesert.of(model);
        var hits=new BitSet(512);
        for(int step=0;step<2;step++) {
            int start=reverse?1-step:step;
            int minZ=-560+16*start;
            boolean admitted=StonyDesertBlocks.reachesChunk(model,desert,-400,minZ);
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
