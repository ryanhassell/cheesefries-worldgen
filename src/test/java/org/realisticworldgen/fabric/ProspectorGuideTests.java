package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;
import static org.realisticworldgen.fabric.ProspectorGuide.Entry.*;

class ProspectorGuideTests {
    static final Identifier CALCITE=Identifier.parse("minecraft:calcite");
    static final Identifier BASALT=Identifier.parse("minecraft:basalt");

    @BeforeAll static void setup() {
        ProspectorTests.setup();
        for(var item:List.of(Items.BOOK,Items.WRITTEN_BOOK,Items.WRITABLE_BOOK,Items.RAW_IRON,Items.REDSTONE)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }
    static ItemStack plain() {return new ItemStack(Items.BOOK);}
    static ItemStack add(Entry e,ItemStack source) {
        var before=source.copy();
        var result=examine(e,null,source);
        assertTrue(ItemStack.matches(before,source));
        assertTrue(result.replacement().is(Items.WRITTEN_BOOK));
        return result.replacement();
    }
    static ItemStack reload(ItemStack stack) {
        var ops=RegistryOps.create(NbtOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var saved=ItemStack.CODEC.encodeStart(ops,stack).getOrThrow();
        return ItemStack.CODEC.parse(ops,saved).getOrThrow();
    }

    @Test void quickReadDoesNotNeedAnInventoryChange() {
        assertEquals(IRON,sample(new ItemStack(Items.RAW_IRON)));
        assertEquals(REDSTONE,sample(new ItemStack(Items.REDSTONE)));
        var result=examine(IRON,null,ItemStack.EMPTY);
        assertTrue(result.line().toString().contains("hint.iron"));
        assertTrue(result.replacement().isEmpty());
    }

    @Test void oneHostCanTeachTwoRecordedMineralsOnce() {
        var book=add(SILVER,add(GOLD,plain()));
        assertTrue(examine(GOLD,null,book).replacement().isEmpty());
        assertTrue(examine(null,BASALT,book).replacement().isEmpty());
        assertEquals(0,read(book).matched().size());
        var compared=examine(null,CALCITE,book);
        assertTrue(compared.line().toString().contains("paired"));
        var revised=reload(compared.replacement());
        assertEquals(2,read(revised).matched().size());
        assertEquals(1,read(revised).pairs());
        assertEquals(4,revised.get(DataComponents.WRITTEN_BOOK_CONTENT).pages().size());
        assertTrue(examine(null,CALCITE,revised).replacement().isEmpty());
        assertEquals(0,read(book).matched().size());
    }

    @Test void evidenceOnlyCountsForMineralsInTheBookAtThatTime() {
        var first=examine(null,CALCITE,add(GOLD,plain())).replacement();
        var withSilver=add(SILVER,first);
        assertFalse(read(withSilver).matched().contains(SILVER));
        assertEquals(0,read(withSilver).pairs());
        assertEquals(1,read(examine(null,CALCITE,withSilver).replacement()).pairs());
        assertFalse(FLUORITE.hosts.contains(CALCITE));
        assertFalse(DIAMOND.hosts.contains(BASALT));
    }

    @Test void neverOverwritePlayerTextStacksOrUnknownFormats() {
        var marked=add(GOLD,plain());
        var named=plain();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Family diary"));
        var foreign=marked.copy();
        foreign.remove(DataComponents.CUSTOM_DATA);
        var edited=marked.copy();
        edited.set(DataComponents.WRITTEN_BOOK_CONTENT,new WrittenBookContent(Filterable.passThrough("Prospector's Guide"),
                "Village Prospector",0,List.of(Filterable.passThrough(Component.literal("Private notes"))),true));
        var later=marked.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,later,t->{
            var raw=t.getCompoundOrEmpty(TAG);
            raw.putBoolean("new_mineral",true);
            t.put(TAG,raw);
        });
        for(var stack:List.of(plain().copyWithCount(2),named,foreign,edited,later,marked.copyWithCount(2),
                new ItemStack(Items.WRITABLE_BOOK))) {
            var before=stack.copy();
            assertNull(read(stack));
            assertTrue(examine(SILVER,null,stack).replacement().isEmpty());
            assertTrue(ItemStack.matches(before,stack));
        }
    }

    @Test void shareAResearchCopyWithoutResettingItsGeneration() {
        var original=add(RUBY,plain());
        var copy=original.copy();
        var pages=copy.get(DataComponents.WRITTEN_BOOK_CONTENT);
        copy.set(DataComponents.WRITTEN_BOOK_CONTENT,new WrittenBookContent(pages.title(),pages.author(),2,pages.pages(),true));
        copy.set(DataComponents.CUSTOM_NAME,Component.literal("River trip"));
        CustomData.update(DataComponents.CUSTOM_DATA,copy,t->t.putInt("other",27));
        var revised=add(SAPPHIRE,reload(copy));
        assertEquals(2,revised.get(DataComponents.WRITTEN_BOOK_CONTENT).generation());
        assertEquals("River trip",revised.get(DataComponents.CUSTOM_NAME).getString());
        assertEquals(27,revised.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("other",0));
        assertEquals(1,read(original).samples().size());
        assertEquals(2,read(revised).samples().size());
    }

    @Test void everyMappedFamilyHasOneBoundedPageAndAComparison() throws IOException {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var ores=new HashSet<Ore>();
        var book=plain();
        for(var entry:ALL) {
            assertTrue(ores.add(entry.ore));
            assertFalse(entry.hosts.isEmpty());
            for(var key:List.of("field.","match.","hint.")) assertTrue(lang.has(KEY+key+entry.ore.id()));
            book=add(entry,book);
        }
        for(var ore:Ore.values()) assertEquals(MineralSurvey.District.forOre(ore)!=null,ores.contains(ore),ore.id());
        for(var entry:ALL) {
            var update=examine(null,entry.hosts.getFirst(),book);
            if(!update.replacement().isEmpty()) book=update.replacement();
        }
        var full=read(reload(book));
        assertEquals(19,full.matched().size());
        assertEquals(6,full.pairs());
        assertEquals(26,full.book(0).pages().size());
        for(var pair:PAIRS) assertTrue(lang.has(KEY+"pair."+pair.first().ore.id()));
    }
}
