package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.ShadowMask;

import static org.junit.jupiter.api.Assertions.*;

/** The shared-mask questions the sky effects ask (CR8). The Wave-1 prism tests were retired with the prism path (CR25). */
final class CloudShadowVolumeTests {
    @Test void terrainAndWaterReceiversUseExactSurfaceAndRejectCliffs() {
        assertEquals(81,StormShadowTerrain.surface(80,false,0),0);
        assertEquals(80.75,StormShadowTerrain.surface(80,true,.75),0);
        assertTrue(StormShadowTerrain.fits(80,82,84,85));
        assertFalse(StormShadowTerrain.fits(70,82,84,85));
    }

    @Test void maskRespectsSunThresholdHorizonThrowAndOpacityCap() {
        assertEquals(DistantStormCloudShadow.MIN_SUN,ShadowMask.MIN_SUN,0);
        assertEquals(DistantStormCloudShadow.MAX_THROW,ShadowMask.MAX_THROW,0);
        assertEquals(.82,CloudShadowVolume.MASK_CAP,0);
    }

    private static ShadowMask cumulusMask(double x,double z,double radius,double base,double depth) {
        var mask=new ShadowMask();
        mask.clear(0,0);
        mask.addCumulus(new CumulusInstance(1L,x,z,radius,depth,base,1,0));
        return mask;
    }

    @Test void maskLiftingCloudMovesItsShadowWithTheSunLikeThePrismPath() {
        var low=cumulusMask(16,16,16,192,16);
        var raised=cumulusMask(16,16,16,320,16);
        assertTrue(CloudShadowVolume.maskOpacity(low,-48,64,16,.5,1,0,0)>0);
        assertEquals(0,CloudShadowVolume.maskOpacity(raised,-48,64,16,.5,1,0,0),0);
        assertTrue(CloudShadowVolume.maskOpacity(raised,-112,64,16,.5,1,0,0)>0);
        assertEquals(0,CloudShadowVolume.maskOpacity(low,-112,64,16,.5,1,0,0),0);
    }

    @Test void maskRainKeepsSixtyFivePercentOfTheShadowLikeThePrismPath() {
        var thin=cumulusMask(16,16,40,192,8);
        double dry=CloudShadowVolume.maskOpacity(thin,16,64,16,0,1,0,0);
        assertTrue(dry>0&&dry<CloudShadowVolume.MASK_CAP,"thin enough not to hit the cap: "+dry);
        assertEquals(.65*dry,CloudShadowVolume.maskOpacity(thin,16,64,16,0,1,0,1),1e-9);
    }

    @Test void maskFirstFindsTheRaisedCloudAndIgnoresLayersAboveTheRayStart() {
        var raised=cumulusMask(16,16,16,320,16);
        var hit=CloudShadowVolume.maskFirst(raised,16,256,16,0,1,0,true);
        assertNotNull(hit);assertEquals(320,hit.y(),8);
        assertNull(CloudShadowVolume.maskFirst(cumulusMask(16,16,16,192,16),16,256,16,0,1,0,true));
    }
}
