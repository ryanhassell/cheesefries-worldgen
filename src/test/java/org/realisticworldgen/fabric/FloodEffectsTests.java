package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FloodEffectsTests {
    @Test void downstreamPushPreservesSignAndAddsLiftOnlyWhenRequested() {
        var canyon=FloodEffects.along(-.6,.8,.25,.02);
        assertEquals(-.15,canyon.x(),1e-12);
        assertEquals(.2,canyon.z(),1e-12);
        assertEquals(.02,canyon.y());
        var wash=FloodEffects.along(.1,-.24,1,0);
        assertEquals(new FloodEffects.Impulse(.1,0,-.24),wash);
    }
}
