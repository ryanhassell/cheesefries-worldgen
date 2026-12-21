package org.realisticworldgen.fabric;

import java.util.Arrays;
import java.util.List;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.RiverNetwork;

/** Immutable once per planet. Only the server builds this index. Neither the index nor
 *  coordinates of unsurveyed falls travel in the map packet. */
final class AtlasWaterfalls {
    private final int half;
    private final long[] keys;

    AtlasWaterfalls(PlanetGrid grid,List<RiverNetwork.Waterfall> falls) {
        half=(grid.config.side()+31)/32;
        boolean wrap=grid.config.topology()==PlanetConfig.Topology.WRAPPED;
        long[] entries=new long[falls.size()];
        int count=0;
        for(var fall:falls) {
            // Match PlanetSites.fallSite, including negative fractional block coordinates.
            var at=grid.block(grid.face(fall.from()),fall.x(),fall.z());
            int x=((int)Math.floor(at[0])>>4)+half,z=((int)Math.floor(at[1])>>4)+half;
            if(wrap) {x=Math.floorMod(x,2*half);z=Math.floorMod(z,2*half);}
            if(x>=0&&x<2*half&&z>=0&&z<2*half) entries[count++]=key(x,z);
        }
        keys=count==entries.length?entries:Arrays.copyOf(entries,count);
        Arrays.sort(keys);
    }

    // Interleaving the two chunk axes puts each aligned quadtree cell in one
    // contiguous range. A whole-planet view still needs just one lookup per cell.
    private static long key(int x,int z) {
        return Long.expand(x,0x55555555L)|Long.expand(z,0xaaaaaaaaL);
    }

    AtlasStore.Cell forView(AtlasStore.Cell cell,int level,boolean debug) {
        var sample=debug?cell.sample():cell.sample().publicView();
        // A partial record or reveal authorizes only the displayed representative.
        // A complete cell can summarize all of its chunks, as with the river flag.
        long full=1L<<(2*level),mask=cell.explored()==full?full-1:0;
        long first=key(sample.chunkX()+half,sample.chunkZ()+half)&~mask;
        int i=Arrays.binarySearch(keys,first);
        if(i>=0||(~i<keys.length&&keys[~i]<=first+mask)) sample=sample.withWaterfall();
        return new AtlasStore.Cell(sample,cell.explored());
    }
}
