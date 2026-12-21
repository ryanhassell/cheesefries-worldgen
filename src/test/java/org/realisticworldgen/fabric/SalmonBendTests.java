package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.SalmonRuns;

import static org.junit.jupiter.api.Assertions.*;

class SalmonBendTests {
    @Test void tributaryCrossesANonRunCellWithoutLeavingTheRiver() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var model=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var runs=SalmonRuns.of(model);
        var currents=RiverCurrents.of(model);
        int x=-5576,z=-3908;
        var chunk=RiverFlowChunk.build(x>>4,z>>4,0,currents);
        var flow=chunk.sample((z&15)*16+(x&15),1);
        var fish=new BlockPos(x,flow.maxY(),z);
        assertTrue(flow.maxY()>model.config.seaLevel()&&flow.minY()<flow.maxY());
        assertFalse(runs.reachesBlock(x,z));
        assertTrue(runs.reachesBlock(x,z+4));
        assertEquals(model.channelOwner(x,z+4),model.channelOwner(x,z));
        assertTrue(SalmonRun.runBend(model,fish,flow));
        assertTrue(SalmonRun.runBend(model,new BlockPos(x,flow.minY(),z),flow));
        assertFalse(SalmonRun.runBend(model,fish.above(),flow));
        assertFalse(SalmonRun.runBend(model,new BlockPos(x,flow.minY()-1,z),flow));
        assertFalse(SalmonRun.runBend(model,fish,null));
    }
}
