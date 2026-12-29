package org.realisticworldgen.fabric;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.fabric.bird.BirdNestBlock;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class OreTooltips {
    private OreTooltips() {}

    public static final String KEY_PREFIX="tooltip."+RealisticWorldgen.ID+".ore.";

    private static boolean isOre(Block block) {
        return HostOreContent.oreOf(block)!=null||HostOreContent.isModOre(block)||PeridotContent.isOre(block)||block==Blocks.NETHER_GOLD_ORE||block==Blocks.NETHER_QUARTZ_ORE;
    }

    /** The lang key of an item's line, or null when the item carries none (every item that is not an ore block's). */
    public static String keyOf(Item item) {
        return keyForBlock(Block.byItem(item));
    }

    static String keyForBlock(Block block) {
        if(block==Blocks.AIR||!isOre(block)) return null;
        return KEY_PREFIX+BuiltInRegistries.BLOCK.getKey(block).getPath();
    }

    /** Every block with a line, by id, in registry order: the table the tests read. */
    public static Map<String,String> all() {
        var out=new LinkedHashMap<String,String>();
        for(Block block:BuiltInRegistries.BLOCK) {
            if(block==Blocks.AIR||!isOre(block)) continue;
            var id=BuiltInRegistries.BLOCK.getKey(block);
            out.put(id.toString(),KEY_PREFIX+id.getPath());
        }
        return out;
    }

    /** Puts the ore's line directly under the name (index 1), gray. Fabric's event hands over vanilla's returned list unguarded, and
     *  on a hidden tooltip ({@code TooltipDisplay.hideTooltip()}, not creative) that list is the immutable {@code List.of()}, so such a
     *  stack is left alone. The event runs after vanilla has added enchantments and detail lines, so the line is inserted, not appended. */
    public static void insert(ItemStack stack,List<Component> lines) {
        if(stack.isEmpty()||lines.isEmpty()) return;
        if(stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY,TooltipDisplay.DEFAULT).hideTooltip()) return;
        var item=stack.getItem();
        if(item==NewOreItems.PLATINUM_INGOT)
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.platinum_plating").withStyle(ChatFormatting.GRAY));
        if(PlatinumPlating.plated(stack))
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.platinum_plated").withStyle(ChatFormatting.GRAY));
        if(StainlessRecipe.stainless(stack)) {
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.stainless").withStyle(ChatFormatting.GRAY));
            return;
        }
        if(item==LeadContent.BOOTS) {
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.lead_boots").withStyle(ChatFormatting.GRAY));
            lines.add(2,Component.translatable("tooltip.realistic_worldgen.lead_boots.sink").withStyle(ChatFormatting.GOLD));
            return;
        }
        if(item==Items.FILLED_MAP) {
            SurveyNotes.tooltip(stack,lines);
            return;
        }
        if(item==GoldPanContent.GOLD_FLAKE||item==NewOreItems.SILVER_NUGGET)
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.compare_fleck").withStyle(ChatFormatting.GRAY));
        if(item==Items.BRICK) {
            StreakTesting.tooltip(stack,lines);
            return;
        }
        if(item instanceof BlockItem block&&block.getBlock()==ProspectorContent.TABLE) {
            lines.add(1,ProspectorGuide.text("table").copy().withStyle(ChatFormatting.GRAY));
            lines.add(2,ProspectorGuide.text("book").copy().withStyle(ChatFormatting.GRAY));
            return;
        }
        // Saved survey data stays on the tool. Inspection feedback is visual only.
        if(item==GoldPanContent.HAND_LENS) return;
        if(item==GoldPanContent.GOLD_PAN) {
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.gold_pan.use").withStyle(ChatFormatting.GRAY));
            lines.add(2,Component.translatable("tooltip.realistic_worldgen.gold_pan.bed").withStyle(ChatFormatting.GRAY));
            PlatinumCheck.tooltip(stack,lines);
            return;
        }
        var block=Block.byItem(item);
        var key=GossanContent.hint(block);
        if(block instanceof BirdNestBlock) key="tooltip.realistic_worldgen.bird_nest";
        if(block instanceof TreeHollowBlock) key="tooltip.realistic_worldgen.tree_hollow";
        if(block==WorldgenContent.QUARTZ_PEBBLE_SAND) key="tooltip.realistic_worldgen.beach_pebbles";
        if(block==WorldgenContent.HALITE) key="tooltip.realistic_worldgen.salt_ledge";
        if(SpringStrike.rock(block)) key="tooltip.realistic_worldgen.spring_strike";
        if(item==Items.RED_SAND) key="tooltip.realistic_worldgen.ochre_stream";
        if(item==NewOreItems.RAW_CHROMITE) key="tooltip.realistic_worldgen.raw_chromite";
        if(item==NewOreItems.CHROMIUM_NUGGET) key="tooltip.realistic_worldgen.chromium_nugget";
        if(item==NewOreItems.CHROMIUM_INGOT) key="tooltip.realistic_worldgen.chromium_ingot";
        if(item==NewOreItems.RAW_URANIUM) key="tooltip.realistic_worldgen.prospect.raw_uranium";
        if(item==GoldPanContent.GOLD_FLAKE) key="tooltip.realistic_worldgen.gold_flake";
        if(item==GoldPanContent.BLACK_SAND_PINCH) key="tooltip.realistic_worldgen.black_sand_pinch";
        if(item==SilverContent.SWORD||item==SilverContent.ARROW) {
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.silver_mark").withStyle(ChatFormatting.GRAY));
            lines.add(2,Component.translatable("tooltip.realistic_worldgen.silver_followup").withStyle(ChatFormatting.GRAY));
            return;
        }
        if(item==NewOreItems.OPAL) key="tooltip.realistic_worldgen.opal.brew";
        if(item==NewOreItems.FLUORITE) key="tooltip.realistic_worldgen.fluorite.brew";
        if(item==NewOreItems.RUBY) key="tooltip.realistic_worldgen.ruby.brew";
        if(item==NewOreItems.GARNET) {
            lines.add(1,Component.translatable("tooltip.realistic_worldgen.garnet.pipe").withStyle(ChatFormatting.GRAY));
            lines.add(2,Component.translatable("tooltip.realistic_worldgen.garnet.gravel").withStyle(ChatFormatting.GRAY));
            return;
        }
        if(block instanceof GildedBlock) key="tooltip.realistic_worldgen.gilded";
        if(key==null) key=IndicatorFlowers.hint(block);
        if(key==null) key=keyOf(item);
        if(ProspectorGuide.specimen(stack)!=null)
            lines.add(1,ProspectorGuide.text("show_find").copy().withStyle(ChatFormatting.GRAY));
        if(key==null) return;
        lines.add(1,Component.translatable(key).withStyle(ChatFormatting.GRAY));
    }
}
