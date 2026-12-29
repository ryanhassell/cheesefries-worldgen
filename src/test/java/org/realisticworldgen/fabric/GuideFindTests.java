package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;
import static org.realisticworldgen.fabric.ProspectorGuide.Supplement.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

class GuideFindTests {
    @BeforeAll static void setup() {
        ProspectorGuideTests.setup();
        for(var item:List.of(Items.STONE,Items.CLAY,Items.GRAVEL,Items.BASALT)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    static ItemStack record(Supplement f,ItemStack book) {
        var before=book.copy();
        var out=recordFind(f,book).replacement();
        assertTrue(out.is(Items.WRITTEN_BOOK));
        assertTrue(ItemStack.matches(before,book));
        return reload(out);
    }

    @Test void bookCopyKeepsEditionAndEveryOriginalPageAfterTheIndex() {
        var book=plain();
        for(var e:ALL) book=add(e,book);
        for(var e:ALL) {
            var update=examine(null,e.hosts.getFirst(),book);
            if(!update.replacement().isEmpty()) book=update.replacement();
        }
        var legacy=book.get(DataComponents.WRITTEN_BOOK_CONTENT);
        assertEquals(26,legacy.pages().size());
        var named=book.copy();
        named.set(DataComponents.WRITTEN_BOOK_CONTENT,
                new WrittenBookContent(legacy.title(),legacy.author(),2,legacy.pages(),true));
        named.set(DataComponents.CUSTOM_NAME,Component.literal("My survey"));
        CustomData.update(DataComponents.CUSTOM_DATA,named,t->t.putInt("other",27));
        var extended=reload(named);
        var original=List.of(RAW_CHROMITE,MANGANESE_NODULE,SALTPETER,AMBER);
        assertEquals(original,FINDS.subList(0,4));
        for(var f:original) extended=record(f,extended);
        assertTrue(read(extended).compared().isEmpty());
        for(var f:original) extended=reload(examine(null,f.hosts.getFirst(),extended).replacement());
        var guide=read(extended);
        assertEquals(19,guide.matched().size());
        assertEquals(6,guide.pairs());
        assertEquals(4,guide.compared().size());
        var pages=extended.get(DataComponents.WRITTEN_BOOK_CONTENT);
        assertEquals(30,pages.pages().size());
        assertEquals(legacy.pages().subList(1,26),pages.pages().subList(1,26));
        assertEquals(2,pages.generation());
        assertEquals("My survey",extended.get(DataComponents.CUSTOM_NAME).getString());
        assertEquals(27,extended.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("other",0));
        assertTrue(read(named).finds().isEmpty());
        assertEquals(legacy.pages(),read(named).book(2).pages());

        var full=extended;
        for(var f:List.of(PENTLANDITE,ILMENITE,APATITE,SCHEELITE)) {
            full=record(f,full);
            full=reload(examine(null,f.hosts.getFirst(),full).replacement());
        }
        var updated=full.get(DataComponents.WRITTEN_BOOK_CONTENT);
        assertEquals(34,updated.pages().size());
        assertEquals(pages.pages().subList(1,30),updated.pages().subList(1,30));
        assertEquals(2,updated.generation());
        assertEquals("My survey",full.get(DataComponents.CUSTOM_NAME).getString());
        assertEquals(27,full.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("other",0));
        assertEquals(8,read(full).compared().size());
        assertEquals(4,read(extended).compared().size());
    }

    @Test void findsCanStartABookWithoutBecomingAChartMineral() {
        for(var f:FINDS) {
            var newBook=record(f,plain());
            var guide=read(newBook);
            assertTrue(guide.samples().isEmpty());
            assertTrue(guide.matched().isEmpty());
            assertEquals(0,guide.pairs());
            assertEquals(Set.of(f),guide.finds());
            assertEquals(2,guide.book(0).pages().size());
            assertTrue(recordFind(f,newBook).line().toString().contains("pending"));
            assertTrue(examine(null,BASALT,newBook).replacement().isEmpty());
            for(var host:f.hosts) {
                var finished=reload(examine(null,host,newBook).replacement());
                assertEquals(Set.of(f),read(finished).compared());
                assertTrue(recordFind(f,finished).line().toString().contains("known"));
                assertTrue(examine(null,host,finished).replacement().isEmpty());
                assertTrue(add(Entry.GOLD,finished).is(Items.WRITTEN_BOOK));
                assertTrue(read(newBook).compared().isEmpty());
            }
        }
    }

    @Test void aSharedHostCanTeachBothKindsOfPage() {
        var book=record(RAW_CHROMITE,add(Entry.PLATINUM,plain()));
        var result=examine(null,Identifier.parse("realistic_worldgen:peridotite"),book);
        var guide=read(reload(result.replacement()));
        assertEquals(Set.of(Entry.PLATINUM),guide.matched());
        assertEquals(Set.of(RAW_CHROMITE),guide.compared());
        assertEquals(0,guide.pairs());
        assertFalse(guide.compared().contains(SALTPETER));
    }

    @Test void shaleBeneathAmberMatchesOnlyPagesAlreadyRecorded() {
        var shale=Identifier.parse("realistic_worldgen:shale");
        var coal=add(Entry.COAL,plain());
        var coalOnly=reload(examine(null,shale,coal).replacement());
        assertEquals(Set.of(Entry.COAL),read(coalOnly).matched());
        assertTrue(read(coalOnly).finds().isEmpty());

        var amber=reload(GuideDiscoveries.merge(plain(),Set.of("amber")));
        assertTrue(examine(null,Identifier.parse("realistic_worldgen:shale_coal_ore"),amber).replacement().isEmpty());
        assertTrue(examine(null,Identifier.parse("minecraft:sandstone"),amber).replacement().isEmpty());
        var result=examine(null,shale,amber);
        assertFalse(result.replacement().isEmpty(),"A recorded amber find should match plain shale");
        var amberOnly=reload(result.replacement());
        assertEquals(Set.of(AMBER),read(amberOnly).compared());
        assertTrue(read(amberOnly).samples().isEmpty());
        var page=GuideFolio.open(amberOnly).minerals().getFirst();
        assertEquals(List.of(Identifier.parse("minecraft:stone"),shale),page.rocks());
        assertTrue(page.matched());

        var late=record(AMBER,coalOnly);
        assertTrue(read(late).compared().isEmpty());
        var both=reload(examine(null,shale,record(AMBER,coal)).replacement());
        assertEquals(Set.of(Entry.COAL),read(both).matched());
        assertEquals(Set.of(AMBER),read(both).compared());
        assertEquals(0,read(both).pairs());
        assertTrue(examine(null,shale,both).replacement().isEmpty());
        assertTrue(examine(null,Identifier.parse("minecraft:stone"),both).replacement().isEmpty());
    }

    @Test void leaveUnrelatedBlocksAndEditedBooksAlone() {
        var legacy=add(Entry.GOLD,plain());
        var nodule=record(MANGANESE_NODULE,legacy);
        var amber=record(AMBER,plain());
        var gravel=new ItemStack(Items.GRAVEL);
        var clay=new ItemStack(Items.CLAY);
        var stone=new ItemStack(Items.STONE);
        for(var block:List.of(gravel,clay,stone)) {
            assertNull(rock(block));
            assertNull(additionalHost(block,legacy));
            assertNull(additionalHost(block,plain()));

        }
        assertNotNull(additionalHost(gravel,nodule));
        assertNotNull(additionalHost(clay,nodule));
        assertNull(additionalHost(stone,nodule));
        assertNull(additionalHost(gravel,amber));
        assertNotNull(additionalHost(stone,amber));

        assertTrue(recordFind(AMBER,stone).line().toString().contains("fits_find"));
        assertTrue(recordFind(AMBER,new ItemStack(Items.BASALT)).line().toString().contains("other"));
        var edited=nodule.copy();
        var content=edited.get(DataComponents.WRITTEN_BOOK_CONTENT);
        edited.set(DataComponents.WRITTEN_BOOK_CONTENT,new WrittenBookContent(content.title(),"Other",
                0,content.pages(),true));
        var future=nodule.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,future,t->{
            var flags=t.getCompoundOrEmpty(TAG);
            flags.putBoolean("field.unknown",true);
            t.put(TAG,flags);
        });
        for(var book:List.of(edited,future,plain().copyWithCount(2),nodule.copyWithCount(2))) {
            var copy=book.copy();

            assertTrue(recordFind(SALTPETER,book).replacement().isEmpty());
            assertTrue(ItemStack.matches(copy,book));
        }
    }

    @Test void studyUsesOnlyTheTwoSlotsAndReturnsACopy() {
        var iron=new ItemStack(Items.RAW_IRON);
        var book=plain();
        var ore=study(iron,book);
        assertTrue(canStudy(iron,book));
        assertEquals(Set.of(Entry.IRON),read(ore.replacement()).samples());
        assertTrue(iron.is(Items.RAW_IRON));
        assertTrue(book.is(Items.BOOK));
        assertTrue(study(iron,ItemStack.EMPTY).replacement().isEmpty());
        assertTrue(study(iron,book.copyWithCount(2)).replacement().isEmpty());
        assertTrue(study(iron,ore.replacement()).line().toString().contains("pending"));
        for(var item:List.of(Items.COMPASS,Items.FILLED_MAP)) {
            var other=new ItemStack(item);
            assertFalse(canStudy(other,ore.replacement()));
            assertFalse(canStudy(iron,other));
            assertNull(study(other,ore.replacement()));
            assertNull(study(iron,other));
        }
        assertNull(study(ItemStack.EMPTY,book));
    }

    @Test void boundToRealFindNamesAndAllGuideKeys() throws IOException {
        var src=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(src)).getAsJsonObject();
        for(var key:List.of("expanded","show_find","fits_find")) assertTrue(lang.has(KEY+key));
        for(var f:FINDS) {
            assertTrue(lang.has(f.title));
            for(var key:List.of("find.","study.","hint.")) assertTrue(lang.has(KEY+key+f.item.getPath()));
        }
    }
}
