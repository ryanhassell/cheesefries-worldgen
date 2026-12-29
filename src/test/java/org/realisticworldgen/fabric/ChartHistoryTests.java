package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtlasProspects.History;

import static org.junit.jupiter.api.Assertions.*;

class ChartHistoryTests {
    private static final String KEY="gui.realistic_worldgen.atlas.chart_";
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void sameOfferDifferentReadersNoTradeOrMapEdits() {
        var bed=new ProspectorTests.Bed();
        var offer=ProspectorTests.offer(bed);
        var before=offer.getResult().copy();
        var lead=SurveyTable.lead(before);
        var x=new AtlasProspects.Mark("diamond",lead.x(),lead.z());
        var copy=offer.assemble();
        copy.set(DataComponents.CUSTOM_NAME,Component.literal("Another valley"));
        var renamed=copy.copy();
        int reads=bed.reads,chunks=bed.chunks;
        for(var stack:List.of(offer.getResult(),copy)) {
            var title=stack.getHoverName();
            var plain=new ArrayList<Component>(List.of(title));
            AtlasProspects.tooltip(stack,plain);
            for(var status:List.of(History.EXACT,History.NEARBY,History.NONE)) {
                var lines=new ArrayList<Component>(List.of(title));
                AtlasProspects.tooltip(stack,lines,mark->{assertEquals(x,mark);return status;});
                assertEquals(plain.getLast(),lines.getLast());
                if(status==History.NONE)assertEquals(plain,lines);
                else {
                    assertEquals(plain.size()+1,lines.size());
                    var expected=status==History.EXACT?Component.translatable(KEY+"recorded")
                            :Component.translatable(KEY+"nearby",64);
                    assertEquals(expected.withStyle(ChatFormatting.AQUA),lines.get(1));
                }
            }
        }
        assertTrue(ItemStack.matches(before,offer.getResult()));
        assertTrue(ItemStack.matches(renamed,copy));
        assertEquals(0,offer.getUses());
        assertEquals(reads,bed.reads);
        assertEquals(chunks,bed.chunks);
    }

    @Test void hiddenMissingAndAmbiguousChartsNeverConsultTheJournal() {
        var field=new SurveyNotesTests.Field();
        var hidden=field.map.copy();
        hidden.set(DataComponents.TOOLTIP_DISPLAY,new TooltipDisplay(false,true,new LinkedHashSet<>()));
        var missing=field.map.copy();
        missing.remove(DataComponents.MAP_ID);
        MapItemSavedData.addTargetDecoration(field.map,field.x.east(),"another",MapDecorationTypes.RED_X);
        for(var stack:List.of(hidden,missing,field.map,ItemStack.EMPTY))
            AtlasProspects.tooltip(stack,List.of(Component.literal("Map")),m->fail("Unexpected history lookup"));
    }
}
