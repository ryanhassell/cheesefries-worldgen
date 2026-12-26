package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Grain;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.fabric.ProspectorGuide.Entry;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;

class RiverGuideTests {
    @BeforeAll static void setup() {ProspectorGuideTests.setup();}

    // The vanilla bootstrap uses a registered component carrier, as in PanChartTests.
    private static ItemStack notes(Clue first,Clue second,int spacing) {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.record(lens,new Sample(first,BlockPos.ZERO));
        if(second!=null) FieldSurvey.record(lens,new Sample(second,BlockPos.ZERO.east(spacing)));
        return lens;
    }
    private static Entry lookup(ItemStack lens) {return riverEntry(FieldSurvey.read(lens));}

    @Test void twoTinReadingsOpenOnePageAndStillNeedGreisen() {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.record(lens,new Sample(PAN_TIN,-4900,4374,Grain.FINE));
        assertNull(lookup(lens));
        FieldSurvey.record(lens,new Sample(PAN_TIN,-4840,4374,Grain.COARSE));
        var saved=ProspectorGuideTests.reload(lens);
        assertEquals(Entry.TIN,lookup(saved));
        var before=saved.copy();
        var guide=examine(lookup(saved),null,ProspectorGuideTests.plain()).replacement();
        var book=ProspectorGuideTests.reload(guide);
        assertEquals(2,book.get(DataComponents.WRITTEN_BOOK_CONTENT).pages().size());
        assertTrue(read(book).matched().isEmpty());
        assertEquals(0,read(book).pairs());
        assertTrue(examine(lookup(saved),null,book).replacement().isEmpty());
        assertTrue(examine(null,Entry.SILVER.hosts.getFirst(),book).replacement().isEmpty());
        var revised=examine(null,Entry.TIN.hosts.getFirst(),book).replacement();
        assertTrue(read(revised).matched().contains(Entry.TIN));
        assertTrue(ItemStack.matches(before,saved));
        assertEquals(Grain.COARSE,FieldSurvey.read(lens).anchor().grain());
    }

    @Test void needTwoAgreeingLocalMetalSamples() {
        assertNull(riverEntry(null));
        for(var clue:List.of(PAN_TIN,PAN_SILVER,PAN_PLATINUM)) {
            assertNull(lookup(notes(clue,null,0)));
            for(int dx:new int[]{0,7,193}) assertNull(lookup(notes(clue,clue,dx)));
            for(int dx:new int[]{-8,192}) assertEquals(clue.ore,lookup(notes(clue,clue,dx)).ore);
        }
        assertEquals(Entry.SILVER,lookup(notes(BED_SILVER,PAN_SILVER,16)));
        assertNull(lookup(notes(PAN_TIN,PAN_SILVER,16)));
        assertNull(lookup(notes(PAN_TIN,GREISEN,16)));
        assertNull(lookup(notes(PAN_PLATINUM,ULTRAMAFIC,16)));
        for(var clue:List.of(PAN_GOLD,PAN_SAPPHIRE,PAN_RUBY)) assertNull(lookup(notes(clue,clue,16)));
    }

    @Test void onlyLoggedGrainsCountAndExistingEntriesSurviveReload() {
        var pan=new ItemStack(Items.COMPASS);
        PlatinumCheck.finish(pan,"dust");
        assertNull(lookup(pan));
        var lens=new ItemStack(Items.COMPASS);
        for(var pos:List.of(BlockPos.ZERO,BlockPos.ZERO.east(9))) {
            var trace=RiverSamples.platinum(pos,StreamPlatinum.Sign.TRACE,ItemStack.EMPTY);
            FieldSurvey.record(lens,trace);
        }
        var silver=ProspectorGuideTests.add(Entry.SILVER,ProspectorGuideTests.plain());
        var revised=ProspectorGuideTests.reload(examine(lookup(lens),null,silver).replacement());
        assertTrue(read(revised).samples().containsAll(List.of(Entry.SILVER,Entry.PLATINUM)));
        assertEquals(3,revised.get(DataComponents.WRITTEN_BOOK_CONTENT).pages().size());
        assertTrue(read(revised).matched().isEmpty());
        assertEquals(1,read(silver).samples().size());
    }

    @Test void preserveNonGuideBooks() {
        var lens=notes(PAN_PLATINUM,PAN_PLATINUM,32);
        var named=ProspectorGuideTests.plain();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Family book"));
        for(var off:List.of(named,ProspectorGuideTests.plain().copyWithCount(2),new ItemStack(Items.WRITABLE_BOOK))) {
            var before=off.copy();
            assertTrue(examine(lookup(lens),null,off).replacement().isEmpty());
            assertTrue(ItemStack.matches(before,off));
        }
    }

    @Test void tablePromptRequiresThePairAndKeepsBearings() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(lang.has(KEY+"river"));
        for(int dx:new int[]{1,8}) {
            var lens=notes(PAN_TIN,PAN_TIN,dx);
            var lines=new ArrayList<Component>(List.of(Component.empty(),Component.empty(),Component.empty(),Component.empty()));
            FieldSurvey.tooltip(lens,lines);
            assertEquals(RiverBearings.text("tip").getContents(),lines.get(3).getContents());
            assertEquals(dx==8,lines.stream().anyMatch(c->c.getContents().equals(text("river").getContents())));
        }
    }
}
