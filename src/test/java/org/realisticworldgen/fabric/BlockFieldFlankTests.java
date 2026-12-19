package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.BlockFields;
import static org.junit.jupiter.api.Assertions.*;

class BlockFieldFlankTests {
    @Test void keepTheFootprintAndOnlyTrimSteepTopsOnEitherAxis() {
        int changed=0;
        for(double radius:new double[]{1,1.4,2.1,2.7,3,BlockFieldBlocks.MAX_RADIUS})
        for(double aspect:new double[]{.62,.71,.83,1})
        for(int i=0;i<32;i++)
        for(int height=1;height<=BlockFields.MAX_BOULDER;height++) {
            var rock=new BlockFieldBlocks.Boulder(.13,.9,radius,aspect,i*Math.PI/32,height);
            for(int x=-5;x<=5;x++) for(int z=-5;z<=5;z++) {
                double u=x+.5,v=z+.5;
                int old=profile(rock,u,v);
                int now=rock.courses(u,v);
                assertEquals(old>0,now>0);
                assertTrue(now<=old);
                int lowest=old;
                for(int j=0;j<4;j++) {
                    double a=u+(j==0?-1:j==1?1:0);
                    double b=v+(j==2?-1:j==3?1:0);
                    int adjacent=rock.courses(a,b);
                    if(now>0 && adjacent>0) {
                        assertTrue(Math.abs(now-adjacent)<=2);
                        lowest=Math.min(lowest,profile(rock,a,b));
                    }
                }
                if(now!=old) changed++;
                assertEquals(Math.min(old,lowest+2),now);
            }
        }
        assertTrue(changed>0);
    }
    private static int profile(BlockFieldBlocks.Boulder rock,double x,double z) {
        double d=rock.d(x,z);
        return d>=1?0:1+(int)Math.floor((rock.height()-1)*Math.pow(1-d,.85)+.35);
    }
}
