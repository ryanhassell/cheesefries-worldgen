package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverMargins;
import org.realisticworldgen.planet.Sediment;

import static org.junit.jupiter.api.Assertions.*;

class RiverBedOwnershipTests {
    private static final BlockPos BED=new BlockPos(17258,143,10482);

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static PlanetModel.Sample margin(double water,double river) {
        return new PlanetModel.Sample(143,water,.4,.4,0,0,0,0,0,0,Sediment.SAND,
                0,0,.9,river,Double.NaN,0,0,0,1,0);
    }

    @Test void aWellOnTheBankIsNotTheRiver() {
        assertEquals(3,RiverMargins.reedFromDensity(-8017371772679740918L,BED.getX(),BED.getZ(),1));
        assertFalse(RiverMarginDecoration.onWaterPlane(margin(Double.NEGATIVE_INFINITY,143),144));
        assertFalse(RiverMarginDecoration.onWaterPlane(margin(146,146),144));
        assertTrue(RiverMarginDecoration.onWaterPlane(margin(144.9,145.1),144));
        assertTrue(RiverMarginDecoration.onWaterPlane(margin(Double.NEGATIVE_INFINITY,144.3),144));
    }

    @Test void brushableLootNeedsNoStructureBoxToBeProtected() {
        for(var block:List.of(Blocks.SUSPICIOUS_SAND,Blocks.SUSPICIOUS_GRAVEL,Blocks.BARREL)) {
            assertTrue(block.defaultBlockState().hasBlockEntity());
            assertFalse(RiverMarginDecoration.maySilt(block.defaultBlockState(),BED,0,List.of()));
        }
    }

    @Test void theSameGravelCanBeSlackBedStructureOrRedd() {
        var gravel=Blocks.GRAVEL.defaultBlockState();
        var box=new BoundingBox(17258,143,10482,17259,145,10483);
        assertFalse(RiverMarginDecoration.maySilt(gravel,BED,.001,List.of(box)));
        assertTrue(RiverMarginDecoration.maySilt(gravel,BED.west(),.001,List.of(box)));
        assertTrue(RiverMarginDecoration.maySilt(gravel,BED,.001,List.of()));
        assertFalse(RiverMarginDecoration.maySilt(gravel,BED,Redds.LEAST_GRADE,List.of()));
    }
}
