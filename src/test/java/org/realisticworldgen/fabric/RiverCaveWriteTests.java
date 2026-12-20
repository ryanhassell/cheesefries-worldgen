package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Sediment;

import static org.junit.jupiter.api.Assertions.*;

class RiverCaveWriteTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void blockEntitiesSurviveEvenWithoutDatapackTags() {
        for(var block:new Block[]{Blocks.CHEST,Blocks.BARREL,Blocks.SPAWNER,Blocks.BEE_NEST})
            assertTrue(RiverCaveFeatureBlocks.protectedCell(block.defaultBlockState()));
        for(var block:new Block[]{Blocks.AIR,Blocks.WATER,Blocks.STONE})
            assertFalse(RiverCaveFeatureBlocks.protectedCell(block.defaultBlockState()));
    }

    @Test void chestInterruptsTheBarAndKeepsItsLidClear() {
        var bar=new Column(Blocks.STONE,Blocks.CHEST,Blocks.AIR,Blocks.AIR);
        bar.place(-1);
        assertEquals(0,bar.writes);
        assertTrue(bar.cells[1].is(Blocks.CHEST));
        assertTrue(bar.cells[2].isAir());
        assertTrue(bar.cells[3].isAir());
    }

    @Test void repairClearsOnlyUnsupportedSedimentAndRetainsTheContainer() {
        var bar=new Column(Blocks.STONE,Blocks.CHEST,Blocks.GRAVEL,Blocks.GRAVEL);
        bar.place(-1);
        assertEquals(2,bar.writes);
        assertTrue(bar.cells[1].is(Blocks.CHEST));
        assertTrue(bar.cells[2].isAir());
        assertTrue(bar.cells[3].isAir());
    }

    @Test void supportedBarReplaysAndDefersToALaterCave() {
        var bar=new Column(Blocks.STONE,Blocks.WATER,Blocks.WATER,Blocks.WATER);
        bar.place(-1);
        assertEquals(3,bar.writes);
        for(int y=1;y<=3;y++)assertTrue(bar.cells[y].is(Blocks.GRAVEL));
        bar.place(-1);
        assertEquals(0,bar.writes);
        bar.cells[2]=Blocks.WATER.defaultBlockState();
        bar.place(2);
        assertEquals(1,bar.writes);
        assertTrue(bar.cells[1].is(Blocks.GRAVEL));
        assertTrue(bar.cells[2].is(Blocks.WATER));
        assertTrue(bar.cells[3].isAir());
    }

    private static final class Column implements RiverCaveDeltaBlocks.Store {
        private final BlockState[] cells=new BlockState[4];
        private int writes;

        Column(Block... blocks) {
            for(int y=0;y<cells.length;y++)cells[y]=blocks[y].defaultBlockState();
        }

        void place(int reservedY) {
            writes=0;
            var writer=RiverCaveDeltaBlocks.writer(1,3,(x,y,z)->y==reservedY,this);
            for(int y=1;y<=3;y++)writer.at(-1,y,15,Sediment.GRAVEL);
        }

        public BlockState get(int x,int y,int z) {
            assertEquals(-1,x);
            assertEquals(15,z);
            return cells[y];
        }

        public void set(int x,int y,int z,BlockState state) {
            assertNotEquals(0,y);
            get(x,y,z);
            writes++;
            cells[y]=state;
        }
    }
}
