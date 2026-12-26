package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.SalmonRuns;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.MountainBeds;
import org.realisticworldgen.planet.RiverRapidBeds;
import org.realisticworldgen.planet.riverform.ChannelLayer;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SalmonBendTests {
    private PlanetModel model;

    @BeforeAll void buildRiver() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        model=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
    }

    @Test void tributaryCrossesANonRunCellWithoutLeavingTheRiver() {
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

    @Test void nestingGravelUsesTheReachThatCutTheBend() {
        int x=-4382,z=4444;
        var runs=SalmonRuns.of(model);
        var sample=model.column(x,z);
        int local=model.grid.cellAt(x,z);
        int owner=ChannelLayer.reachOf(model.channelOwner(x,z));
        assertNotEquals(local,owner);
        assertTrue(runs.reaches(owner));
        assertTrue(model.rivers.gradient(local)>Redds.MOST_GRADE);
        assertTrue(model.rivers.gradient(owner)<Redds.MOST_GRADE);
        var bed=new RiverBedPainters.Column(model,null,sample,x,z,model.config.seaLevel(),
                null,null,false,null,null,false,RiverRapidBeds.at(model,x,z,sample),null);
        assertEquals(owner,bed.where().cell());
        assertEquals(Sediment.GRAVEL,LegacyBedPainter.sediment(bed));
        assertTrue(MountainBeds.read(model,bed.where(),bed.type(),x,z).line()<0);
        assertTrue(Redds.gravelAt(model,runs,x,z)>0);

        // The adjacent steep reach still fails.
        assertEquals(local,ChannelLayer.reachOf(model.channelOwner(-4388,4446)));
        assertEquals(0.0,Redds.gravelAt(model,runs,-4388,4446));
        // The former pool column is now on the bank, still owned by the bend.
        assertEquals(owner,ChannelLayer.reachOf(model.channelOwner(-4371,4446)));
        assertEquals(0.0,Redds.gravelAt(model,runs,-4371,4446));

        // Inside the same bend on both lake layouts, within range of the next step.
        int poolX=-4379,poolZ=4441;
        var pool=model.column(poolX,poolZ);
        assertEquals(local,model.grid.cellAt(poolX,poolZ));
        assertEquals(owner,ChannelLayer.reachOf(model.channelOwner(poolX,poolZ)));
        assertTrue(pool.channelDistance()<Redds.CHANNEL);
        assertTrue(pool.rapid()<=Redds.MOST_BROKEN);
        double across=pool.channelDistance()/Redds.CHANNEL;
        int reach=(int)Math.round(Redds.TAIL_REACH*(1-across*across));
        assertTrue(Redds.tailOfPool(model,poolX,poolZ,pool.riverWater())<=reach);
        assertTrue(pool.riverWater()-pool.height()>Redds.MOST_DEPTH);
        assertEquals(0.0,Redds.gravelAt(model,runs,poolX,poolZ));
    }
}
