package org.realisticworldgen.fabric;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProspectorMenuTests {
    @BeforeAll static void setup() {
        ProspectorGuideTests.setup();
        for(var type:java.util.List.of(Items.DIORITE,Items.RAW_COPPER,Items.COAL,Items.FILLED_MAP)) {
            var holder=type.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static Inventory bag() {return new Inventory(null,new EntityEquipment());}

    @Test void surveyResultsAreAboutTheChosenMineralAndCursorActionsAreExplicit() {
        var entry=new ProspectorMenu.Report(7,Component.literal("Coal"),ProspectorMenu.ORDER);
        assertTrue(entry.appliesTo(0));
        assertFalse(entry.appliesTo(1));
        assertTrue(new ProspectorMenu.Report(7,Component.literal("Study")).appliesTo(12));
        var desk=new ProspectorMenu(3,bag());
        var before=desk.hint(0);
        desk.setCarried(new ItemStack(Items.COAL,6));
        assertEquals(Component.translatable("menu.realistic_worldgen.prospector.hint.cursor"),desk.hint(0));
        assertFalse(desk.canBuy(0));
        desk.setCarried(ItemStack.EMPTY);
        assertEquals(before,desk.hint(0));
    }

    @Test void personalTraysAndCostsStaySeparate() {
        var owner=bag();
        var one=new ProspectorMenu(3,owner);
        var two=new ProspectorMenu(7,bag());
        assertEquals(39,one.slots.size());
        assertEquals(19,one.count());
        assertFalse(one.canBuy(-1));
        assertFalse(one.canBuy(one.count()));
        assertFalse(one.getSlot(2).mayPlace(new ItemStack(Items.FILLED_MAP)));
        assertEquals(1,one.getSlot(0).getMaxStackSize());
        assertEquals(1,one.getSlot(1).getMaxStackSize());
        assertEquals(130,one.getSlot(3).y);
        assertEquals(188,one.getSlot(30).y);
        assertEquals(154,one.getSlot(38).x);
        owner.setItem(0,new ItemStack(Items.EMERALD,10));
        owner.setItem(35,new ItemStack(Items.COMPASS));
        assertTrue(one.canBuy(0));
        assertFalse(one.canBuy(9));
        assertFalse(two.canBuy(0));
        one.getSlot(2).set(new ItemStack(Items.FILLED_MAP));
        assertFalse(one.canBuy(0));
        assertTrue(two.getSlot(2).getItem().isEmpty());
        one.getSlot(2).set(ItemStack.EMPTY);
        one.setCarried(new ItemStack(Items.BOOK));
        assertFalse(one.canBuy(0));
        one.setCarried(ItemStack.EMPTY);
        assertTrue(one.canBuy(0));
        assertEquals(10,owner.getItem(0).getCount());
        assertTrue(owner.getItem(35).is(Items.COMPASS));
    }

    @Test void aStackFeedsOneInputAndAPlainCompassStaysInTheBag() {
        var rock=new ItemStack(Items.DIORITE);
        var copper=new ItemStack(Items.RAW_COPPER,12);
        var book=new ItemStack(Items.BOOK);
        var empty=ItemStack.EMPTY;
        assertEquals(0,ProspectorMenu.destination(copper,empty,empty));
        assertEquals(1,ProspectorMenu.destination(book,empty,empty));
        assertEquals(0,ProspectorMenu.destination(copper,empty,book));
        assertEquals(-1,ProspectorMenu.destination(copper,copper.copyWithCount(1),empty));
        assertEquals(1,ProspectorMenu.destination(rock,copper,empty));
        assertEquals(-1,ProspectorMenu.destination(rock,copper,book));
        assertEquals(-1,ProspectorMenu.destination(new ItemStack(Items.COMPASS),empty,empty));
        assertEquals(-1,ProspectorMenu.destination(new ItemStack(Items.FILLED_MAP),empty,empty));
    }

    @Test void classificationFollowsBothSlotsAndDoesNotWriteAClientBook() {
        var desk=new ProspectorMenu(14,bag());
        var copper=new ItemStack(Items.RAW_COPPER);
        var blank=new ItemStack(Items.BOOK);
        assertFalse(desk.canStudy());
        desk.getSlot(1).set(blank);
        assertFalse(desk.canStudy());
        desk.getSlot(0).set(copper);
        assertTrue(desk.canStudy());
        assertEquals(Component.translatable("menu.realistic_worldgen.prospector.act.record"),desk.action());
        assertTrue(ItemStack.matches(desk.getSlot(1).getItem(),blank));
        desk.getSlot(1).set(new ItemStack(Items.DIORITE));
        assertTrue(desk.canStudy());
        assertEquals(Component.translatable("menu.realistic_worldgen.prospector.act.compare"),desk.action());
        desk.getSlot(1).set(new ItemStack(Items.COMPASS));
        assertFalse(desk.canStudy());
        desk.getSlot(1).set(ItemStack.EMPTY);
        assertTrue(desk.canStudy());
        assertTrue(ItemStack.matches(copper,desk.getSlot(0).getItem()));
        assertFalse(desk.clickMenuButton(null,ProspectorMenu.STUDY));
    }
}
