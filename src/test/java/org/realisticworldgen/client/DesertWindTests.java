package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesertWindTests {
    @Test void sunnyDryBasinCannotEmitAPuffColumn() {
        var s=new Air.State();
        s.skyOpen=true;
        s.sunUp=true;
        for(double elevation:new double[]{.3,.6,1})for(float temp:new float[]{.8F,1,1.5F,2}) {
            s.sunY=elevation;
            s.temperature=temp;
            assertFalse(WindAir.canLiftSnow(s));
        }
        s.freezing=true;
        assertFalse(WindAir.canLiftSnow(s));
        s.temperature=-.3F;
        assertTrue(WindAir.canLiftSnow(s));
        s.underwater=true;
        assertFalse(WindAir.canLiftSnow(s));
        s.underwater=false;
        s.rain=.5F;
        assertFalse(WindAir.canLiftSnow(s));
    }

    @Test void trackedStormKeepsItsFogWithoutRequiringACloudPass() {
        try {
            SandLook.set(new SandLook.Wall(0,0,0,0,1,0,64,1,.8f,.6f,.4f),-5);
            SandLook.exposure(.7);
            assertDoesNotThrow(()->DustWallRenderer.drawAfterClouds(null));
            assertDoesNotThrow(()->DustWallRenderer.drawAfterCloudsGuarded(null));
            assertEquals(.7*DustWallLook.fogShare(-5),SandLook.fogShare(),1e-10);
            assertEquals(1,SandLook.wallStrength());
        } finally {
            SandLook.clear();
        }
    }
}
