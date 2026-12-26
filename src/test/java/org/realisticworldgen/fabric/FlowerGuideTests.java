package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Notes;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.fabric.ProspectorGuide.Entry;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

class FlowerGuideTests {
    @BeforeAll static void init() {ProspectorGuideTests.setup();}

    // The same vanilla component carrier as RiverGuideTests.
    private static ItemStack collect(Clue a,Clue b,int dx) {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.record(lens,new Sample(a,0,0));
        FieldSurvey.record(lens,new Sample(b,dx,0));
        return lens;
    }

    @Test void eitherOrderAndExistingNotesAgreeWithChart() {
        for(var stain:List.of(STAIN,CUBIC,SPONGY)) {
            var plant=stain==STAIN?FLOWER:VIOLET;
            var expected=stain==STAIN?Entry.COPPER:stain==CUBIC?Entry.LEAD:Entry.ZINC;
            for(var stack:List.of(collect(plant,stain,1),collect(stain,plant,-80))) {
                var notes=FieldSurvey.read(reload(stack));
                assertSame(expected,flowerEntry(notes));
                assertSame(expected.ore,notes.target());
                assertTrue(PanChart.landPair(notes));
                assertNull(riverEntry(notes));
            }
        }
    }

    @Test void noPageForAmbiguousIncompatibleOrUnrelatedClues() {
        assertNull(flowerEntry(null));
        for(var stack:List.of(collect(VIOLET,VIOLET,1),collect(VIOLET,STAIN,2),collect(FLOWER,CUBIC,2),
                collect(VIOLET,CUBIC,0),collect(FLOWER,STAIN,81),collect(LEAD,VIOLET,6),collect(FLOWER,COPPER,1),
                collect(ALYSSUM,JADE,5),collect(MILKVETCH,URANIUM,5),collect(IRON,BANDED,6),collect(PAN_TIN,PAN_TIN,8)))
            assertNull(flowerEntry(FieldSurvey.read(stack)));
        var saved=collect(VIOLET,CUBIC,16);
        for(var second:List.of(new Sample(CUBIC,0,0),new Sample(SPONGY,80,1),new Sample(STAIN,1,0))) {
            FieldSurvey.save(saved,new Notes(new Sample(VIOLET,0,0),second));
            assertNull(FieldSurvey.read(saved));
        }
    }

    @Test void existingGuideKeepsItsMatchesAndNeedsPhysicalRockForNewPair() {
        var old=add(Entry.LEAD,plain());
        var rock=Entry.LEAD.hosts.getFirst();
        var guide=reload(examine(null,rock,old).replacement());
        var lens=collect(VIOLET,SPONGY,5);
        var before=lens.copy();
        var entry=flowerEntry(FieldSurvey.read(lens));
        var next=reload(examine(entry,null,guide).replacement());
        assertEquals(1,read(guide).samples().size());
        assertEquals(2,read(next).samples().size());
        assertTrue(read(next).matched().contains(Entry.LEAD));
        assertFalse(read(next).matched().contains(Entry.ZINC));
        assertEquals(0,read(next).pairs());
        assertTrue(examine(entry,null,next).replacement().isEmpty());
        assertTrue(examine(null,Entry.TIN.hosts.getFirst(),next).replacement().isEmpty());
        assertEquals(1,read(examine(null,rock,next).replacement()).pairs());
        assertTrue(ItemStack.matches(before,lens));
    }

    @Test void onlyOfferBookWhenEligibleAndKeepMapInstruction() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var placeholder:List.of("%1$s","%2$s"))
            assertTrue(lang.get(KEY+"suggests").getAsString().contains(placeholder));
        for(var second:List.of(CUBIC,SPONGY,LEAD)) {
            var lens=collect(VIOLET,second,7);
            var lines=new ArrayList<Component>(List.of(Component.empty(),Component.empty(),Component.empty(),Component.empty()));
            FieldSurvey.tooltip(lens,lines);
            assertEquals(7,lines.size());
            assertEquals(PanChart.text("land_tip").getContents(),lines.get(3).getContents());
            assertEquals(second!=LEAD,lines.get(2).getContents().equals(text("river").getContents()));
        }
        var named=plain();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Keep me"));
        for(var book:List.of(named,plain().copyWithCount(2),new ItemStack(Items.WRITABLE_BOOK))) {
            var before=book.copy();
            assertTrue(examine(flowerEntry(FieldSurvey.read(collect(STAIN,FLOWER,7))),null,book).replacement().isEmpty());
            assertTrue(ItemStack.matches(before,book));
        }
    }
}
