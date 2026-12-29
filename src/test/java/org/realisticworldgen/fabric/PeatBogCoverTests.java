package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeatBogCoverTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Small 847 blanket bog. The old coarse dirt is at 116 and the planned lawn at 117.
    private boolean clear(Block cover,int y,boolean cotton) {
        return PeatBogBlocks.clear(new PeatBogBlocks.Store() {
            public BlockState get(int x,int height,int z) {
                assertEquals(-6948,x);
                assertEquals(-4413,z);
                assertTrue(height>=116&&height<=119);
                if(height==y) return cover.defaultBlockState();
                return (height<=116?Blocks.COARSE_DIRT:Blocks.AIR).defaultBlockState();
            }
            public void set(int x,int height,int z,BlockState state) {fail("preflight wrote a block");}
        },-6948,-4413,116,116,117,cotton);
    }

    @Test void cottonNeedsRoomForTheMossBeneathIt() {
        for(var plant:List.of(Blocks.POPPY,Blocks.DANDELION)) {
            assertFalse(plant.defaultBlockState().canBeReplaced());
            assertFalse(clear(plant,117,true));
            assertTrue(clear(plant,117,false));
        }
        for(var cover:List.of(Blocks.AIR,Blocks.SNOW,Blocks.SHORT_GRASS))
            assertTrue(clear(cover,117,true));
    }

    @Test void otherHeightsAndExistingBlockEntityVetoStayIntact() {
        assertTrue(clear(Blocks.STONE,116,true));
        assertTrue(clear(Blocks.OAK_LEAVES,119,true));
        for(int y=116;y<=119;y++) for(boolean cotton:List.of(false,true))
            assertFalse(clear(Blocks.CHEST,y,cotton));
    }
}
