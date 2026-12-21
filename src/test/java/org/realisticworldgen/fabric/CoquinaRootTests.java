package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Beachrock;

import static org.junit.jupiter.api.Assertions.*;

class CoquinaRootTests {
    private static final long SEED=-8017371772679740918L;
    private static final int X=17328, Y=63, Z=10403;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Warm carbonate ledge on the desert seed. Use vanilla calcite for the rock in the block store. */
    private static final class Shore implements DryColdDecoration.World, DryColdDecoration.Kinds {
        final BlockState[] column;
        int writes;
        Shore(Block below,Block cover) {
            column=new BlockState[]{below.defaultBlockState(),Blocks.SAND.defaultBlockState(),cover.defaultBlockState()};
        }
        public BlockState get(int x,int y,int z) {
            assertEquals(X,x);
            assertEquals(Z,z);
            return column[y-Y+1];
        }
        public void set(int x,int y,int z,BlockState state) {
            assertEquals(X,x);
            assertEquals(Z,z);
            assertTrue(y==Y||y==Y-1);
            column[y-Y+1]=state;
            writes++;
        }
        public int top(int x,int z) {throw new AssertionError();}
        public int floor(int x,int z) {return Y;}
        public boolean staysOpen(int x,int y,int z) {throw new AssertionError();}
        public void scheduleBrinicle(int x,int y,int z,int delay) {throw new AssertionError();}
        public DryColdDecoration.Kinds kinds() {return this;}
        public boolean sand(BlockState state) {return state.is(Blocks.SAND);}
        public boolean rock(BlockState state) {throw new AssertionError();}
        public boolean snowGround(BlockState state) {throw new AssertionError();}
    }

    @Test void plantedSandKeepsItsRootsAndLowerBand() {
        assertTrue(Beachrock.ledge(SEED,X,Z,.45,0,1));
        for(Block plant:new Block[]{Blocks.SUGAR_CANE,Blocks.CACTUS,Blocks.DEAD_BUSH,Blocks.SHORT_DRY_GRASS,Blocks.TALL_DRY_GRASS}) {
            for(Block below:new Block[]{Blocks.SANDSTONE,Blocks.SAND,Blocks.STONE,Blocks.WATER,Blocks.CHEST}) {
                var shore=new Shore(below,plant);
                boolean eligible=below==Blocks.SANDSTONE||below==Blocks.SAND;
                int laid=DryColdDecoration.cementShore(shore,shore,X,Y,Z,Blocks.CALCITE.defaultBlockState());
                assertEquals(eligible?1:0,laid);
                assertEquals(laid,shore.writes);
                assertTrue(shore.get(X,Y+1,Z).is(plant));
                assertTrue(shore.get(X,Y,Z).is(Blocks.SAND));
                assertTrue(shore.get(X,Y-1,Z).is(eligible?Blocks.CALCITE:below));
            }
        }
    }

    @Test void bambooKeepsItsShoreSubstrateAboveCementedSandstone() {
        // Vanilla bamboo_light places stalks directly. Shoots use the same support tag.
        for(Block plant:new Block[]{Blocks.BAMBOO,Blocks.BAMBOO_SAPLING}) {
            for(Block soil:new Block[]{Blocks.SAND,Blocks.RED_SAND,Blocks.MUD}) {
                var shore=new Shore(Blocks.SANDSTONE,plant);
                shore.column[1]=soil.defaultBlockState();
                assertEquals(1,DryColdDecoration.cementShore(shore,shore,X,Y,Z,Blocks.CALCITE.defaultBlockState()));
                assertEquals(1,shore.writes);
                assertTrue(shore.get(X,Y+1,Z).is(plant));
                assertTrue(shore.get(X,Y,Z).is(soil));
                assertTrue(shore.get(X,Y-1,Z).is(Blocks.CALCITE));
            }
        }
    }

    @Test void bareAndSubmergedLedgesStillCementBothLayers() {
        for(Block cover:new Block[]{Blocks.AIR,Blocks.WATER,Blocks.SEAGRASS}) {
            var shore=new Shore(Blocks.SANDSTONE,cover);
            assertEquals(2,DryColdDecoration.cementShore(shore,shore,X,Y,Z,Blocks.CALCITE.defaultBlockState()));
            assertEquals(2,shore.writes);
            assertTrue(shore.get(X,Y+1,Z).is(cover));
            assertTrue(shore.get(X,Y,Z).is(Blocks.CALCITE));
            assertTrue(shore.get(X,Y-1,Z).is(Blocks.CALCITE));
        }
    }
}
