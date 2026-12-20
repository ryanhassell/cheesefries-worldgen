package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WetShaftWallTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void protectedWaterCanFeedTheOpeningFromAnySideOrAbove() {
        var wall=new BlockPos(-8,-23,8);
        for(var direction:Direction.values()) {
            var source=wall.relative(direction);
            var wet=Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
            assertEquals(direction!=Direction.DOWN,SolverBlocks.holdsBackWater(
                    (x,y,z)->source.equals(new BlockPos(x,y,z))?wet:Blocks.STONE.defaultBlockState(),
                    -8,-23,8,-16,0,-21),direction.toString());
        }
    }

    @Test void aDryChestAndOrdinaryWaterDoNotBlockShaftCleanup() {
        for(var block:java.util.List.of(Blocks.CHEST,Blocks.WATER,Blocks.STONE,Blocks.AIR)) {
            assertFalse(SolverBlocks.holdsBackWater((x,y,z)->block.defaultBlockState(),-8,-23,8,-16,0,-21));
        }
    }

    @Test void cornerAtHeightLimitOnlyReadsTwoAvailableNeighbors() {
        var reads=new java.util.HashSet<BlockPos>();
        assertFalse(SolverBlocks.holdsBackWater((x,y,z)->{
            assertTrue(reads.add(new BlockPos(x,y,z)));
            return Blocks.STONE.defaultBlockState();
        },-1,-21,0,-16,0,-21));
        assertEquals(java.util.Set.of(new BlockPos(-2,-21,0),new BlockPos(-1,-21,1)),reads);
    }
}
