package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StormShadowRendererTests {
    @Test void firstFrameAndResetNeverWaitForTheClockToWrap() {
        for (long time : new long[]{0, 1, 12_000, 528_000, Long.MAX_VALUE}) {
            assertTrue(StormShadowRenderer.due(Long.MIN_VALUE, time));
        }
        assertTrue(StormShadowRenderer.due(200, 199));
    }

    @Test void rebuildsEveryFiveTicksAfterAnEligibleFrame() {
        for (long time = 420; time < 425; time++) assertFalse(StormShadowRenderer.due(420, time));
        assertTrue(StormShadowRenderer.due(420, 425));
        assertTrue(StormShadowRenderer.due(420, 900));
    }

    @Test void uniformCloudHasNoRepeatingClearHolesAndFadesBeforeTheGridEnds() throws Exception {
        int inside=StormShadowRenderer.shade(.7,0,0);
        assertTrue(inside>0 && inside<32);
        for(int x=-20;x<=20;x++) for(int z=-20;z<=20;z++)
            assertTrue(inside==StormShadowRenderer.shade(.7,x,z));
        int last=inside;
        for(int x=0;x<=64;x++) {
            int now=StormShadowRenderer.shade(.7,x,0);
            assertTrue(now<=last && now>=0);
            last=now;
        }
        assertTrue(last==0 && StormShadowRenderer.shade(0,0,0)==0);
        try(var in=getClass().getResourceAsStream("/assets/realistic_worldgen/textures/particle/storm_cloud.png")) {
            var brush=javax.imageio.ImageIO.read(in);
            int x=(int)(StormShadowRenderer.BRUSH_UV*brush.getWidth());
            int y=(int)(StormShadowRenderer.BRUSH_UV*brush.getHeight());
            assertTrue((brush.getRGB(x,y)>>>24)>235);
        }
    }
}
