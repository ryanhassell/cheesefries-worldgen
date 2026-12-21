package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Type;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.CopperSeeps.Mark.*;

class CopperSeepsTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void wallAndOpenFaceMustFitTheSameChunk() {
        for(int i=0;i<256;i++) for(var dir:Direction.Plane.HORIZONTAL) {
            var pos=new BlockPos(-32+(i&15),68,-16+(i>>4));
            var outside=pos.relative(dir,2);
            assertEquals((outside.getX()>>4)==-2&&(outside.getZ()>>4)==-1,
                    CopperSeeps.inside(i,dir.getStepX(),dir.getStepZ()));
        }
    }

    @Test void brushFollowsOnlyVisibleContinuousColourOnTheClickedFace() {
        var head=new BlockPos(-10,73,-10);
        var colour=Blocks.RED_SANDSTONE.defaultBlockState();
        var other=Blocks.SANDSTONE.defaultBlockState();
        for(var dir:Direction.Plane.HORIZONTAL) {
            var air=head.relative(dir);
            CopperSeeps.Face face=(x,y,z)->{
                if(x==air.getX()&&z==air.getZ()) return Blocks.AIR.defaultBlockState();
                assertEquals(head.getX(),x,"behind wall");assertEquals(head.getZ(),z,"behind wall");
                return y==73||y==72?colour:y==74?other:Blocks.STONE.defaultBlockState();
            };
            assertEquals(HEAD,CopperSeeps.read(colour,head,dir,face));
            assertEquals(TRAIL,CopperSeeps.read(colour,head.below(),dir,face));
            assertEquals(SINGLE,CopperSeeps.read(other,head.above(),dir,face));
            assertEquals(SINGLE,CopperSeeps.read(colour,head,dir,(x,y,z)->y==72?Blocks.STONE.defaultBlockState():face.get(x,y,z)));
            assertEquals(SINGLE,CopperSeeps.read(colour,head.below(),dir,
                    (x,y,z)->new BlockPos(x,y,z).equals(air)?other:face.get(x,y,z)));
        }
        CopperSeeps.Face forbidden=(x,y,z)->{throw new AssertionError("unnecessary read");};
        assertEquals(SINGLE,CopperSeeps.read(colour,head,Direction.UP,forbidden));
        assertEquals(SINGLE,CopperSeeps.read(colour,new BlockPos(-1,73,0),Direction.EAST,forbidden));
    }

    @Test void aCoveredEdgeIsNeverReadOrLoggedAsAHead() {
        var pos=new BlockPos(7,77,8);
        var colour=Blocks.SANDSTONE.defaultBlockState();
        for(int cover:new int[]{76,78}) {
            assertEquals(SINGLE,CopperSeeps.read(colour,pos,Direction.EAST,(x,y,z)->{
                if(x==8) return (y==cover?Blocks.STONE:Blocks.AIR).defaultBlockState();
                assertEquals(7,x);
                assertNotEquals(cover,y,"looked behind the obstruction");
                return y==76?colour:Blocks.STONE.defaultBlockState();
            }));
        }
    }

    @Test void noTerrainReadsWithoutShallowWinningCopper() {
        var copper=new Deposit(Type.REDBED_COPPER,7,0,0,64,48,37,2,.2,.01,.02,0,0,true,false,null);
        var s=new SurfaceProspecting();
        for(int depth:new int[]{0,25,80}) s.record(0,depth,Ore.COPPER,copper,0,0);
        s.seeps(0,0,0,null,null,null,null,null);
        s.record(0,24,Ore.COPPER,copper,0,0);
        var gold=new Deposit(Type.GOLD_LODE,8,0,0,64,48,37,2,.2,.01,.02,0,0,true,false,null);
        s.record(0,2,Ore.GOLD,gold,0,0);
        s.seeps(0,0,0,null,null,null,null,null);
    }

    @Test void stainOnlyAddsACompatibleSecondObservation() {
        var pos=new BlockPos(5,75,2);
        for(var kind:Clue.values()) {
            var carrier=new ItemStack(Items.COMPASS);
            assertFalse(CopperSeeps.log(carrier,pos));
            FieldSurvey.record(carrier,new Sample(kind,-75,2));
            var original=carrier.copy();
            boolean eligible=kind==Clue.FLOWER||kind==Clue.COPPER;
            assertEquals(eligible,CopperSeeps.log(carrier,pos));
            if(eligible) {
                var notes=FieldSurvey.read(carrier);
                assertEquals(Ore.COPPER,notes.target());
                assertEquals(kind,notes.first().clue());
                assertEquals(new Sample(Clue.STAIN,pos),notes.second());
            } else assertTrue(ItemStack.matches(original,carrier));
            var saved=carrier.copy();
            assertFalse(CopperSeeps.log(carrier,pos.south()));
            assertTrue(ItemStack.matches(saved,carrier));
        }
        for(int x:new int[]{5,-76}) {
            var carrier=new ItemStack(Items.COMPASS);
            FieldSurvey.record(carrier,new Sample(Clue.FLOWER,x,2));
            assertFalse(CopperSeeps.log(carrier,pos));
        }
    }

    @Test void lensAndCopperPageTeachTheBrush() throws IOException {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:new String[]{"single","head","trail","logged"}) assertTrue(lang.has(CopperSeeps.KEY+key));
        for(String colour:new String[]{"blue","green"})
            assertTrue(lang.get("message.realistic_worldgen.hand_lens."+colour).getAsString().contains("Brush"));
        var text=lang.get("advancements.realistic_worldgen.prospecting.copper.description").getAsString();
        assertTrue(text.contains("offhand")&&text.contains("Brush"));
    }
}
