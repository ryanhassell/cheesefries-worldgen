package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SalmonRuns;
import org.realisticworldgen.planet.SodaLakes;

import static org.junit.jupiter.api.Assertions.*;

class SalmonLakeTests {
    @Test void runCrossesASodaLake() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var model=new PlanetModel(847,PlanetConfig.Size.SMALL.config(),s->{},true,true,true,true);
        SodaLakes.configureInletBeds(model,true);
        check(model);
    }

    static void check(PlanetModel model) {
        // All three lie on the run map and within the channel tolerance. Only the first bathes in soda.
        var soda=SodaLakes.of(model);
        var shore=new BlockPos(-5310,78,-3966);
        var inlet=new BlockPos(-5320,76,-3872);
        var mouth=new BlockPos(-5256,58,3715);
        for(var p:new BlockPos[]{shore,inlet,mouth}) {
            int x=p.getX(),z=p.getZ();
            var c=model.column(x,z);
            assertTrue(SalmonRuns.of(model).reachesBlock(x,z));
            assertTrue(c.channelDistance()<SalmonRun.CHANNEL&&Double.isFinite(c.riverWater()));
            assertTrue(p.getY()>Math.floor(c.height())&&p.getY()<=c.riverWater()+1&&p.getY()<=c.water());
            assertEquals(p.equals(shore),soda.bathing(c,x,z,p.getY()+.5)>=0);
        }
        assertFalse(SalmonRun.channelColumn(model,shore));
        assertTrue(SalmonRun.channelColumn(model,inlet));
        assertTrue(SalmonRun.channelColumn(model,mouth));
    }
}
