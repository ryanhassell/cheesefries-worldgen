package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static net.minecraft.core.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class SnaggedBranchTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Bank implements DecoGround {
        final BlockState[][] cells=new BlockState[16][16];
        boolean protectedRock;
        int reads;
        public int minY() {return -64;}
        public int maxY() {return 319;}
        public boolean inside(int x,int z) {return x>=-16&&x<0&&z>=16&&z<32;}
        public boolean boxed(int x,int y,int z) {return protectedRock;}
        public BlockState get(int x,int y,int z) {
            assertTrue(inside(x,z));
            assertEquals(72,y);
            assertTrue(++reads<=4);
            var state=cells[x+16][z-16];
            return state==null?Blocks.AIR.defaultBlockState():state;
        }
        public void set(int x,int y,int z,BlockState s) {fail("A facing decision cannot write");}
        public int floor(int x,int z) {throw new AssertionError();}
        public int top(int x,int z) {throw new AssertionError();}
        public boolean canopied(int x,int z) {throw new AssertionError();}
        Direction face(int x,int z,Direction rolled) {
            reads=0;
            return BranchDeco.snagFacing(this,x,72,z,rolled,s->s.is(Blocks.STONE));
        }
    }

    @Test void theOccupiedHalfTouchesTheRockForEveryOriginalRoll() {
        // The unrotated two-segment quad spans x=0..8, z=0..16.
        var walls=new Direction[]{WEST,NORTH,EAST,SOUTH};
        var facing=new Direction[]{NORTH,EAST,SOUTH,WEST};
        for(int i=0;i<4;i++) {
            var bank=new Bank();
            bank.cells[7+walls[i].getStepX()][8+walls[i].getStepZ()]=Blocks.STONE.defaultBlockState();
            for(var roll:facing) assertEquals(facing[i],bank.face(-9,24,roll));
        }
    }

    @Test void unresolvedObstaclesAndProtectedRockKeepTheRoll() {
        var bank=new Bank();
        assertEquals(SOUTH,bank.face(-9,24,SOUTH));
        bank.cells[6][8]=Blocks.STONE.defaultBlockState();
        bank.protectedRock=true;
        assertEquals(SOUTH,bank.face(-9,24,SOUTH));
        bank.protectedRock=false;
        for(var obstacle:new Block[]{Blocks.STONE,Blocks.IRON_ORE,Blocks.CHEST,Blocks.OAK_PLANKS}) {
            bank.cells[7][9]=obstacle.defaultBlockState();
            assertEquals(SOUTH,bank.face(-9,24,SOUTH));
        }
        bank.cells[7][9]=Blocks.SHORT_GRASS.defaultBlockState();
        assertEquals(NORTH,bank.face(-9,24,SOUTH));
    }

    @Test void allFourChunkEdgesKeepTheRollWithoutLookingAcross() {
        for(var d:DecoDecoration.HORIZONTAL) {
            int x=d==WEST?-16:d==EAST?-1:-8,z=d==NORTH?16:d==SOUTH?31:24;
            var bank=new Bank();
            bank.cells[x+16-d.getStepX()][z-16-d.getStepZ()]=Blocks.STONE.defaultBlockState();
            assertEquals(d,bank.face(x,z,d));
        }
    }
}
