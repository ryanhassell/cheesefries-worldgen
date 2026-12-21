package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.*;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.Speleothems;
import org.realisticworldgen.planet.Speleothems.Family;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;

class CaveSurveyTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    private static Sample at(Clue c,int x,int y,int z) {return new Sample(c,new BlockPos(x,y,z));}

    @Test void theTwoMineralSignsRequireAFeedInTheCaveModel() {
        var rock=new Lithology.Profile(new Lithology.Unit[]{Lithology.Unit.GRANITE},12,72);
        for(var type:List.of(Type.SKARN_IRON,Type.SKARN_COPPER)) {
            var body=new Deposit(type,19,-104,-104,72,25,32,5,.5,1,0,0,.4,false,false,null);
            var family=Speleothems.at(rock,List.of(body),-104,-104,72,82);
            assertEquals(type==Type.SKARN_IRON?Family.LIMONITE:Family.MALACHITE,family);
            assertEquals(type.ore,(family==Family.LIMONITE?LIMONITE:MALACHITE).ore);
            assertNull(Speleothems.at(rock,List.of(),-104,-104,72,82));
            assertNull(Speleothems.at(rock,List.of(body),-104,-104,40,50));
        }
    }

    @Test void aSingleFormationCannotSupplyBothObservations() {
        for(var c:List.of(LIMONITE,MALACHITE)) {
            var a=at(c,-11,-40,16);
            assertEquals("drip.repeat",FieldSurvey.conflict(a,at(c,-11,-28,16)));
            assertEquals("drip.repeat",FieldSurvey.conflict(a,at(c,-8,-40,18)));
            assertNull(FieldSurvey.conflict(a,at(c,-7,-40,16)));
            assertNull(FieldSurvey.conflict(a,at(c,-11,-24,40)));
            assertEquals("apart",FieldSurvey.conflict(a,at(c,-11,-23,40)));
            assertEquals("apart",FieldSurvey.conflict(a,at(c,-10,-40,40)));
            assertEquals("apart",FieldSurvey.conflict(a,at(c,Integer.MAX_VALUE,0,16)));
        }
        assertEquals("different",FieldSurvey.conflict(at(LIMONITE,0,1,0),at(MALACHITE,5,1,0)));
    }

    @Test void eitherOrderWithAnIndependentSignKeepsTheCaveLevel() {
        for(var c:List.of(LIMONITE,MALACHITE)) {
            var a=at(c,5,-8,-11);
            for(var other:c==LIMONITE?List.of(IRON,BANDED):List.of(COPPER,FLOWER,STAIN)) {
                var sign=at(other,29,70,-11);
                for(boolean reverse:List.of(false,true)) {
                    var lens=new ItemStack(Items.COMPASS);
                    FieldSurvey.record(lens,reverse?sign:a);
                    FieldSurvey.record(lens,reverse?a:sign);
                    var notes=FieldSurvey.read(lens);
                    assertEquals(c.ore,notes.target());
                    assertTrue(notes.local(new BlockPos(29,8,-11)));
                    assertFalse(notes.local(new BlockPos(29,9,-11)));
                    assertFalse(notes.local(new BlockPos(30,-8,-11)));
                }
                assertEquals("apart",FieldSurvey.conflict(a,at(other,30,70,-11)));
            }
        }
    }

    @Test void finishRequiresLocalExposedOreAndExistingAward() {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.record(lens,at(MALACHITE,-10,34,0));
        var east=new BlockPos(10,26,0);
        FieldSurvey.record(lens,new Sample(MALACHITE,east));
        var copy=lens.copy();
        var no=(java.util.function.Supplier<Boolean>)()->{throw new AssertionError("unexpected query");};
        FieldSurvey.finish(lens,east,Ore.IRON,no,no);
        FieldSurvey.finish(lens,east.above(17),Ore.COPPER,no,no);
        FieldSurvey.finish(lens,east.east(5),Ore.COPPER,no,no);
        FieldSurvey.finish(lens,east,Ore.COPPER,()->null,no);
        FieldSurvey.finish(lens,east,Ore.COPPER,()->false,no);
        FieldSurvey.finish(lens,east,Ore.COPPER,()->true,()->null);
        assertTrue(ItemStack.matches(copy,lens));
        for(boolean first:List.of(true,false)) {
            var partner=copy.copy();
            FieldSurvey.finish(partner,east,Ore.COPPER,()->true,()->first);
            assertNull(FieldSurvey.read(partner));
        }
    }

    @Test void oldSurveyBytesStayStableAndDripHeightIsMandatory() {
        var old=new CompoundTag();
        old.putString("clue","pan_gold");old.putInt("x",-7);old.putInt("z",5);old.putString("grain","FINE");
        assertEquals(old,Sample.load(old).save());
        assertFalse(at(IRON,0,62,0).save().contains("y"));
        var a=at(LIMONITE,-9,-40,21);
        var tag=a.save();
        assertEquals(a,Sample.load(tag));
        tag.putString("grain","FINE");
        assertNull(Sample.load(tag));
        tag.remove("grain");tag.remove("y");
        assertNull(Sample.load(tag));
        tag.putInt("y",Integer.MIN_VALUE);
        assertNull(Sample.load(tag));
    }
}
