package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;
import static org.realisticworldgen.fabric.FieldSurvey.Sample;

final class GossanTrailTests {
    private static final String KEY="menu.realistic_worldgen.prospector.gossan.";
    @BeforeAll static void setup(){ProspectorTests.setup();}

    // A vanilla component carrier, as in FieldSurveyTests. The table requires a real lens.
    private static ItemStack notes(Sample first,Sample second) {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.save(lens,new FieldSurvey.Notes(first,second));
        return lens;
    }

    private static Component step(int n,String direction) {
        return Component.translatable(KEY+"step",n,Component.translatable(SalmonReading.KEY+direction));
    }

    @Test void onlyTheTwoRecoveredCopperStains() {
        for(String name:new String[]{"gossan_green","gossan_blue"}) {
            assertTrue(GossanTrail.stain(Identifier.parse("realistic_worldgen:"+name)));
            assertFalse(GossanTrail.stain(Identifier.parse("other:"+name)));
        }
        for(String name:new String[]{"oxide_rock","sandstone_copper_ore","gossan_green_slab","copper_flower"})
            assertFalse(GossanTrail.stain(Identifier.parse("realistic_worldgen:"+name)));
        assertFalse(GossanTrail.stain(new ItemStack(Items.COMPASS)));
        assertFalse(GossanTrail.stain(ItemStack.EMPTY));
    }

    @Test void twoSignsInEitherOrderLeadBackToTheOrdinarySurveyAnchor() {
        var stain=new Sample(STAIN,-27,14);
        for(var clue:new FieldSurvey.Clue[]{FLOWER,COPPER}) {
            var other=new Sample(clue,21,-50);
            for(boolean reverse:new boolean[]{true,false}) {
                var a=reverse?other:stain;
                var b=reverse?stain:other;
                var lens=notes(a,b);
                var before=lens.copy();
                var route=Component.translatable(KEY+"legs",step(48,reverse?"west":"east"),step(64,reverse?"south":"north"));
                var expected=Component.translatable(KEY+"route",a.label(),b.label(),route);
                assertEquals(expected,GossanTrail.read(lens));
                assertEquals(expected,GossanTrail.read(lens));
                var survey=FieldSurvey.read(lens);
                assertEquals(b,survey.anchor());
                assertTrue(PanChart.landPair(survey));
                assertEquals(Ore.COPPER,survey.target());
                assertTrue(ItemStack.matches(before,lens));
            }
        }
    }

    @Test void axisAlignedDoesNotInventASecondLeg() {
        var a=new Sample(STAIN,0,0);
        var b=new Sample(FLOWER,0,1);
        var c=new Sample(COPPER,-80,0);
        assertEquals(Component.translatable(KEY+"route",a.label(),b.label(),step(1,"south")),GossanTrail.read(notes(a,b)));
        assertEquals(Component.translatable(KEY+"route",a.label(),c.label(),step(80,"west")),GossanTrail.read(notes(a,c)));
    }

    @Test void rejectMalformedForeignAndCavePairsWithoutChangingTheNotes() {
        var a=new Sample(STAIN,0,0);
        assertEquals(Component.translatable(KEY+"seek_sign"),GossanTrail.read(notes(a,null)));
        for(var c:new FieldSurvey.Clue[]{FLOWER,COPPER})
            assertEquals(Component.translatable(KEY+"seek_stain"),GossanTrail.read(notes(new Sample(c,2,4),null)));
        for(var b:new Sample[]{new Sample(STAIN,1,0),new Sample(FLOWER,0,0),new Sample(COPPER,80,1),
                new Sample(GOLD,4,4),new Sample(COPPER,Integer.MIN_VALUE,0)}) {
            var lens=notes(a,b);
            var before=lens.copy();
            assertEquals(Component.translatable(KEY+"start"),GossanTrail.read(lens));
            assertTrue(ItemStack.matches(before,lens));
        }
        for(var lens:new ItemStack[]{notes(a,new Sample(MALACHITE,4,5)),
                notes(new Sample(COPPER,1,0),new Sample(FLOWER,2,0)),
                notes(new Sample(IRON,2,3),new Sample(BANDED,5,3))}) {
            assertNotNull(FieldSurvey.read(lens));
            assertEquals(Component.translatable(KEY+"other"),GossanTrail.read(lens));
        }
    }

    @Test void stillNeedsLocalVerifiedOreForCredit() {
        var lens=notes(new Sample(COPPER,5,2),new Sample(STAIN,3,4));
        var before=lens.copy();
        GossanTrail.read(lens);
        var here=new BlockPos(4,71,3);
        FieldSurvey.finish(lens,here,Ore.COPPER,()->false,()->fail("placed ore"));
        FieldSurvey.finish(lens,here,Ore.COPPER,()->null,()->fail("unavailable"));
        FieldSurvey.finish(lens,here.east(65),Ore.COPPER,()->fail("far"),()->fail("far"));
        assertTrue(ItemStack.matches(before,lens));
    }
}
