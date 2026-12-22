package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ThermometerReading.Source.*;

class ThermometerComparatorTests {
    private static BlockState plate;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Test the actual properties without registering a new block in a frozen registry.
        plate=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE)
                .add(ThermometerBlock.FACING,ThermometerBlock.LEVEL,ThermometerBlock.POWER)
                .create(Block::defaultBlockState,BlockState::new).any()
                .setValue(ThermometerBlock.FACING,Direction.WEST).setValue(ThermometerBlock.LEVEL,5)
                .setValue(ThermometerBlock.POWER,0);
    }

    @Test void clampedFourDegreeBandsUseLocalAirOnBothSources() {
        for(var source:java.util.List.of(PLANET,VANILLA)) {
            assertEquals(0,ThermometerReading.of(source,-80).signal());
            for(int signal=0;signal<=15;signal++) {
                double edge=-20+4*signal;
                assertEquals(signal,ThermometerReading.of(source,edge).signal());
                assertEquals(Math.max(0,signal-1),ThermometerReading.of(source,Math.nextDown(edge)).signal());
            }
            assertEquals(15,ThermometerReading.of(source,70).signal());
        }
    }

    @Test void frostChangesOutputWithoutMovingTheGlassAndTheReverseIsAlsoPossible() {
        var frost=ThermometerReading.of(PLANET,-1);
        var thaw=ThermometerReading.of(PLANET,1);
        var cold=ThermometerBlock.indicate(plate,frost);
        var warm=ThermometerBlock.indicate(cold,thaw);
        assertEquals("-1.0",frost.formattedCelsius());
        assertEquals("1.0",thaw.formattedCelsius());
        assertEquals(4,cold.getValue(ThermometerBlock.LEVEL).intValue());
        assertEquals(cold.getValue(ThermometerBlock.LEVEL),warm.getValue(ThermometerBlock.LEVEL));
        assertEquals(4,cold.getValue(ThermometerBlock.POWER).intValue());
        assertEquals(5,warm.getValue(ThermometerBlock.POWER).intValue());
        assertEquals(Direction.WEST,warm.getValue(ThermometerBlock.FACING));
        assertTrue(ThermometerBlock.signalChanged(cold,warm));
        assertTrue(ThermometerBlock.signalChanged(warm,cold));
        assertSame(warm,ThermometerBlock.indicate(warm,ThermometerReading.of(PLANET,0)));

        var four=ThermometerBlock.indicate(warm,ThermometerReading.of(VANILLA,4));
        var five=ThermometerBlock.indicate(four,ThermometerReading.of(VANILLA,5));
        assertNotEquals(four.getValue(ThermometerBlock.LEVEL),five.getValue(ThermometerBlock.LEVEL));
        assertFalse(ThermometerBlock.signalChanged(four,five));
    }

    @Test void missingReadingDropsWarmOutputOnceAndRetainsLastDialUntilRecovery() {
        var valid=ThermometerReading.of(VANILLA,25);
        var hot=ThermometerBlock.indicate(plate,valid);
        var missing=ThermometerBlock.indicate(hot,ThermometerReading.unavailable());
        assertTrue(ThermometerBlock.signalChanged(hot,missing));
        assertEquals(0,missing.getValue(ThermometerBlock.POWER).intValue());
        assertEquals(hot.getValue(ThermometerBlock.LEVEL),missing.getValue(ThermometerBlock.LEVEL));
        assertSame(missing,ThermometerBlock.indicate(missing,ThermometerReading.unavailable()));
        assertSame(hot,ThermometerBlock.indicate(missing,valid));
    }

    @Test void unloadedEdgesNeverReadPastTheLoadedNeighbor() {
        var pos=new BlockPos(14,64,3);
        var near=pos.east();
        var far=near.east();
        class Edge implements BlockGetter {
            Block first=Blocks.STONE;
            int reads;
            @Override public int getMinY() {return 0;}
            @Override public int getHeight() {return 128;}
            @Override public BlockEntity getBlockEntity(BlockPos p) {throw new AssertionError();}
            @Override public FluidState getFluidState(BlockPos p) {throw new AssertionError();}
            @Override public BlockState getBlockState(BlockPos p) {
                reads++;
                return (p.equals(near)?first:Blocks.COMPARATOR).defaultBlockState();
            }
        }
        var edge=new Edge();
        assertNull(ThermometerBlock.loadedComparator(edge,p->false,pos,Direction.EAST));
        assertEquals(0,edge.reads);
        assertNull(ThermometerBlock.loadedComparator(edge,p->p.getX()<16,pos,Direction.EAST));
        assertEquals(1,edge.reads);
        assertEquals(far,ThermometerBlock.loadedComparator(edge,p->true,pos,Direction.EAST));
        edge.first=Blocks.AIR;
        assertNull(ThermometerBlock.loadedComparator(edge,p->true,pos,Direction.EAST));
        edge.first=Blocks.COMPARATOR;
        assertEquals(near,ThermometerBlock.loadedComparator(edge,p->p.getX()<16,pos,Direction.EAST));
    }
}
