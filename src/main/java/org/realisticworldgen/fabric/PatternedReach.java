package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PatternedGround;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

/** Keep distant structure and terrain queries off the global patterned-ground build.
 *  Only rule out a field if no cell that could supply its centre has positive potential. */
final class PatternedReach {
    // The index covers ceil(radius * REACH) + 12 from a rounded field centre.
    // Include a whole 64-block bin, a chunk with its one-block fringe, and rounding.
    private static final double MARGIN=Math.ceil(PatternedGround.RADIUS_MAX*PatternedGround.REACH)+12+64+17+2;
    private final int[] recent=new int[1024];

    static boolean possible(PlanetModel p,int x,int z) {
        double width=p.config.cellWidth();
        if(p.config.topology()!=PlanetConfig.Topology.BOUNDED||width<64) return true;
        var memo=p.derived(PatternedReach.class);
        if(memo==null) memo=p.derive(PatternedReach.class,new PatternedReach());
        int cell=p.grid.cellAt(x,z),key=cell+1,slot=(int)Noise.mix(cell)&(memo.recent.length-1);
        // One signed int carries both key and result. Races can only evict an answer.
        int held=memo.recent[slot];
        if(Math.abs(held)==key) return held>0;
        boolean hit=nearby(p,cell,(int)Math.ceil(MARGIN/width));
        memo.recent[slot]=hit?key:-key;
        return hit;
    }

    private static boolean nearby(PlanetModel p,int cell,int reach) {
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++)
            if(!(PatternedGround.potential(p,p.grid.neighbor(cell,dx,dz))<=0)) return true;
        return false;
    }
}
