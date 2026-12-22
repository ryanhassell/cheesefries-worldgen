package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InstrumentEdgeTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static class Edge implements BlockGetter {
        BlockPos reader;
        BlockState comparator;
        boolean resident, corner=true, stone=true;
        int reads;

        boolean ready(BlockPos p) {
            return (resident||p.getX()>>4!=reader.getX()>>4||p.getZ()>>4!=reader.getZ()>>4)
                    &&(corner||p.getZ()>=0);
        }
        @Override public int getMinY() {return 0;}
        @Override public int getHeight() {return 128;}
        @Override public BlockEntity getBlockEntity(BlockPos p) {throw new AssertionError(p);}
        @Override public FluidState getFluidState(BlockPos p) {throw new AssertionError(p);}
        @Override public BlockState getBlockState(BlockPos p) {
            assertTrue(ready(p),"unloaded read "+p);
            reads++;
            return p.equals(reader)?comparator:(stone?Blocks.STONE:Blocks.GLASS).defaultBlockState();
        }
        BlockPos retry(BlockPos pos,Direction side) {
            return ThermometerBlock.edgeComparator(this,this::ready,pos,side);
        }
    }

    @Test void immediateChangesGuardBothSeamSplitsAndKeepLocalReaders() {
        var edge=new Edge();
        edge.reader=new BlockPos(16,64,0);
        edge.comparator=Blocks.COMPARATOR.defaultBlockState().setValue(ThermometerBlock.FACING,Direction.WEST);
        for(int x:new int[]{15,14}) {
            var source=new BlockPos(x,64,0);
            edge.resident=false;
            assertNull(ThermometerBlock.changedComparator(edge,edge::ready,source,Direction.EAST));
            edge.resident=true;
            edge.corner=false;
            assertNull(ThermometerBlock.changedComparator(edge,edge::ready,source,Direction.EAST));
            edge.corner=true;
            assertEquals(edge.reader,ThermometerBlock.changedComparator(edge,edge::ready,source,Direction.EAST));
        }
        var source=new BlockPos(15,64,0);
        edge.reader=source.east(2);
        assertEquals(edge.reader,ThermometerBlock.changedComparator(edge,edge::ready,source,Direction.EAST));
        edge.reader=source;
        assertEquals(edge.reader,ThermometerBlock.changedComparator(edge,edge::ready,source.west(),Direction.EAST));
        assertEquals(edge.reader,ThermometerBlock.changedComparator(edge,edge::ready,source.west(2),Direction.EAST));
    }

    @Test void readerCanReturnAcrossEitherGapOnAllFourEdges() {
        for(Direction side:Direction.Plane.HORIZONTAL) {
            for(int gap=1;gap<=2;gap++)for(int inset=0;inset<gap;inset++) {
                var edge=new Edge();
                var source=new BlockPos(side.getStepX()==0?-8:side.getStepX()>0?-1-inset:inset,
                        64,side.getStepZ()==0?-8:side.getStepZ()>0?-1-inset:inset);
                edge.reader=source.relative(side,gap);
                edge.comparator=Blocks.COMPARATOR.defaultBlockState().setValue(ThermometerBlock.FACING,side.getOpposite());
                assertNull(edge.retry(source,side));
                assertEquals(inset,edge.reads);
                edge.resident=true;
                assertEquals(edge.reader,edge.retry(source,side));
                edge.comparator=edge.comparator.setValue(ThermometerBlock.FACING,side);
                assertNull(edge.retry(source,side));
            }
        }
    }

    @Test void skipInteriorSameChunkInsulatorAndUnreadyCornerSideInput() {
        var edge=new Edge();
        edge.resident=true;
        edge.comparator=Blocks.COMPARATOR.defaultBlockState().setValue(ThermometerBlock.FACING,Direction.WEST);
        edge.reader=new BlockPos(16,64,0);
        assertNull(edge.retry(edge.reader.west(3),Direction.EAST));
        assertEquals(0,edge.reads);
        edge.corner=false;
        assertNull(edge.retry(edge.reader.west(),Direction.EAST));
        assertNull(edge.retry(edge.reader.west(2),Direction.EAST));
        edge.corner=true;
        assertEquals(edge.reader,edge.retry(edge.reader.west(2),Direction.EAST));
        edge.stone=false;
        assertNull(edge.retry(edge.reader.west(2),Direction.EAST));
        edge.reader=edge.reader.west();
        assertNull(edge.retry(edge.reader.west(),Direction.EAST));
    }

    @Test void weakCellRequiresDirectFacingResidentReaderAndReadySideInputs() {
        for(Direction side:Direction.Plane.HORIZONTAL) {
            var edge=new Edge();
            var cell=new BlockPos(side.getStepX()==0?-8:side.getStepX()>0?-1:0,
                    63,side.getStepZ()==0?-8:side.getStepZ()>0?-1:0);
            edge.reader=cell.relative(side);
            edge.comparator=Blocks.COMPARATOR.defaultBlockState().setValue(ThermometerBlock.FACING,side.getOpposite());
            assertNull(ThermometerBlock.edgeComparator(edge,edge::ready,cell,side,false));
            assertEquals(0,edge.reads);
            edge.resident=true;
            assertEquals(edge.reader,ThermometerBlock.edgeComparator(edge,edge::ready,cell,side,false));
            edge.comparator=edge.comparator.setValue(ThermometerBlock.FACING,side);
            assertNull(ThermometerBlock.edgeComparator(edge,edge::ready,cell,side,false));
            edge.comparator=edge.comparator.setValue(ThermometerBlock.FACING,side.getOpposite());
            edge.reader=cell.relative(side,2);
            edge.reads=0;
            assertNull(ThermometerBlock.edgeComparator(edge,edge::ready,cell,side,false));
            assertEquals(1,edge.reads,"A weak source cannot read past stone");
            assertEquals(edge.reader,edge.retry(cell,side),"Analog instrument can still reach through stone");
        }
        var corner=new Edge();
        corner.reader=new BlockPos(16,63,0);
        corner.comparator=Blocks.COMPARATOR.defaultBlockState().setValue(ThermometerBlock.FACING,Direction.WEST);
        corner.resident=true;
        corner.corner=false;
        assertNull(ThermometerBlock.edgeComparator(corner,corner::ready,corner.reader.west(),Direction.EAST,false));
    }
}
