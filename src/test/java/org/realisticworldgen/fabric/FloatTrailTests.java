package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.*;

class FloatTrailTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    private static final BlockPos FIRST=new BlockPos(-16,70,-16);
    private static Sample pile(Clue clue,BlockPos pos,int count) {
        return new Sample(clue,pos.getX(),pos.getZ(),Grain.NONE,0,count);
    }

    @Test void aShorterRealFallHasMorePiecesButNeverCountsAsIndependentEvidence() {
        var lens=new ItemStack(Items.COMPASS);
        // One-step ledge and uninterrupted nine-step slope with the same shed draw.
        long draw=HillsideFloat.draw(847,-16,7);
        assertTrue(HillsideFloat.sheds(draw));
        int large=HillsideFloat.fall(0,draw,i->(i&15)==1?0:1).pieces();
        int small=HillsideFloat.fall(0,draw,i->15-(i&15)).pieces();
        assertEquals(4,large);
        assertEquals(1,small);
        var first=pile(Clue.IRON,FIRST,small);
        FieldSurvey.record(lens,first);
        var copy=ProspectorGuideTests.reload(lens);
        assertEquals(first,read(copy).first());
        var unchanged=copy.copy();
        assertEquals(Component.translatable(KEY+"pile.here",large,small),
                FieldSurvey.record(copy,pile(Clue.IRON,FIRST.east(8),large)));
        assertTrue(ItemStack.matches(unchanged,copy));
        assertNull(read(copy).second());
        finish(copy,FIRST,Ore.IRON,()->fail("no verification"),()->fail("no award"));
        FieldSurvey.record(copy,new Sample(Clue.BANDED,FIRST.east(2)));
        assertEquals(Ore.IRON,read(copy).target());
        var pair=copy.copy();
        FieldSurvey.record(copy,pile(Clue.IRON,FIRST.east(),large));
        assertTrue(ItemStack.matches(pair,copy));
    }

    @Test void directionsReferOnlyToRecordedSitesAndTiesMakeNoPrediction() {
        for(var clue:Clue.values()) if(clue.kind==Kind.FLOAT) {
            var lens=new ItemStack(Items.COMPASS);
            var first=pile(clue,FIRST,3);
            FieldSurvey.record(lens,first);
            var original=lens.copy();
            assertEquals(Component.translatable(KEY+"pile.back",1,3,Component.translatable(SalmonReading.KEY+"west")),
                    FieldSurvey.record(lens,pile(clue,FIRST.east(32),1)));
            assertEquals(Component.translatable(KEY+"pile.equal",3),
                    FieldSurvey.record(lens,pile(clue,FIRST.north(),3)));
            assertEquals(text("apart"),FieldSurvey.record(lens,pile(clue,FIRST.east(32).south(),4)));
            assertEquals(text("repeat"),FieldSurvey.record(lens,pile(clue,FIRST,4)));
            assertEquals(text("repeat"),FieldSurvey.record(lens,new Sample(clue,FIRST.east())));
            assertTrue(ItemStack.matches(original,lens));
            assertEquals("repeat",conflict(first,pile(clue,FIRST.east(2),2)));
        }
    }

    @Test void anOldObservationCanBeCountedAtTheSameColumnOnly() {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.record(lens,new Sample(Clue.RUBY,FIRST));
        var old=ProspectorGuideTests.reload(lens);
        assertEquals(0,read(old).first().pieces());
        assertEquals(text("pile.recheck"),FieldSurvey.record(old,pile(Clue.RUBY,FIRST.east(),2)));
        assertTrue(ItemStack.matches(lens,old));
        FieldSurvey.record(old,pile(Clue.RUBY,FIRST,2));
        var updated=ProspectorGuideTests.reload(old);
        assertEquals(pile(Clue.RUBY,FIRST,2),read(updated).first());
        assertNull(read(updated).second());
        var tooltip=new ArrayList<Component>(List.of(Component.empty(),Component.empty(),Component.empty(),Component.empty()));
        FieldSurvey.tooltip(updated,tooltip);
        assertEquals(Component.translatable(KEY+"notes",Component.translatable(KEY+"pile.tip",2,HillsideStudy.SPAN))
                .withStyle(net.minecraft.ChatFormatting.YELLOW),tooltip.get(4));
        FieldSurvey.record(updated,new Sample(Clue.RUBY_MARBLE,FIRST.east(32)));
        assertEquals(Ore.RUBY,read(updated).target());
    }

    @Test void invalidCountsCannotTurnPanOrOtherNotesIntoPileEvidence() {
        var plain=new Sample(Clue.RUBY,FIRST);
        for(int n:new int[]{-1,0,5,65537}) {
            var t=plain.save();t.putInt("pieces",n);
            assertEquals(plain,Sample.load(t));
        }
        for(var c:List.of(Clue.RUBY,Clue.BANDED,Clue.COBBLE,Clue.PAN_TIN,Clue.MALACHITE)) {
            var s=new Sample(c,FIRST);
            var t=s.save();t.putString("pieces","2");
            assertEquals(s,Sample.load(t));
            if(c.kind!=Kind.FLOAT) {
                t.putInt("pieces",3);
                assertEquals(s,Sample.load(t));
            }
        }
    }
}
