package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CellPrecipitation;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;

import static org.junit.jupiter.api.Assertions.*;

class PowderSnowDriftTests {
    private static long pos(int x,int y,int z) {
        return ((long)x&0x3ffffffL)<<38|((long)z&0x3ffffffL)<<12|(y&4095);
    }

    @Test void lastLayerThawsInPatchesAcrossAdjacentChunks() {
        var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.55,.25,.45,63,PlanetConfig.Topology.WRAPPED,true));
        var policy=SurfaceSnowBudget.Policy.temperate();
        var empty=SurfaceSnowBudget.initial(847,303,0,policy,0);
        var pack=SurfaceSnowBudget.advance(policy,empty,1200,new CellPrecipitation(14,0),-8).state();
        var thaw=SurfaceSnowBudget.advance(policy,pack,25200,new CellPrecipitation(0,0),2.3).state();
        double depth=SurfaceSnowVisualLedger.depthMetresFor(thaw);
        assertTrue(depth>.06 && depth<.07);
        int side=64;
        int[] layers=new int[side*side];
        int covered=0,edges=0,seams=0,checks=0;
        for(int z=-32;z<32;z++)for(int x=-32;x<32;x++) {
            int i=(z+32)*side+x+32;
            double metres=SnowDepthField.blend(grid,x+.5,z+.5,cell->depth);
            int n=PowderSnowStormPolicy.naturalLayers(metres*100,pos(x,80+x/4,z),SnowDepthField.salt(847));
            layers[i]=n;
            covered+=n;
            if(x>-32&&n!=layers[i-1]) {edges++;if(x%16==0)seams++;}
            if(z>-32&&n!=layers[i-side]) {edges++;if(z%16==0)seams++;}
            if(x>-32&&z>-32&&n!=layers[i-1]&&n==layers[i-side-1]&&layers[i-1]==layers[i-side])checks++;
        }
        assertEquals(depth/.125,covered/(double)layers.length,.06);
        assertTrue(edges<1200,"fragmented snow edges: "+edges);
        assertTrue(seams<64,"disconnected chunk borders: "+seams);
        assertTrue(checks<12,"alternating two-by-two squares: "+checks);
    }

    @Test void changingHeightDoesNotRerollTheFractionalLayer() {
        for(long salt:new long[]{847,-848})for(int x=-18;x<=18;x++)for(int z=-18;z<=18;z++) {
            long flat=pos(x,64,z),slope=pos(x,100+x/2+z/3,z);
            for(double fraction:new double[]{.1,.5,.9}) {
                int extra=SurfaceStormSnowVisualPolicy.sampledLayers(fraction*.125,flat,salt);
                assertEquals(extra,PowderSnowStormPolicy.naturalLayers(fraction*12.5,slope,salt));
                assertEquals(13+extra,PowderSnowStormPolicy.naturalLayers((13+fraction)*12.5,slope,salt));
            }
        }
    }

    @Test void powderKeepsItsWholeLayersAndStackLimit() {
        for(int n=0;n<=32;n++)assertEquals(Math.min(n,24),
                PowderSnowStormPolicy.naturalLayers(n*12.5,pos(-16,73,15),847));
        assertThrows(IllegalArgumentException.class,()->PowderSnowStormPolicy.naturalLayers(Double.NaN,0,0));
    }
}
