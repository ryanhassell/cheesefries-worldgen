package org.realisticworldgen.fabric;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.ColumnCache;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import static org.junit.jupiter.api.Assertions.*;

class RareValleyKettleTests {
    static PlanetModel model() {
        var m=new PlanetModel(847,new PlanetConfig(8192,32,16,.60,.35,.45,63,PlanetConfig.Topology.BOUNDED,true));
        m.riverTypes();
        return m;
    }

    @Test void remoteCoastDoesNotReadKettleFloors() {
        var m=model();
        var coast=m.column(3456,384);
        assertFalse(Double.isFinite(coast.water()));
        var cache=m.columnCache();
        long tiles=m.fineErosion().tilesComputed(),reads=cache.hits()+cache.misses();
        var remote=RareValleyPainters.read(m,coast,3456,384);
        assertSame(coast,remote.sample());
        assertFalse(remote.rebuild());
        assertEquals(tiles,m.fineErosion().tilesComputed(),"remote kettle erosion");
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());
        checkLastKettle(m);
    }

    @Test void lastKettleCanBeTheFirstQuery() {
        checkLastKettle(model());
    }

    private static void checkLastKettle(PlanetModel m) {
        // Trigger from the real basin before requesting the inventory. Rejected candidates
        // earlier in the river table must not shift the ID used by the hollow noise.
        var sample=m.column(3089,-2507);
        var first=RareValleyPainters.read(m,sample,3089,-2507);
        assertTrue(first.rebuild());
        assertTrue(first.sample().height()<sample.height());
        var ix=RareValleyPainters.index(m);
        assertEquals(6,ix.kettles.size());
        var site=ix.kettles.getLast();
        assertEquals(219,site.cell());
        assertEquals(5,site.id());
        var b=RareValleyPainters.kettleBasin(m,site);
        assertEquals(651091697,Arrays.hashCode(b.scour));
        assertEquals(1418368415,Arrays.hashCode(b.water));
        int changed=0;
        for(int j=0;j<b.h;j++) for(int i=0;i<b.w;i++) {
            int x=b.x0+i,z=b.z0+j,k=b.at(x,z);
            if(b.scour[k]<=0) continue;
            var raw=m.column(x,z);
            var r=RareValleyPainters.read(m,raw,x,z);
            assertTrue(r.rebuild());
            assertEquals(raw.height()-b.scour[k],r.sample().height());
            assertEquals(Double.isNaN(b.water[k])?raw.water():b.water[k],r.sample().water());
            changed++;
        }
        assertEquals(97,changed);
    }
}
