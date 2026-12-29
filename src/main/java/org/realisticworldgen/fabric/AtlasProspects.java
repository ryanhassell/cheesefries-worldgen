package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.MapPostProcessing;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

/** Transcribed chart targets belong to the book. They never enter a player's verified mineral log. */
public final class AtlasProspects {
    private AtlasProspects() {}
    private static final Identifier ATLAS=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas");
    private static final String KEY="realistic_worldgen:atlas_prospects";
    private static final String TEXT="gui.realistic_worldgen.atlas.";
    private static final int LIMIT=256;
    private static final Codec<Integer> COORD=Codec.intRange(-29_999_999,29_999_999);

    public record Mark(String ore,int x,int z) {}
    private static final Codec<Mark> MARK=RecordCodecBuilder.<Mark>create(i->i.group(
            Codec.STRING.validate(id->org.realisticworldgen.planet.Deposits.Ore.byId(id)==null
                    ?com.mojang.serialization.DataResult.error(()->"Unknown chart mineral")
                    :com.mojang.serialization.DataResult.success(id)).fieldOf("ore").forGetter(Mark::ore),
            COORD.fieldOf("x").forGetter(Mark::x),
            COORD.fieldOf("z").forGetter(Mark::z)
    ).apply(i,Mark::new));
    private static final Codec<List<Mark>> MARKS=MARK.listOf(0,LIMIT);

    public static boolean isAtlas(ItemStack stack) {
        return !stack.isEmpty()&&ATLAS.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static List<Mark> marks(ItemStack atlas) {
        if(!isAtlas(atlas))return List.of();
        var data=atlas.get(DataComponents.CUSTOM_DATA);
        if(data==null)return List.of();
        return data.copyTag().read(KEY,MARKS).orElse(List.of());
    }

    private static SurveyTable.Lead supportedLead(ItemStack chart,Level level) {
        var lead=SurveyTable.lead(chart);
        return lead!=null&&SurveyTable.supported(lead,MapItem.getSavedData(chart,level))?lead:null;
    }

    // Capacity check only. Clients can see the marker before they receive the saved page.
    public static boolean pendingSurveyLock(ItemStack preview) {
        return preview.get(DataComponents.MAP_POST_PROCESSING)==MapPostProcessing.LOCK&&SurveyTable.lead(preview)!=null;
    }

    /** Scaling would spend the chart on a different map ID and an unsupported survey scale. */
    public static boolean isSurveyChart(ItemStack chart,Level level) {
        return supportedLead(chart,level)!=null;
    }

    /** Only derive a preview from a real saved chart, using the survey desk's own marker validation. */
    public static ItemStack transcribe(ItemStack chart,ItemStack atlas,Level level) {
        if(!isAtlas(atlas))return ItemStack.EMPTY;
        var lead=supportedLead(chart,level);
        return lead==null?ItemStack.EMPTY:append(atlas,lead);
    }

    // CompoundTag.read may return a partial list. Never rebuild a book from that
    // display view. Append to a private copy of the original rows or refuse the trade.
    static ItemStack append(ItemStack atlas,SurveyTable.Lead lead) {
        var next=new Mark(lead.ore().id(),lead.x(),lead.z());
        var data=atlas.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        var rows=data.getListOrEmpty(KEY);
        if(rows.size()>=LIMIT||rows.isEmpty()&&data.contains(KEY))return ItemStack.EMPTY;
        var old=MARKS.parse(NbtOps.INSTANCE,rows).result();
        if(old.isEmpty()||old.get().contains(next))return ItemStack.EMPTY;
        rows.add(MARK.encodeStart(NbtOps.INSTANCE,next).getOrThrow());
        data.put(KEY,rows);
        var output=atlas.copyWithCount(1);
        output.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
        return output;
    }

    public enum History { NONE, EXACT, NEARBY }

    public static void tooltip(ItemStack stack,List<Component> lines) {
        tooltip(stack,lines,mark->History.NONE);
    }

    public static void tooltip(ItemStack stack,List<Component> lines,Function<Mark,History> history) {
        // Vanilla can return immutable empty or warning-only rows for hidden tooltips.
        if(lines.isEmpty()||stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY,TooltipDisplay.DEFAULT).hideTooltip())return;
        if(isAtlas(stack)) {
            var marks=marks(stack);
            if(!marks.isEmpty()) {
                lines.add(Component.translatable(TEXT+"chart_count",marks.size(),LIMIT).withStyle(ChatFormatting.GOLD));
                lines.add(Component.translatable(TEXT+"chart_keys").withStyle(ChatFormatting.GRAY));
            } else lines.add(Component.translatable(TEXT+"chart_hint").withStyle(ChatFormatting.GRAY));
            return;
        }
        var lead=SurveyTable.lead(stack);
        if(lead==null)return;
        // A personal reminder, never written to the shared offer or its copies.
        var match=history.apply(new Mark(lead.ore().id(),lead.x(),lead.z()));
        if(match==History.EXACT)
            lines.add(Component.translatable(TEXT+"chart_recorded").withStyle(ChatFormatting.AQUA));
        else if(match==History.NEARBY)
            lines.add(Component.translatable(TEXT+"chart_nearby",ProspectingLog.RADIUS).withStyle(ChatFormatting.AQUA));
        lines.add(Component.translatable(TEXT+"chart_copy").withStyle(ChatFormatting.GRAY));
    }
}
