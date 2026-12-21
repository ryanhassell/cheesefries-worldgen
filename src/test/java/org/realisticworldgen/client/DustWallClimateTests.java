package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class DustWallClimateTests {
    private static WeatherFrame frame(float precipitation,float liquid) {
        var grid=AtmosGrid.of(new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var d=new AtmosDiagnostics(grid.count());
        var state=new AtmosState(0,100,grid.count());
        Arrays.fill(state.ts,15);
        Arrays.fill(d.hMeanY,63);
        Arrays.fill(d.precip,precipitation);
        Arrays.fill(d.rainFrac,liquid);
        return FrameQuantizer.build(state,d,grid,847,.25f,.5f,0);
    }

    private static double read(WeatherFrame frame,int ground) {
        var s=WeatherSampler.sample(frame,frame,0,ground+2,0,ground,0,new WeatherSample());
        return DustWallClimate.exposure(ground+2,ground,63,true,false,s.airC,s.surfaceC,s.rainIntensity,s.snowIntensity);
    }

    @Test void sameAirMassHasDryPlainAndFreezingSummit() {
        var dry=frame(0,1);
        assertEquals(1,read(dry,64),1e-6);
        assertEquals(0,read(dry,260));
        assertEquals(0,read(frame(.03f,0),64));
        assertEquals(0,read(frame(.03f,1),64));
        assertEquals(0,read(frame(.03f,.5f),64));
    }

    @Test void snowIceShelterAndFlyingOverrideTransportButHotPlateausWork() {
        assertEquals(0,DustWallClimate.exposure(66,64,63,true,true,18,15,0,0));
        assertEquals(0,DustWallClimate.exposure(66,64,63,false,false,18,15,0,0));
        assertEquals(0,DustWallClimate.exposure(194,64,63,true,false,18,15,0,0));
        assertEquals(0,DustWallClimate.exposure(242,240,63,true,false,4,8,0,0));
        assertEquals(1,DustWallClimate.exposure(242,240,63,true,false,18,15,0,0));
        assertEquals(0,DustWallClimate.exposure(242,240,63,true,false,18,-2,0,0));
        assertEquals(0,DustWallClimate.exposure(66,64,63,true,false,18,15,0,.06));
        assertEquals(0,DustWallClimate.exposure(66,64,63,true,false,Double.NaN,15,0,0));
    }

    @Test void staleAndOffWindowCannotUseClampedPlain() {
        var f=frame(0,1);
        for(double stale:new double[]{0,1}) {
            var now=new AtmosphereNow(true,f.sourceId(),1,0,0,0,1,stale,false,f,f,0,0,
                    AtmosphereNow.Player.CALM,AtmosphereNow.Player.CALM,List.of(),List.of());
            assertEquals(stale>0,DustWallClimate.covered(now,0,0));
            assertFalse(DustWallClimate.covered(now,100000,0));
        }
        assertFalse(DustWallClimate.covered(AtmosphereNow.EMPTY,0,0));
    }

    @Test void rawEventAndLatchedWallShareTheSnowVeto() {
        var storm=new WeatherEventState(WeatherEventState.Kind.SANDSTORM,1,0,false,25);
        try {
            SandLook.set(new SandLook.Wall(0,0,0,0,1,0,63,1,1,1,1),0);
            for(double exposure:new double[]{1,.5,0}) {
                SandLook.exposure(exposure);
                assertEquals(exposure,SandstormFogPolicy.driven(storm,0,SandLook.fogShare()));
                assertEquals(exposure,SandstormFogPolicy.driven(null,SandLook.wallStrength(),SandLook.fogShare()));
            }
        } finally {SandLook.clear();}
        assertEquals(1,SandLook.fogShare());
    }

    @Test void transportKeepsItsMassAndTapersBehindTheLastSheet() {
        assertEquals(0,AeolianDustView.massStrength(0));
        assertEquals(.15,AeolianDustView.massStrength(1));
        assertEquals(.5,AeolianDustView.massStrength(25));
        assertEquals(1,AeolianDustView.massStrength(200));
        assertEquals(.5,DustWallClimate.target(0,.5,500,1));
        assertEquals(.5,DustWallClimate.target(0,.5,-75,1));
        assertEquals(.25,DustWallClimate.target(0,.5,-93.75,1));
        assertEquals(0,DustWallClimate.target(0,.5,-112.5,1));
        assertEquals(0,DustWallClimate.target(1,0,0,0));
        assertEquals(0,DustWallClimate.target(0,1,0,0));
    }

    @Test void bothLayersFadeAndStayWithinOriginalBudget() {
        var p=new DustWallGeometry.Params();
        var scene=new DustWallGeometry.Scene();
        p.camY=66;p.frontZ=-135;p.time=123.456;
        for(var row:p.ground) Arrays.fill(row,64);
        int[] peak={0,0};
        for(int tick=0;tick<=25;tick++) {
            p.opacity=tick==0?0:DustWallClimate.approach(p.opacity,1);
            DustWallGeometry.build(p,scene);
            assertTrue(scene.total()<=DustWallGeometry.MAX_QUADS);
            if(tick==0) assertEquals(0,scene.total());
            for(int layer=0;layer<2;layer++) {
                var mesh=scene.layers[layer];
                int max=0;
                for(int j=0;j<mesh.quads*4;j++) max=Math.max(max,mesh.argb[j]>>>24);
                assertTrue(max>=peak[layer]&&max-peak[layer]<=11);
                peak[layer]=max;
            }
        }
        assertTrue(peak[0]>150&&peak[1]>40);
        assertEquals(0,DustWallGeometry.density(1,0,1));
        assertTrue(DustWallGeometry.density(.999999,0,1)<1e-6);
    }

    @Test void rollingFrontBendsContinuouslyWithoutCrossingSheets() {
        double min=100,max=-100;
        for(int i=0;i<=DustWallGeometry.COLUMNS;i++) {
            double bend=DustWallGeometry.groundOffset(i,17);
            min=Math.min(min,bend);max=Math.max(max,bend);
            assertTrue(Math.abs(bend-DustWallGeometry.groundOffset(i,17.05))<.2);
            assertEquals(bend,DustWallGeometry.offset(bend,0));
            assertEquals(12,bend-DustWallGeometry.offset(bend,1),1e-6);
        }
        assertTrue(max-min>8);
    }
}
