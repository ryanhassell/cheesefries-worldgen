package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.HashMap;
import java.util.List;

public final class WinterSurfaceGameTests {
    @GameTest public void localIceWarningThroughWeatherSnow(GameTestHelper test) {
        var p=new BlockPos(-5250,79,-3942);
        var column=new HashMap<BlockPos,BlockState>();
        var powder=WorldgenContent.POWDER_SNOW_LAYER.defaultBlockState();
        var full=powder.setValue(PowderSnowLayerBlock.LAYERS,8);
        for(var stage:List.of(WinterIce.Stage.FREEZING,WinterIce.Stage.THAWING)) {
            var owned=List.of(new WinterIce(WinterIce.column(p),p.getY(),stage,42));
            column.clear();
            column.put(p,Blocks.BRITTLE_ICE.defaultBlockState());
            var warning=SeasonalIceService.surfaceReport(owned,p,true,column::get);
            test.assertTrue(warning!=null&&warning.contains("crack underfoot"),"Missing direct warning");
            column.put(p.above(),WorldgenContent.SURFACE_SNOW.defaultBlockState());
            test.assertTrue(warning.equals(SeasonalIceService.surfaceReport(owned,p.above(),true,column::get)),
                    "Weather snow hid the local ice");
            for(int n:new int[]{1,8,9,17,24}) {
                var parts=PowderSnowStormPolicy.segments(n,1);
                for(int i=0;i<parts.size();i++)
                    column.put(p.above(i+1),powder.setValue(PowderSnowLayerBlock.LAYERS,parts.get(i)));
                var top=p.above(parts.size());
                test.assertTrue(warning.equals(SeasonalIceService.surfaceReport(owned,top,true,column::get)),
                        "Missing warning under "+n+" layers");
                test.assertTrue(SeasonalIceService.surfaceReport(List.of(),top,true,column::get)==null,
                        "Unowned brittle ice");
            }
            column.put(p.above(4),Blocks.AIR.defaultBlockState());
            test.assertTrue(warning.equals(SeasonalIceService.surfaceReport(owned,p.above(4),true,column::get)),
                    "Standing on a full drift");
            column.put(p.above(4),full);
            test.assertTrue(SeasonalIceService.surfaceReport(owned,p.above(4),true,column::get)==null,"Too deep");
            for(var barrier:List.of(Blocks.STONE.defaultBlockState(),Blocks.AIR.defaultBlockState(),powder)) {
                column.put(p.above(2),barrier);
                test.assertTrue(SeasonalIceService.surfaceReport(owned,p.above(3),true,column::get)==null,
                        "Looked through "+barrier);
            }
            column.put(p.above(2),full);
            for(var stale:List.of(Blocks.ICE,Blocks.WATER)) {
                column.put(p,stale.defaultBlockState());
                test.assertTrue(SeasonalIceService.surfaceReport(owned,p.above(3),true,column::get)==null,
                        "Stale ownership or covered water");
            }
        }
        test.succeed();
    }

    @GameTest public void brokenTallGrassThawsWithoutReplacingTheTop(GameTestHelper test) {
        var level=test.getLevel();
        var soil=test.absolutePos(new BlockPos(3,2,3));
        var lower=soil.above();
        var upper=lower.above();
        var plant=SnowloggedVegetationBlock.Original.TALL_GRASS;
        var markers=new SurfaceSnowMarkerSavedData();
        var storm=new SurfaceStormSnowSavedData();
        int flags=Block.UPDATE_ALL;
        for(var kind:SnowloggedVegetationBlock.Kind.values()) {
            boolean ordinary=kind==SnowloggedVegetationBlock.Kind.SNOW;
            int depth=ordinary?7:16;
            level.setBlockAndUpdate(soil,Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(lower,plant.vanillaLower());
            level.setBlockAndUpdate(upper,plant.vanillaUpper());
            test.assertTrue(SnowloggedVegetationBlock.placeOrSet(level,lower,kind,depth,flags),"Missing tall cover");
            var edit=ordinary?Blocks.AIR.defaultBlockState():Blocks.STONE.defaultBlockState();
            level.setBlockAndUpdate(upper,edit);
            test.assertTrue(level.getBlockState(soil).getValue(BlockStateProperties.SNOWY)
                    &&SnowloggedVegetationBlock.layers(level.getBlockState(lower))==depth,"Lost the lower half");
            if(ordinary) {
                test.assertTrue(!SnowloggedVegetationBlock.placeOrSet(level,lower,8,flags),"Grew a broken pair");
                test.assertTrue(!SnowloggedVegetationBlock.placeOrSet(level,lower,6,flags),"Projection adopted a broken pair");
                for(int n=depth;n>0;n--) {
                    var state=level.getBlockState(lower);
                    int target=SurfaceWeatherThawService.unmarkedPlantTarget(SnowloggedVegetationBlock.kind(state),
                            SnowloggedVegetationBlock.layers(state),lower.asLong(),markers,storm,847,13,0);
                    test.assertTrue(target==n-1&&SnowloggedVegetationBlock.meltUnmarkedLayer(level,lower,target)
                            &&SnowloggedVegetationBlock.layers(level.getBlockState(lower))==target,
                            "Stuck or skipped melt at "+n);
                    if(target>0) test.assertTrue(level.getBlockState(soil).getValue(BlockStateProperties.SNOWY),"Uncovered turf too early");
                }
            } else {
                test.assertTrue(SnowloggedVegetationBlock.restore(level,lower,flags),"Failed to clear remaining powder");
            }
            test.assertTrue(level.getBlockState(lower).isAir()&&level.getBlockState(upper)==edit,"Recreated edited plant");
            test.assertTrue(level.getBlockState(soil)==Blocks.GRASS_BLOCK.defaultBlockState(),"Snowy turf after "+kind);
        }
        test.succeed();
    }
}
