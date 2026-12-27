package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

final class GuideDiscoveriesTests {
    @BeforeAll static void init() {
        ProspectorGuideTests.setup();
        for(var item:List.of(Items.FLINT,Items.RAW_COPPER,Items.DIORITE)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound())holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }
    private static Inventory bag() {return new Inventory(null,new EntityEquipment());}

    @Test void projectionIsAdditiveAndCannotEarnAComparison() {
        var page=add(Entry.SILVER,add(Entry.GOLD,plain()));
        var old=examine(null,CALCITE,page).replacement();
        old.set(DataComponents.CUSTOM_NAME,Component.literal("Shared research"));
        var previous=old.get(DataComponents.WRITTEN_BOOK_CONTENT);
        old.set(DataComponents.WRITTEN_BOOK_CONTENT,new WrittenBookContent(
                previous.title(),previous.author(),2,previous.pages(),true));
        CustomData.update(DataComponents.CUSTOM_DATA,old,data->data.putInt("other",72));
        var before=old.copy();
        var known=Set.of("silver","tin","apatite","raw_bauxite","peridot","uranium");
        var copy=reload(GuideDiscoveries.merge(old,known));
        assertTrue(ItemStack.matches(old,before));
        assertEquals(2,copy.get(DataComponents.WRITTEN_BOOK_CONTENT).generation());
        assertEquals(72,copy.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("other",-1));
        assertEquals("Shared research",copy.get(DataComponents.CUSTOM_NAME).getString());
        var saved=read(copy);
        assertEquals(Set.of(Entry.GOLD,Entry.SILVER,Entry.TIN),saved.samples());
        assertEquals(Set.of(Entry.GOLD,Entry.SILVER),saved.matched());
        assertEquals(Set.of(Supplement.APATITE),saved.finds());
        assertTrue(saved.compared().isEmpty());
        assertEquals(1,saved.pairs());
        assertEquals(Set.of("peridot","raw_bauxite","uranium"),saved.other());
        assertFalse(GuideDiscoveries.pending(copy,known));
        assertTrue(GuideDiscoveries.merge(copy,known).isEmpty());
        assertEquals(saved.other(),read(reload(examine(null,Entry.TIN.hosts.getFirst(),copy).replacement())).other());
    }

    @Test void allRegisteredFamiliesFitAndDoNotShiftMapIndices() {
        var bound=reload(GuideDiscoveries.merge(plain(),SampleCatalog.ids()));
        var saved=read(bound);
        assertEquals(SampleCatalog.ids().size(),saved.samples().size()+saved.finds().size()+saved.other().size());
        assertEquals(0,saved.matches());
        assertEquals(0,saved.pairs());
        assertEquals(19,ProspectorOrders.count());
        assertEquals(9,Entry.SILVER.ordinal());
        assertEquals(18,Entry.SAPPHIRE.ordinal());
        assertEquals(1+saved.samples().size()+saved.finds().size()+(saved.other().size()+7)/8,
                saved.book(0).pages().size());
        assertEquals(24,saved.finds().size());
        assertEquals(Set.of("peridot","raw_bauxite","uranium","bronze_nugget","chromium_nugget","gallium_nugget"),saved.other());
        assertEquals(45,saved.book(0).pages().size());
        var index=saved.book(0).pages().subList(1+saved.samples().size()+saved.finds().size(),
                saved.book(0).pages().size());
        for(var page:index)assertTrue(page.raw().getString().lines().count()<=9);
        for(var id:saved.other())
            assertEquals(1,index.stream().flatMap(page->page.raw().getSiblings().stream())
                    .filter(part->part.getContents().equals(SampleCatalog.name(id).getContents())).count(),id);
        assertEquals(1,index.size());
        // Each new specimen has its own page and a rock check. It must never be
        // relegated to the unpaired appendix or credited as a completed fit.
        for(String key:AdditionalMinerals.ids()) {
            var field=Supplement.valueOf(key.toUpperCase(java.util.Locale.ROOT));
            assertTrue(saved.finds().contains(field),key);
            assertFalse(saved.other().contains(key),key);
            var single=GuideDiscoveries.merge(plain(),Set.of(key));
            var checked=read(reload(examine(null,field.hosts.getFirst(),single).replacement()));
            assertEquals(Set.of(field),checked.compared(),key);
            assertEquals(1,checked.matches(),key);
            assertEquals(2,checked.book(0).pages().size(),key);
        }
        for(var key:SampleCatalog.ids()) {
            var one=read(reload(GuideDiscoveries.merge(plain(),Set.of(key))));
            assertEquals(1,one.samples().size()+one.finds().size()+one.other().size(),key);
            assertEquals(0,one.matches(),key);
        }
    }

    @Test void noImplicitBindingAndOnlyTheFirstValidBookRefreshes() {
        var inventory=bag();
        var known=Set.of("silver");
        var unbound=plain();
        var original=add(Entry.COAL,plain());
        var future=original.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,future,data->data.getCompoundOrEmpty(TAG).putBoolean("future",true));
        var named=plain();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Mine"));
        for(var invalid:List.of(plain().copyWithCount(2),named,original.copyWithCount(2),future,new ItemStack(Items.WRITABLE_BOOK))) {
            assertTrue(GuideDiscoveries.merge(invalid,known).isEmpty());
            assertFalse(GuideDiscoveries.pending(invalid,known));
        }
        assertTrue(GuideDiscoveries.merge(plain(),Set.of("made_up")).isEmpty());
        assertTrue(GuideDiscoveries.merge(plain(),Set.of()).isEmpty());
        inventory.setItem(0,unbound);
        inventory.setItem(1,future);
        assertEquals(-1,GuideDiscoveries.update(inventory,known));
        inventory.setItem(35,original.copy());
        inventory.setItem(Inventory.SLOT_OFFHAND,original.copy());
        assertEquals(35,GuideDiscoveries.update(inventory,known));
        assertTrue(read(inventory.getItem(35)).samples().contains(Entry.SILVER));
        assertEquals(-1,GuideDiscoveries.update(inventory,known));
        assertTrue(ItemStack.matches(original,inventory.getItem(Inventory.SLOT_OFFHAND)));
        inventory.setItem(35,ItemStack.EMPTY);
        assertEquals(Inventory.SLOT_OFFHAND,GuideDiscoveries.update(inventory,known));
        assertTrue(read(inventory.getItem(Inventory.SLOT_OFFHAND)).samples().contains(Entry.SILVER));
        assertTrue(ItemStack.matches(future,inventory.getItem(1)));
        assertTrue(inventory.getItem(0).is(Items.BOOK));
    }

    @Test void flintIsAReferenceAndNeitherSlotPays() {
        var inventory=bag();
        var menu=new ProspectorMenu(23,inventory);
        var flint=new ItemStack(Items.FLINT);
        assertEquals(1,ProspectorMenu.destination(flint,ItemStack.EMPTY,ItemStack.EMPTY));
        assertEquals(-1,ProspectorMenu.destination(flint,plain(),flint));
        menu.getSlot(0).set(new ItemStack(Items.RAW_COPPER));
        assertEquals(Component.empty(),menu.hint());
        menu.getSlot(1).set(flint);
        assertFalse(menu.canStudy(),"vanilla copper is already identified");
        assertFalse(menu.clickMenuButton(null,ProspectorMenu.STUDY));
        assertFalse(menu.canBuy(0));
        assertTrue(ItemStack.matches(flint,menu.getSlot(1).getItem()));
        menu.getSlot(1).set(plain());
        assertTrue(menu.canStudy());
        assertFalse(menu.clickMenuButton(null,ProspectorMenu.STUDY));
        assertTrue(menu.getSlot(1).getItem().is(Items.BOOK));
        menu.getSlot(1).set(new ItemStack(Items.DIORITE));
        assertTrue(menu.canStudy());
        assertEquals(Component.empty(),menu.hint(0));
        menu.setCarried(flint);
        assertFalse(menu.canStudy());
    }
}
