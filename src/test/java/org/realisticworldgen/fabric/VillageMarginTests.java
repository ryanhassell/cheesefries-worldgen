package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VillageMarginTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static BoundingBox column(int x,int z) {
        return new BoundingBox(x,61,z,x,69,z);
    }

    @Test void gapsCanRecoverButBuildingsAndPathColumnsStayProtected() {
        var house=new BoundingBox(17264,66,10416,17278,71,10430);
        var street=new BoundingBox(17267,65,10431,17278,84,10445);
        var elevated=new BoundingBox(17291,77,10450,17294,80,10454);
        var overlapping=new BoundingBox(17303,59,10469,17310,66,10477);
        var grass=Blocks.GRASS_BLOCK.defaultBlockState();
        var margin=new SubBiomeDecoration.VillageMargin(List.of(house,street,elevated),List.of(overlapping));
        assertTrue(margin.open(column(17280,10463),grass));
        assertTrue(margin.open(column(17307,10478),grass));
        assertFalse(margin.open(column(17264,10416),grass));
        assertFalse(margin.open(column(17278,10445),grass));
        assertFalse(margin.open(column(17292,10451),grass));
        assertFalse(margin.open(column(17303,10477),grass));
    }

    @Test void onlyExposedGrassBetweenStreetAndBuildingsCanTakeTheFlatSkin() {
        // The street spans X17257..17271 and Z10477..10494. Its sandstone is only three blocks wide.
        var box=new BoundingBox(17257,64,10477,17271,83,10494);
        var farm=new BoundingBox(17262,64,10482,17271,70,10488);
        var road=StructurePoolElement.legacy("minecraft:village/desert/streets/straight_02")
                .apply(StructureTemplatePool.Projection.TERRAIN_MATCHING);
        var pieces=SubBiomeDecoration.VillageMargin.street(road)?List.of(farm):List.of(box,farm);
        var margin=new SubBiomeDecoration.VillageMargin(pieces,List.of());
        var grass=Blocks.GRASS_BLOCK.defaultBlockState();
        assertTrue(margin.open(column(17258,10482),grass));
        assertFalse(margin.open(column(17262,10482),grass));
        assertFalse(margin.open(column(17258,10479),Blocks.SMOOTH_SANDSTONE.defaultBlockState()));
        assertFalse(margin.open(column(17258,10479),Blocks.TERRACOTTA.defaultBlockState()));
        assertFalse(margin.open(column(17258,10479),Blocks.DIRT_PATH.defaultBlockState()));
    }

    @Test void otherTemplatesRetainFullProtection() {
        var terrain=StructureTemplatePool.Projection.TERRAIN_MATCHING;
        for(String name:List.of("minecraft:village/desert/houses/desert_farm_2","minecraft:village/desert/streets/custom",
                "other:village/desert/streets/straight_02","minecraft:village/plains/streets/straight_02"))
            assertFalse(SubBiomeDecoration.VillageMargin.street(StructurePoolElement.legacy(name).apply(terrain)));
        String path="minecraft:village/desert/streets/straight_02";
        assertFalse(SubBiomeDecoration.VillageMargin.street(StructurePoolElement.legacy(path)
                .apply(StructureTemplatePool.Projection.RIGID)));
        assertFalse(SubBiomeDecoration.VillageMargin.street(StructurePoolElement.single(path).apply(terrain)));
    }
}
