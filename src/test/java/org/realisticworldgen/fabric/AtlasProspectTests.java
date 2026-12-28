package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AtlasProspectTests {
    private static final String KEY="realistic_worldgen:atlas_prospects";

    @BeforeAll static void setup() {
        ProspectorTests.setup();
        var ref=Items.BOOK.builtInRegistryHolder();
        if(!ref.areComponentsBound())ref.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }

    private static CompoundTag row(String ore,int x,int z) {
        var tag=new CompoundTag();
        tag.putString("ore",ore);
        tag.putInt("x",x);
        tag.putInt("z",z);
        return tag;
    }

    // Use the same stack components after the registered Atlas check. A bare
    // bootstrap has no mod items. AtlasCartographyGameTests covers slot routing.
    private static ItemStack book(ListTag list) {
        var book=new ItemStack(Items.BOOK);
        book.set(DataComponents.CUSTOM_NAME,Component.literal("Field maps"));
        CustomData.update(DataComponents.CUSTOM_DATA,book,tag->{
            tag.putString("outside","keep");
            tag.put(KEY,list);
        });
        return book;
    }

    @Test void keepTheMasterXAndEveryPreviousRowThroughAnAnnotatedCopyAndReload() {
        var bed=new ProspectorTests.Bed();
        var sale=ProspectorTests.offer(bed);
        var chart=sale.assemble();
        var original=chart.copy();
        chart.set(DataComponents.CUSTOM_NAME,Component.literal("Old workings"));
        var lead=SurveyTable.lead(chart);
        var pos=bed.find().surface();
        var paper=MapItemSavedData.createFresh(pos.getX(),pos.getZ(),(byte)1,true,true,Level.OVERWORLD);
        assertTrue(SurveyTable.supported(lead,paper));
        var sample=SurveyTable.sample(lead,bed,()->List.of(ProspectorTests.PIPE));
        assertNotNull(sample);
        SurveyNotes.save(chart,lead,sample,Component.literal("Diamond Ore"));
        var written=chart.copy();
        assertFalse(AtlasProspects.append(new ItemStack(Items.BOOK),lead).isEmpty());
        var rows=new ListTag();
        var first=row("iron",16,80);
        first.putString("caption","keep me");
        rows.add(first);
        var atlas=book(rows);
        var before=atlas.copy();
        var output=AtlasProspects.append(atlas,SurveyTable.lead(chart));
        assertFalse(output.isEmpty());
        var ops=RegistryOps.create(NbtOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var loaded=ItemStack.CODEC.parse(ops,ItemStack.CODEC.encodeStart(ops,output).getOrThrow()).getOrThrow();
        var data=loaded.get(DataComponents.CUSTOM_DATA).copyTag();
        assertEquals("keep",data.getStringOr("outside",""));
        assertEquals(atlas.getHoverName(),loaded.getHoverName());
        var saved=data.getListOrEmpty(KEY);
        assertEquals(2,saved.size());
        assertEquals(first,saved.get(0));
        assertEquals(row("diamond",pos.getX(),pos.getZ()),saved.get(1));
        assertFalse(data.contains(SurveyNotes.TAG));
        assertTrue(AtlasProspects.append(loaded,lead).isEmpty());
        assertTrue(ItemStack.matches(before,atlas));
        assertTrue(ItemStack.matches(chart,written));
        assertNotNull(SurveyNotes.read(chart,lead));
        assertTrue(ItemStack.matches(original,sale.assemble()));
    }

    @Test void aPartialDecodeMustNeverOfferToReplaceTheAtlas() {
        var lead=SurveyTable.lead(ProspectorTests.offer(new ProspectorTests.Bed()).assemble());
        for(var problem:List.of(row("unknown",0,2),row("iron",30_000_000,0),new CompoundTag())) {
            var rows=new ListTag();
            rows.add(row("gold",2,5));
            rows.add(problem);
            rows.add(row("silver",-3,6));
            var atlas=book(rows);
            var before=atlas.copy();
            assertTrue(AtlasProspects.append(atlas,lead).isEmpty());
            assertTrue(ItemStack.matches(before,atlas));
        }
        var full=new ListTag();
        for(int x=0;x<256;x++)full.add(row("iron",x,5));
        assertTrue(AtlasProspects.append(book(full),lead).isEmpty());
    }

    @Test void chartHintsRespectVanillasImmutableHiddenTooltip() {
        var chart=ProspectorTests.offer(new ProspectorTests.Bed()).assemble();
        var title=Component.literal("Map");
        var visible=new ArrayList<Component>(List.of(title));
        AtlasProspects.tooltip(chart,visible);
        assertEquals(2,visible.size());
        chart.set(DataComponents.TOOLTIP_DISPLAY,new TooltipDisplay(false,true,new LinkedHashSet<>()));
        for(var flag:List.of(TooltipFlag.NORMAL,TooltipFlag.ADVANCED)) {
            var lines=chart.getTooltipLines(Item.TooltipContext.EMPTY,null,flag);
            AtlasProspects.tooltip(chart,lines);
            assertTrue(lines.isEmpty());
        }
        AtlasProspects.tooltip(chart,List.of(title));
    }
}
