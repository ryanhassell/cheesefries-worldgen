package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Notes;
import org.realisticworldgen.fabric.FieldSurvey.Sample;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;

final class RiverHintTests {
    private static final String KEY="menu.realistic_worldgen.prospector.hint.";
    @BeforeAll static void setup(){
        ProspectorGuideTests.setup();
        var nugget=Items.GOLD_NUGGET.builtInRegistryHolder();
        if(!nugget.areComponentsBound())nugget.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }

    // The component carrier used in RiverGuideTests. Only a real HandLensItem passes the menu gate.
    private static ItemStack saved(Clue a,Clue b,int distance) {
        var lens=new ItemStack(Items.COMPASS);
        FieldSurvey.save(lens,new Notes(new Sample(a,-24,10),b==null?null:new Sample(b,-24+distance,10)));
        return lens;
    }

    @Test void singleReadingsDoNotMakeGuidePagesAndKeepTheJournalSpacingGate() {
        for(var clue:Clue.values())if(clue.kind==FieldSurvey.Kind.PAN) {
            var lens=ProspectorGuideTests.reload(saved(clue,null,0));
            var before=lens.copy();
            assertEquals(clue,FieldSurvey.read(lens).first().clue());
            assertNull(ProspectorGuide.riverEntry(FieldSurvey.read(lens)));
            assertTrue(ItemStack.matches(before,lens));
            for(int d:new int[]{0,7,193})assertNull(FieldSurvey.read(saved(clue,clue,d)));
        }
    }

    @Test void onlyGuidePairsOfferTheBookAndAllSixMineralsHaveCharts() {
        for(var clue:List.of(PAN_TIN,PAN_SILVER,BED_SILVER,PAN_PLATINUM,PAN_GOLD,PAN_RUBY,PAN_SAPPHIRE)) {
            for(int d:new int[]{8,192}) {
                var second=clue==BED_SILVER?PAN_SILVER:clue==PAN_SILVER?BED_SILVER:clue;
                var lens=ProspectorGuideTests.reload(saved(clue,second,d));
                var before=lens.copy();
                var notes=FieldSurvey.read(lens);
                boolean writable=switch(clue) {
                    case PAN_TIN,PAN_SILVER,BED_SILVER,PAN_PLATINUM -> true;
                    default -> false;
                };
                assertEquals(writable,ProspectorGuide.riverEntry(notes)!=null);
                assertFalse(ProspectorGuide.canStudy(lens,ProspectorGuideTests.plain()),"copied data on a compass");
                assertTrue(PanChart.hasPanClue(notes.target()));
                assertTrue(ProspectorGuide.ALL.stream().anyMatch(e->e.ore==notes.target()&&ProspectorOrders.price(e.ordinal())>0));
                assertTrue(ItemStack.matches(before,lens));
            }
        }
    }

    @Test void landAndBankPairsMismatchesAndLooseFragmentsNeverStandInForPans() {
        for(var stack:List.of(ItemStack.EMPTY,new ItemStack(Items.GOLD_NUGGET),
                saved(PAN_GOLD,PAN_SILVER,16),saved(PAN_RUBY,PAN_SAPPHIRE,32),
                saved(PAN_TIN,GREISEN,17),saved(PAN_PLATINUM,ULTRAMAFIC,24),
                saved(PAN_RUBY,MARBLE,16),saved(STAIN,FLOWER,16),saved(COPPER,null,0))) {
            var before=stack.copy();
            assertNull(ProspectorGuide.riverEntry(FieldSurvey.read(stack)));
            assertTrue(ItemStack.matches(before,stack));
        }
    }

    @Test void aComponentCarrierCannotActivateTheMenuOrCountAsCurrency() {
        var bag=new Inventory(null,new EntityEquipment());
        var menu=new ProspectorMenu(2,bag);
        var fake=saved(PAN_TIN,PAN_TIN,16);
        menu.getSlot(0).set(fake);
        menu.getSlot(1).set(ProspectorGuideTests.plain());
        assertEquals(Component.translatable(KEY+"invalid"),menu.hint(0));
        assertFalse(menu.canStudy());
        int tin=ProspectorGuide.Entry.TIN.ordinal();
        bag.setItem(0,new ItemStack(Items.EMERALD,menu.price(tin)));
        assertFalse(menu.canBuy(tin));
        assertTrue(ItemStack.matches(fake,menu.getSlot(0).getItem()));
    }
}
