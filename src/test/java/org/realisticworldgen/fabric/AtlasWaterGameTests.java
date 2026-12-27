package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;

public final class AtlasWaterGameTests {
    @GameTest public void deepDriftsKeepFrozenChannels(GameTestHelper test) {
        var level=test.getLevel();
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.ICE,Blocks.BRITTLE_ICE}) {
            var ice=test.absolutePos(new BlockPos(block==Blocks.ICE?2:4,2,3));
            var chunk=level.getChunkAt(ice);
            level.setBlockAndUpdate(ice.below(),Blocks.WATER.defaultBlockState());
            level.setBlockAndUpdate(ice,block.defaultBlockState());
            for(int layers:new int[]{8,9,16,17,24}) {
                var stack=PowderSnowStormPolicy.segments(layers,1);
                for(int i=0;i<stack.size();i++) {
                    var pos=ice.above(i+1);
                    var cover=WorldgenContent.POWDER_SNOW_LAYER.defaultBlockState()
                            .setValue(PowderSnowLayerBlock.LAYERS,stack.get(i));
                    test.assertTrue(cover.canSurvive(level,pos),"Unsupported drift at "+pos);
                    level.setBlockAndUpdate(pos,cover);
                    test.assertTrue(chunk.getBlockState(pos)==cover,"Missing drift at "+pos);
                }
                var surface=ice.above(stack.size());
                var top=chunk.getBlockState(surface);
                test.assertTrue(AtlasWater.isFrozen(chunk,surface,top),"Lost frozen water at "+layers+" layers");
                test.assertTrue(AtlasWater.isFrozenAbove(chunk,surface,top,ice.getY()-1),"Lost inland channel");
                test.assertTrue(!AtlasWater.isFrozenAbove(chunk,surface,top,ice.getY()),"Sea ice became inland water");
            }
            level.setBlockAndUpdate(ice.below(),Blocks.STONE.defaultBlockState());
            var top=ice.above(3);
            test.assertTrue(!AtlasWater.isFrozen(chunk,top,chunk.getBlockState(top)),"Dry shelf became a channel");
        }
        test.succeed();
    }
}
