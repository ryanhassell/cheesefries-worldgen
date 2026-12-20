package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.WhaleFallBlocks.Placement;

import static org.junit.jupiter.api.Assertions.*;

class WhaleFallProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static void occupied(BlockState state) {
        assertTrue(state.getFluidState().isSource(),state::toString);
        assertFalse(Placement.body(state,1),state::toString);
        assertFalse(Placement.body(state,2),state::toString);
        assertFalse(Placement.worms(state),state::toString);
    }

    @Test void waterloggedBuildsAreOccupiedAtBothHeights() {
        for(var block:List.of(Blocks.CHEST,Blocks.CONDUIT,Blocks.OAK_SLAB,Blocks.OAK_TRAPDOOR,
                Blocks.POWERED_RAIL,Blocks.OAK_SIGN,Blocks.BARRIER)) {
            occupied(block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true));
        }
    }

    @Test void replaceableSourceWaterCanStillBeOccupied() {
        var light=Blocks.LIGHT.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        var column=Blocks.BUBBLE_COLUMN.defaultBlockState();
        assertTrue(light.canBeReplaced());
        assertTrue(column.canBeReplaced());
        occupied(light);
        occupied(column);
    }

    @Test void bodyNeedsWaterAtTheBaseAndWormsNeedStillWater() {
        var water=Blocks.WATER.defaultBlockState();
        var flowing=water.setValue(LiquidBlock.LEVEL,1);
        var air=Blocks.AIR.defaultBlockState();
        assertTrue(Placement.body(water,1));
        assertTrue(Placement.body(water,2));
        assertTrue(Placement.body(flowing,1));
        assertFalse(Placement.body(air,1));
        assertTrue(Placement.body(air,2));
        assertTrue(Placement.worms(water));
        assertFalse(Placement.worms(flowing));
        assertFalse(Placement.worms(air));
    }
}
