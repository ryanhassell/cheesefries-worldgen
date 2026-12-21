package org.realisticworldgen.fabric;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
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
import org.realisticworldgen.fabric.SubBiomeDecoration.VillageMargin;
import org.realisticworldgen.fabric.SubBiomeDecoration.VillageMargin.Yard;
import static org.junit.jupiter.api.Assertions.*;

class VillageYardTests {
    static final String ROOT="village/desert/houses/";
    static final String COURT="desert_small_house_7";
    static final String DOOR="desert_small_house_1";
    static final String SMITH="desert_armorer_1";
    static final BlockPos ORIGIN=new BlockPos(17274,64,10469);

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static CompoundTag load(String name) throws IOException {
        try(var in=VillageYardTests.class.getResourceAsStream("/data/minecraft/structure/"+ROOT+name+".nbt")) {
            assertNotNull(in);
            return NbtIo.readCompressed(in,NbtAccounter.unlimitedHeap());
        }
    }

    static Yard yard(String name) {
        return Yard.of(StructurePoolElement.legacy("minecraft:"+ROOT+name).apply(StructureTemplatePool.Projection.RIGID));
    }

    @Test void everyColumnMatchesTheActualTemplateInAllRotations() throws IOException {
        for(String name:List.of(COURT,DOOR,SMITH)) {
            var data=load(name);
            var template=StructureTemplate.load(BuiltInRegistries.BLOCK,data.copy());
            var size=template.getSize();
            var solid=new boolean[size.getX()][size.getZ()];
            var palette=data.getListOrEmpty("palette");
            for(var entry:data.getListOrEmpty("blocks")) {
                var b=(CompoundTag)entry;
                var pos=b.getListOrEmpty("pos");
                if(!palette.getCompoundOrEmpty(b.getIntOr("state",-1)).getStringOr("id","").equals("minecraft:air"))
                    solid[pos.getIntOr(0,-1)][pos.getIntOr(2,-1)]=true;
            }
            for(var rotation:Rotation.values()) {
                var pieces=new ArrayList<BoundingBox>();
                var box=BoundingBox.fromCorners(ORIGIN,ORIGIN.offset(new BlockPos(size.getX()-1,size.getY()-1,size.getZ()-1).rotate(rotation)));
                assertTrue(yard(name).protect(pieces,template,ORIGIN,rotation,box));
                var margin=new VillageMargin(pieces,List.of());
                var overlap=new VillageMargin(pieces,List.of(box));
                int openings=0;
                for(int x=0;x<size.getX();x++) for(int z=0;z<size.getZ();z++) {
                    var base=ORIGIN.offset(new BlockPos(x,0,z).rotate(rotation));
                    var column=BoundingBox.fromCorners(base.below(3),base.above(5));
                    var grass=Blocks.GRASS_BLOCK.defaultBlockState();
                    assertEquals(!solid[x][z],margin.open(column,grass),base::toString);
                    assertFalse(overlap.open(column,grass));
                    assertFalse(margin.open(column,Blocks.PACKED_MUD.defaultBlockState()));
                    assertFalse(margin.open(column,Blocks.SMOOTH_SANDSTONE.defaultBlockState()));
                    if(margin.open(column,grass)) openings++;
                }
                assertEquals(name.equals(COURT)?8:4,openings);
            }
        }
    }

    @Test void sameCountOverhangRejectsTheWholeException() throws IOException {
        var data=load(COURT);
        int sand=-1;
        var palette=data.getListOrEmpty("palette");
        for(int i=0;i<palette.size();i++)
            if(palette.getCompoundOrEmpty(i).getStringOr("id","").equals("minecraft:sand")) sand=i;
        assertTrue(sand>=0);
        boolean changed=false;
        for(var entry:data.getListOrEmpty("blocks")) {
            var b=(CompoundTag)entry;
            var p=b.getListOrEmpty("pos");
            if(p.getIntOr(0,-1)==1&&p.getIntOr(1,-1)==4&&p.getIntOr(2,-1)==3) {
                b.putInt("state",sand);
                changed=true;
            }
        }
        assertTrue(changed);
        var box=new BoundingBox(17267,64,10463,17274,68,10469);
        var pieces=new ArrayList<BoundingBox>();
        assertFalse(yard(COURT).protect(pieces,StructureTemplate.load(BuiltInRegistries.BLOCK,data),ORIGIN,Rotation.CLOCKWISE_180,box));
        assertTrue(pieces.isEmpty());
        assertNull(yard("desert_farm_2"));
        assertNull(yard("desert_small_house_2"));
        assertNull(Yard.of(StructurePoolElement.legacy("other:"+ROOT+COURT).apply(StructureTemplatePool.Projection.RIGID)));
        assertNull(Yard.of(StructurePoolElement.single("minecraft:"+ROOT+COURT).apply(StructureTemplatePool.Projection.RIGID)));
        assertNull(Yard.of(StructurePoolElement.legacy("minecraft:"+ROOT+COURT).apply(StructureTemplatePool.Projection.TERRAIN_MATCHING)));
    }
}
