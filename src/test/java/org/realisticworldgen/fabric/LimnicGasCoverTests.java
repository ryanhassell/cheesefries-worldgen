package org.realisticworldgen.fabric;

import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.LimnicLakes.Dressing;
import org.realisticworldgen.planet.LimnicLakes.Floor;
import org.realisticworldgen.planet.LimnicLakes.Plant;

import static org.junit.jupiter.api.Assertions.*;

class LimnicGasCoverTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // One corner of a negative chunk. No other column is available, even for reads.
    private static final class Column implements LimnicGasBlocks.Store {
        final BlockState[] cells=new BlockState[8];
        int writes;
        Column() {
            Arrays.fill(cells,Blocks.AIR.defaultBlockState());
            cells[0]=Blocks.DIRT.defaultBlockState();
        }
        public BlockState get(int x,int y,int z) {
            assertEquals(-1,x);
            assertEquals(-16,z);
            return cells[y-63];
        }
        public void set(int x,int y,int z,BlockState state) {
            get(x,y,z);
            cells[y-63]=state;
            writes++;
        }
        void dress(int top,Floor floor,Plant plant) {
            LimnicGasBlocks.dress(this,-1,top,-16,new Dressing(floor,plant));
        }
    }

    @Test void noFloatingCaneOrClearingThroughAGap() {
        for(int height=1;height<=4;height++) {
            var c=new Column();
            Arrays.fill(c.cells,1,height+1,Blocks.SUGAR_CANE.defaultBlockState());
            c.cells[height+2]=Blocks.SUGAR_CANE.defaultBlockState();
            c.dress(63,Floor.COARSE,Plant.NONE);
            assertTrue(c.cells[0].is(Blocks.COARSE_DIRT));
            for(int i=1;i<=height;i++) assertTrue(c.cells[i].isAir());
            assertTrue(c.cells[height+2].is(Blocks.SUGAR_CANE));
            assertEquals(height+1,c.writes);
        }
    }

    @Test void submergedPlantAndWaterRemainIntact() {
        for(int top:new int[]{65,64,63}) {
            var c=new Column();
            c.cells[1]=Blocks.TALL_SEAGRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER);
            c.cells[2]=c.cells[1].setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER);
            assertFalse(c.cells[2].getFluidState().isEmpty());
            c.dress(top,Floor.GRAVEL,Plant.DRY_GRASS);
            assertEquals(0,c.writes);
        }
    }

    @Test void dryTallGrassLosesOnlyItsOwnHead() {
        var c=new Column();
        c.cells[1]=Blocks.TALL_GRASS.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER);
        c.cells[2]=c.cells[1].setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER);
        c.dress(63,Floor.COARSE,Plant.NONE);
        assertTrue(c.cells[1].isAir()&&c.cells[2].isAir());
        c.cells[1]=Blocks.SHORT_GRASS.defaultBlockState();
        c.cells[2]=Blocks.LARGE_FERN.defaultBlockState();
        c.dress(63,Floor.DIRT,Plant.NONE);
        assertTrue(c.cells[1].isAir());
        assertTrue(c.cells[2].is(Blocks.LARGE_FERN));
    }

    @Test void dryCoverChecksTheNewFloor() {
        for(var plant:new Plant[]{Plant.DRY_GRASS,Plant.TALL_DRY_GRASS,Plant.DEAD_BUSH}) {
            for(var floor:new Floor[]{Floor.GRAVEL,Floor.COARSE,Floor.KEEP}) {
                var c=new Column();
                c.dress(63,floor,plant);
                assertTrue(c.cells[0].is(floor==Floor.GRAVEL?Blocks.GRAVEL:floor==Floor.COARSE?Blocks.COARSE_DIRT:Blocks.DIRT));
                assertEquals(c.cells[0].is(BlockTags.SUPPORTS_DRY_VEGETATION),!c.cells[1].isAir());
            }
        }
    }

    @Test void chestAndItsFoundationAreUntouched() {
        var c=new Column();
        c.cells[1]=Blocks.CHEST.defaultBlockState();
        c.dress(64,Floor.COARSE,Plant.DEAD_BUSH);
        assertEquals(0,c.writes);
    }
}
