package org.realisticworldgen.fabric;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.planet.ColumnCache;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetSnapshot;
import org.realisticworldgen.planet.PlanetStore;
import static org.junit.jupiter.api.Assertions.*;

class RareValleyKettleTests {
    private static final PlanetConfig CONFIG=new PlanetConfig(8192,32,16,.60,.35,.45,63,PlanetConfig.Topology.BOUNDED,true);
    private record BasinHashes(int scour,int water) {}
    private static final BasinHashes CURRENT=new BasinHashes(-446131331,-1231269857);
    private static final BasinHashes PRE_SHELF=new BasinHashes(651091697,1418368415);

    @Test void remoteCoastDoesNotReadKettleFloors() {
        checkRemoteCoast(new PlanetModel(847,CONFIG),CURRENT);
    }

    private static void checkRemoteCoast(PlanetModel m,BasinHashes expected) {
        m.riverTypes();
        var coast=m.column(3456,384);
        assertFalse(Double.isFinite(coast.water()));
        var cache=m.columnCache();
        long tiles=m.fineErosion().tilesComputed(),reads=cache.hits()+cache.misses();
        var remote=RareValleyPainters.read(m,coast,3456,384);
        assertSame(coast,remote.sample());
        assertFalse(remote.rebuild());
        assertEquals(tiles,m.fineErosion().tilesComputed(),"remote kettle erosion");
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());
        checkLastKettle(m,expected);
    }

    @Test void lastKettleCanBeTheFirstQuery() {
        var m=new PlanetModel(847,CONFIG);
        m.riverTypes();
        checkLastKettle(m,CURRENT);
    }

    @Test void preShelfManifestKeepsTheOriginalKettleAfterRecoveryAndReopen(@TempDir Path dir) throws IOException {
        // Seed 847 before the lake shelf pass. Exercise the actual recovery path, then its saved snapshot.
        var path=dir.resolve("planet.dat");
        PlanetStore.write(path,new PlanetStore.Manifest(847,CONFIG,PlanetModel.ALGORITHM_VERSION,3933419961153527885L));
        var recovered=PlanetSnapshot.loadOrCreate(path,847,CONFIG,s->{});
        assertFalse(recovered.restored);
        checkRemoteCoast(recovered,PRE_SHELF);
        var restored=PlanetSnapshot.loadOrCreate(path,847,CONFIG,s->{});
        assertTrue(restored.restored);
        restored.riverTypes();
        checkLastKettle(restored,PRE_SHELF);
    }

    private static void checkLastKettle(PlanetModel m,BasinHashes expected) {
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
        assertEquals(expected.scour(),Arrays.hashCode(b.scour));
        assertEquals(expected.water(),Arrays.hashCode(b.water));
        int changed=0,wet=0;
        for(int j=0;j<b.h;j++) for(int i=0;i<b.w;i++) {
            int x=b.x0+i,z=b.z0+j,k=b.at(x,z);
            if(b.scour[k]<=0) continue;
            var raw=m.column(x,z);
            var r=RareValleyPainters.read(m,raw,x,z);
            assertTrue(r.rebuild());
            assertEquals(raw.height()-b.scour[k],r.sample().height());
            assertEquals(Double.isNaN(b.water[k])?raw.water():b.water[k],r.sample().water());
            if(Double.isFinite(b.water[k])) {
                assertEquals(RareValleyPainters.Kind.KETTLE,r.kind());
                assertTrue(r.sample().water()>r.sample().height());
                wet++;
            }
            changed++;
        }
        assertEquals(97,changed);
        assertEquals(68,wet);
    }
}
