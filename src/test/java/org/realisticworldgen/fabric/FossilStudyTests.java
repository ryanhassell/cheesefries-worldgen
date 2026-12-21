package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology.Province;
import org.realisticworldgen.planet.Lithology.Unit;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FossilStudy.*;

class FossilStudyTests {
    @BeforeAll static void setup() {
        ProspectorTests.setup();
        for(var item:List.of(Items.BRUSH,Items.BONE,Items.IRON_PICKAXE)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(net.minecraft.core.component.DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void explicitBrushModeOnlyForBoneAndCalcite() {
        var brush=new ItemStack(Items.BRUSH);
        for(var rock:List.of(Blocks.BONE_BLOCK,Blocks.CALCITE)) {
            assertTrue(equipped(brush,rock.defaultBlockState()));
            for(var other:List.of(ItemStack.EMPTY,new ItemStack(Items.BONE),new ItemStack(Items.IRON_PICKAXE)))
                assertFalse(equipped(other,rock.defaultBlockState()));
        }
        for(var other:List.of(Blocks.COAL_ORE,Blocks.DEEPSLATE_COAL_ORE,Blocks.GRAVEL,Blocks.QUARTZ_BLOCK))
            assertFalse(equipped(brush,other.defaultBlockState()));
    }

    @Test void exactAnatomyAcrossNegativeAndShiftedGrids() {
        var d=Deposit.fossil(Type.FOSSIL_SAUROPOD,55,-19.75,-5.5,92.25,0);
        var bed=d.bed();
        var other=d.shifted(128,-256);
        int bones=0,replaced=0;
        for(int i=0;i<bed.nx;i++) for(int j=0;j<bed.ny;j++) for(int k=0;k<bed.nz;k++) {
            if(!bed.bone(i,j,k)) continue;
            int x=-20+i-bed.nx/2,y=92+j-bed.ny/2,z=-6+k-bed.nz/2;
            var p=new BlockPos(x,y,z);
            var part=d.part(x,y,z);
            if(part==Part.ORE) {
                assertNull(read(d,Province.SANDSTONE,Unit.SANDSTONE,p,Blocks.BONE_BLOCK.defaultBlockState()));
                replaced++;continue;
            }
            assertEquals(Part.GANGUE,part);
            var state=DepositBlocks.fossilBlock(d,part,Blocks.SANDSTONE.defaultBlockState(),x,y,z);
            var hit=read(d,Province.SANDSTONE,Unit.SANDSTONE,p,state);
            assertNotNull(hit);
            assertEquals("titanosaur",hit.animal());
            assertEquals(bed.body.part(i,j,k).name().toLowerCase(java.util.Locale.ROOT),hit.part());
            assertEquals(hit,read(other,Province.SANDSTONE,Unit.SANDSTONE,p.offset(128,0,-256),state));
            assertNull(read(d,Province.SANDSTONE,Unit.SANDSTONE,p,state.cycle(RotatedPillarBlock.AXIS)));
            assertNull(read(d,Province.SANDSTONE,Unit.SANDSTONE,p,Blocks.CALCITE.defaultBlockState()));
            assertNull(read(d,Province.SANDSTONE,Unit.LIMESTONE,p,state));
            assertNull(read(d,Province.CRATON,Unit.SANDSTONE,p,state));
            bones++;
        }
        assertTrue(bones>0&&replaced>0);
    }

    @Test void aShellBedCannotCompleteSkeletonCriteria() {
        var d=Deposit.fossil(Type.AMMONITE_PAVEMENT,15,3,-4,42,1);
        int rings=0,fragments=0;
        for(int x=d.minX;x<=d.maxX;x++) for(int z=d.minZ;z<=d.maxZ;z++) {
            var part=d.part(x,42,z);
            if(part==Part.NONE) continue;
            var state=DepositBlocks.fossilBlock(d,part,Blocks.CALCITE.defaultBlockState(),x,42,z);
            var p=new BlockPos(x,42,z);
            var hit=read(d,Province.CARBONATE,Unit.LIMESTONE,p,state);
            assertEquals(Group.SHELL,hit.group());
            if(part==Part.CAP) {assertEquals("ring",hit.part());rings++;}
            else {assertEquals("fragment",hit.part());fragments++;}
            assertNull(read(d,Province.CARBONATE,Unit.LIMESTONE,p.above(),state));
        }
        assertTrue(rings>0&&fragments>0);
    }

    @Test void oneQuietJournalPageWithAllFourGroupsAndNoFarmableReward() throws Exception {
        var root=Path.of("src/main/resources");
        var entry=JsonParser.parseString(Files.readString(root.resolve(
                "data/realistic_worldgen/advancement/prospecting/fossil_study.json"))).getAsJsonObject();
        assertEquals("realistic_worldgen:prospecting/lens",entry.get("parent").getAsString());
        assertEquals("minecraft:brush",entry.getAsJsonObject("display").getAsJsonObject("icon").get("id").getAsString());
        assertFalse(entry.has("rewards"));
        assertFalse(entry.getAsJsonObject("display").get("show_toast").getAsBoolean());
        assertFalse(entry.getAsJsonObject("display").get("announce_to_chat").getAsBoolean());
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertEquals(4,entry.getAsJsonArray("requirements").size());
        for(var g:GROUPS) {
            assertEquals("minecraft:impossible",entry.getAsJsonObject("criteria").getAsJsonObject(g.id()).get("trigger").getAsString());
            assertTrue(lang.has(KEY+"seek."+g.id()));
        }
    }
}
