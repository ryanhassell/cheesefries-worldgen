package org.realisticworldgen.client.clouds.style.a;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CloudCoverageRankTests {
    @Test void bounded() {

        assertTrue(SmoothCloudTransitions.permitted(1440,840,4096,false,246.7f));
        assertTrue(SmoothCloudTransitions.permitted(2560,1440,4096,false,246.7f));
        assertFalse(SmoothCloudTransitions.permitted(3840,2160,8192,false,246.7f));
        assertFalse(SmoothCloudTransitions.permitted(1440,840,1024,false,246.7f));
        assertFalse(SmoothCloudTransitions.permitted(1440,840,4096,true,246.7f));
        assertFalse(SmoothCloudTransitions.permitted(1440,840,4096,false,150));
        assertFalse(SmoothCloudTransitions.permitted(1440,840,4096,false,Float.NaN));
        assertFalse(SmoothCloudTransitions.permitted(1440,0,4096,false,246.7f));
    }
    @Test void codeRoundTripsAndAlwaysExcludesSelectedBand() {
        for (int i=1;i<64;i++) for(int side=0;side<2;side++) {
            int code=i+64*side;
            int stored=Math.round((code/255f)*255f);
            int decoded=Math.round((stored/255f)*255f);
            assertEquals(code,decoded);
            float t=i/64f;
            for (int k=0;k<65536;k++) {
                float n=(k+.5f)/65536f;
                float r=side==0 ? t*(1-n)+n : n*t;
                if((side==0 && !(r>=t && r<1)) || (side==1 && !(r<t && r>=0))) {
                    fail("conditional rank failed, code="+code+" rank="+k);
                }
            }
        }
    }
}
