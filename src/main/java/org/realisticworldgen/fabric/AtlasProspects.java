package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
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
    private static final Codec<List<Mark>> MARKS=RecordCodecBuilder.<Mark>create(i->i.group(
            Codec.STRING.validate(id->org.realisticworldgen.planet.Deposits.Ore.byId(id)==null
                    ?com.mojang.serialization.DataResult.error(()->"Unknown chart mineral")
                    :com.mojang.serialization.DataResult.success(id)).fieldOf("ore").forGetter(Mark::ore),
            COORD.fieldOf("x").forGetter(Mark::x),
            COORD.fieldOf("z").forGetter(Mark::z)
    ).apply(i,Mark::new)).listOf(0,LIMIT);

    public static boolean isAtlas(ItemStack stack) {
        return !stack.isEmpty()&&ATLAS.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static List<Mark> marks(ItemStack atlas) {
        if(!isAtlas(atlas))return List.of();
        var data=atlas.get(DataComponents.CUSTOM_DATA);
        if(data==null)return List.of();
        return data.copyTag().read(KEY,MARKS).orElse(List.of());
    }

    /** Only derive a preview from a real saved chart, using the survey desk's own marker validation. */
    public static ItemStack transcribe(ItemStack chart,ItemStack atlas,Level level) {
        if(!isAtlas(atlas))return ItemStack.EMPTY;
        var lead=SurveyTable.lead(chart);
        if(lead==null||!SurveyTable.supported(lead,MapItem.getSavedData(chart,level)))return ItemStack.EMPTY;
        var next=new Mark(lead.ore().id(),lead.x(),lead.z());
        var old=marks(atlas);
        if(old.size()>=LIMIT||old.contains(next))return ItemStack.EMPTY;
        var custom=atlas.get(DataComponents.CUSTOM_DATA);
        if(old.isEmpty()&&custom!=null&&custom.copyTag().contains(KEY))return ItemStack.EMPTY;
        var list=new ArrayList<>(old);
        list.add(next);
        var output=atlas.copyWithCount(1);
        CustomData.update(DataComponents.CUSTOM_DATA,output,tag->tag.store(KEY,MARKS,list));
        return output;
    }

    public static void tooltip(ItemStack stack,List<Component> lines) {
        if(isAtlas(stack)) {
            var marks=marks(stack);
            if(!marks.isEmpty()) {
                lines.add(Component.translatable(TEXT+"chart_count",marks.size(),LIMIT).withStyle(ChatFormatting.GOLD));
                lines.add(Component.translatable(TEXT+"chart_keys").withStyle(ChatFormatting.GRAY));
            } else lines.add(Component.translatable(TEXT+"chart_hint").withStyle(ChatFormatting.GRAY));
        } else if(SurveyTable.lead(stack)!=null) {
            lines.add(Component.translatable(TEXT+"chart_copy").withStyle(ChatFormatting.GRAY));
        }
    }
}
