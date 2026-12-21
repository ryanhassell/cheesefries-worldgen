package org.realisticworldgen.fabric;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VillageFarmMarginTests {
    private static final String FARM="village/desert/houses/desert_farm_2";
    private static final BlockPos ORIGIN=new BlockPos(17271,64,10482);
    private static final BoundingBox SAVED=new BoundingBox(17262,64,10482,17271,70,10488);
    private static CompoundTag raw;

    @BeforeAll static void setup() throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try(var in=VillageFarmMarginTests.class.getResourceAsStream("/data/minecraft/structure/"+FARM+".nbt")) {
            assertNotNull(in);
            raw=NbtIo.readCompressed(in,NbtAccounter.unlimitedHeap());
        }
    }

    @Test void onlyKnownRigidLegacyFarmQualifies() {
        var rigid=StructureTemplatePool.Projection.RIGID;
        var farm=StructurePoolElement.legacy("minecraft:"+FARM);
        assertTrue(SubBiomeDecoration.VillageMargin.farm(farm.apply(rigid)));
        assertFalse(SubBiomeDecoration.VillageMargin.farm(farm.apply(StructureTemplatePool.Projection.TERRAIN_MATCHING)));
        assertFalse(SubBiomeDecoration.VillageMargin.farm(StructurePoolElement.single("minecraft:"+FARM).apply(rigid)));
        assertFalse(SubBiomeDecoration.VillageMargin.farm(StructurePoolElement.legacy("other:"+FARM).apply(rigid)));
        assertFalse(SubBiomeDecoration.VillageMargin.farm(StructurePoolElement.legacy("minecraft:"+FARM+"0").apply(rigid)));
    }

    @Test void onlyUnoccupiedGrassOpensAtAllRotations() {
        var farm=StructureTemplate.load(BuiltInRegistries.BLOCK,raw.copy());
        var occupied=new boolean[7][10];
        for(var entry:raw.getListOrEmpty("blocks")) {
            var p=((CompoundTag)entry).getListOrEmpty("pos");
            occupied[p.getIntOr(0,-1)][p.getIntOr(2,-1)]=true;
        }
        for(var rotation:Rotation.values()) {
            var box=BoundingBox.fromCorners(ORIGIN,ORIGIN.offset(new BlockPos(6,6,9).rotate(rotation)));
            if(rotation==Rotation.CLOCKWISE_90) assertEquals(SAVED,box);
            var pieces=new ArrayList<BoundingBox>();
            assertTrue(SubBiomeDecoration.VillageMargin.protectFarm(pieces,farm,ORIGIN,rotation,box));
            var margin=new SubBiomeDecoration.VillageMargin(pieces,List.of());
            var overlap=new SubBiomeDecoration.VillageMargin(pieces,List.of(box));
            int open=0;
            for(int x=0;x<7;x++) for(int z=0;z<10;z++) {
                var base=ORIGIN.offset(new BlockPos(x,0,z).rotate(rotation));
                var col=BoundingBox.fromCorners(base.below(3),base.above(5));
                var grass=Blocks.GRASS_BLOCK.defaultBlockState();
                assertEquals(!occupied[x][z],margin.open(col,grass),base::toString);
                if(margin.open(col,grass)) open++;
                assertFalse(overlap.open(col,grass));
                assertFalse(margin.open(col,Blocks.FARMLAND.defaultBlockState()));
                assertFalse(margin.open(col,Blocks.SMOOTH_SANDSTONE.defaultBlockState()));
            }
            assertEquals(12,open);
        }
    }

    @Test void customBlockOverCornerOrMismatchedBoxKeepsFullProtection() {
        var pieces=new ArrayList<BoundingBox>();
        var custom=raw.copy();
        var pos=custom.getListOrEmpty("blocks").getCompoundOrEmpty(0).getListOrEmpty("pos");
        pos.set(0,IntTag.valueOf(0));
        pos.set(1,IntTag.valueOf(5));
        pos.set(2,IntTag.valueOf(9));
        assertFalse(SubBiomeDecoration.VillageMargin.protectFarm(pieces,StructureTemplate.load(BuiltInRegistries.BLOCK,custom),
                ORIGIN,Rotation.CLOCKWISE_90,SAVED));
        assertFalse(SubBiomeDecoration.VillageMargin.protectFarm(pieces,StructureTemplate.load(BuiltInRegistries.BLOCK,raw.copy()),
                ORIGIN,Rotation.NONE,SAVED));
        assertTrue(pieces.isEmpty());
    }
}
