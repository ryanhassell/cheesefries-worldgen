package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Noise;

/** Short falls within the generating chunk. Only a shallow, actually laid ore cell can shed
 *  a fragment. Each step is strictly downhill. No samples, writes or deferred jobs next door. */
final class HillsideFloat {
    private HillsideFloat() {}
    private static final int[] DX={1,1,0,-1,-1,-1,0,1},DZ={0,1,1,1,0,-1,-1,-1};
    private static final long TALUS=0x6A93AE52L;
    @FunctionalInterface interface Height {int at(int index);}
    record Landing(int index,int pieces) {}

    static boolean carries(Ore ore) {
        return switch(ore) {
            case IRON,COPPER,GOLD,SILVER,TIN,LEAD,ZINC,PLATINUM,URANIUM,
                    RUBY,GARNET,SAPPHIRE,LAPIS,JADE,EMERALD -> true;
            default -> false;
        };
    }

    static long draw(long seed,int dx,int dz) {
        return Noise.mix(seed^TALUS^dx*0x9E3779B97F4A7C15L^dz*0x85157AF5D66D8415L);
    }

    static boolean sheds(long draw) {return Noise.unit(draw)<1.0/12;}

    static Landing fall(int source,long draw,Height height) {
        int here=source,steps=0,limit=1+(int)(Noise.unit(~draw)*9);
        for(;steps<limit;steps++) {
            int x=here&15,z=here>>4,next=here,lowest=height.at(here);
            int start=(int)Noise.mix(draw+steps);
            for(int k=0;k<8;k++) {
                int dir=(start+k)&7;
                int nx=x+DX[dir],nz=z+DZ[dir];
                if(nx<0||nx>=16||nz<0||nz>=16) continue;
                int i=nx+16*nz,y=height.at(i);
                if(y<lowest) {lowest=y;next=i;}
            }
            if(next==here) break;
            here=next;
        }
        return steps==0?null:new Landing(here,4-(steps-1)*4/9);
    }
}
