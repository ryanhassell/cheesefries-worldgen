package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.bird.BirdEggs;
import org.realisticworldgen.fabric.bird.BirdNestBlock;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.bird.BirdEggs.Species.*;
import static org.realisticworldgen.fabric.bird.BirdNestBlock.*;

class CanaryScrapeTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static final class Ground implements BlockGetter {
        final Map<BlockPos,Block> blocks=new HashMap<>();
        int reads;
        @Override public int getMinY() {return 0;}
        @Override public int getHeight() {return 128;}
        @Override public BlockEntity getBlockEntity(BlockPos p) {throw new AssertionError();}
        @Override public FluidState getFluidState(BlockPos p) {throw new AssertionError();}
        @Override public BlockState getBlockState(BlockPos p) {
            reads++;
            return blocks.getOrDefault(p,Blocks.AIR).defaultBlockState();
        }
    }

    @Test void onlyAShelteredDryGapWithHeadroomCanHoldAScrape() {
        var shrub=new BlockPos(-15,64,-2);
        var g=new Ground();
        for(var d:Direction.Plane.HORIZONTAL)g.blocks.put(shrub.relative(d).below(),Blocks.PODZOL);
        g.blocks.put(shrub.north(),Blocks.WATER);
        g.blocks.put(shrub.south(),Blocks.SHORT_GRASS);
        g.blocks.put(shrub.east().above(),Blocks.STONE);
        for(int first=0;first<4;first++)assertEquals(shrub.west(),CanaryScrape.beside(g,shrub,first));
        g.blocks.put(shrub.west().below(),Blocks.OAK_PLANKS);
        assertNull(CanaryScrape.beside(g,shrub,1));
        g.blocks.remove(shrub.west().below());
        assertNull(CanaryScrape.beside(g,shrub,2));
    }

    @Test void chunkEdgeIsRejectedBeforeAnyNeighbourLookup() {
        var g=new Ground();
        for(int n:new int[]{-16,-1,0,15,16,31}) {
            assertNull(CanaryScrape.beside(g,new BlockPos(n,64,9),0));
            assertNull(CanaryScrape.beside(g,new BlockPos(9,64,n),0));
        }
        assertEquals(0,g.reads);
        assertNull(CanaryScrape.beside(g,new BlockPos(7,64,7),0));
        assertEquals(12,g.reads);
    }

    @Test void speciesStaysOffHollowsAndHasAnIndependentClock() {
        assertEquals(Kind.SCRAPE,CANARY.site());
        assertEquals(BirdEggs.Young.ALTRICIAL,CANARY.young());
        assertEquals("canary",CANARY.entity());
        assertTrue(SPECIES.getPossibleValues().contains(CANARY));
        assertFalse(TreeHollowBlock.SPECIES.getPossibleValues().contains(CANARY));
        assertEquals(4,TreeHollowBlock.SPECIES.getPossibleValues().size());
        var nest=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE)
                .add(KIND,EGGS,BUILT,HATCH,SPECIES).create(Block::defaultBlockState,BlockState::new).any();
        var random=RandomSource.create(847);
        var empty=CanaryScrape.clutch(nest,false,random);
        assertEquals(0,empty.getValue(EGGS));
        assertEquals(CANARY,empty.getValue(SPECIES));
        assertEquals(Kind.SCRAPE,empty.getValue(KIND));
        assertEquals(STAGES,empty.getValue(BUILT));
        assertEquals(0,empty.getValue(HATCH));
        for(int i=0;i<50;i++) {
            var clutch=CanaryScrape.clutch(nest,true,random);
            assertTrue(clutch.getValue(EGGS)==1||clutch.getValue(EGGS)==2);
            assertNull(BirdNestBlock.laid(clutch,DUCK));
            assertEquals(CANARY,BirdNestBlock.laid(clutch,CANARY).getValue(SPECIES));
        }
    }

    @Test void worldSeedAndShrubDetermineTheChoiceRegardlessOfChunkOrder() {
        int found=0;
        for(int i=-128;i<128;i++) {
            var at=new BlockPos(i*16+5,63,7);
            var first=CanaryScrape.draw(847,at);
            CanaryScrape.draw(5,at.west());
            var replay=CanaryScrape.draw(847,at);
            if(first==null)assertNull(replay);
            else {
                assertEquals(first.nextLong(),replay.nextLong());
                found++;
            }
        }
        assertTrue(found>0&&found<128);
    }
}
