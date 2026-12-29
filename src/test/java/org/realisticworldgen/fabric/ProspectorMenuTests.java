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
        for(var type:java.util.List.of(Items.DIORITE,Items.RAW_COPPER,Items.COAL,Items.FILLED_MAP,Items.IRON_NUGGET)) {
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

    @Test void chartTallyTracksOnlyThePlainItemsThatCouldPayForThisOffer() {
        var owner=bag();
        var desk=new ProspectorMenu(3,owner);
        var named=new ItemStack(Items.EMERALD,64);
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Keepsake"));
        var linked=new ItemStack(Items.COMPASS);
        linked.set(DataComponents.LODESTONE_TRACKER,
                new net.minecraft.world.item.component.LodestoneTracker(java.util.Optional.empty(),true));
        owner.setItem(1,named);
        owner.setItem(2,linked);
        owner.setItem(8,new ItemStack(Items.EMERALD,7));
        owner.setItem(35,new ItemStack(Items.EMERALD,6));
        desk.getSlot(1).set(new ItemStack(Items.COMPASS));
        var before=owner.getTimesChanged();
        for(int i=0;i<desk.count();i++) {
            int cost=desk.price(i);
            assertEquals(new ProspectorMenu.Payment(Math.min(cost,13),cost,false),desk.quote(i));
            assertFalse(desk.canBuy(i));
            assertFalse(desk.afford(i));
        }
        assertEquals(before,owner.getTimesChanged());
        owner.setItem(3,new ItemStack(Items.COMPASS,2));
        for(int i=0;i<desk.count();i++) {
            int cost=desk.price(i);
            assertEquals(new ProspectorMenu.Payment(Math.min(cost,13),cost,true),desk.quote(i));
            assertEquals(cost<=13,desk.canBuy(i));
            assertEquals(desk.afford(i),desk.quote(i).ready());
        }
        assertEquals(7,owner.getItem(8).getCount());
        assertEquals(6,owner.getItem(35).getCount());
        assertEquals(2,owner.getItem(3).getCount());
        assertEquals(64,named.getCount());
        assertEquals(1,linked.getCount());
    }

    @Test void noShortfallWhileMovingItemsSearchingOrCollectingAndNoStudySideEffects() {
        var owner=bag();
        var desk=new ProspectorMenu(3,owner);
        var sample=new ItemStack(Items.IRON_NUGGET);
        desk.getSlot(0).set(sample);
        assertTrue(SampleKnowledge.unknown(null,sample));
        var hint=desk.hint(0);
        assertNull(desk.quote(-1));
        assertNull(desk.quote(desk.count()));
        assertEquals(new ProspectorMenu.Payment(0,10,false),desk.quote(0));
        desk.setCarried(new ItemStack(Items.EMERALD));
        assertNull(desk.quote(0));
        desk.setCarried(ItemStack.EMPTY);
        desk.setData(0,1);
        assertNull(desk.quote(5));
        desk.setData(0,0);
        desk.getSlot(2).set(new ItemStack(Items.FILLED_MAP));
        assertNull(desk.quote(0));
        desk.getSlot(2).set(ItemStack.EMPTY);
        owner.setItem(0,new ItemStack(Items.EMERALD,8));
        assertEquals(new ProspectorMenu.Payment(8,10,false),desk.quote(0));
        assertEquals(hint,desk.hint(0));
        assertTrue(SampleKnowledge.unknown(null,desk.getSlot(0).getItem()));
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
