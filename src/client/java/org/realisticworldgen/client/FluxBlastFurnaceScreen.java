package org.realisticworldgen.client;

import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.SearchRecipeBookCategory;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeBookCategories;
import org.realisticworldgen.fabric.FluxBlastFurnaceMenu;
import org.realisticworldgen.fabric.SampleKnowledge;
import org.realisticworldgen.planet.FluxSlots;

/** NO-19. Vanilla's blast furnace screen on the mod's own menu: the same recipe book tabs, progress sprites and filter
 *  text (vanilla's constants are private, so they are written out again from {@code BlastFurnaceScreen}'s static block),
 *  and the mod's background, which is vanilla's with two more slot frames (the flux beside the input, the by-product under
 *  the result). The hints in the empty slots are sprites the menu's slots name. */
public class FluxBlastFurnaceScreen extends AbstractFurnaceScreen<FluxBlastFurnaceMenu> {
    private static final Identifier LIT_PROGRESS=Identifier.withDefaultNamespace("container/blast_furnace/lit_progress");
    private static final Identifier BURN_PROGRESS=Identifier.withDefaultNamespace("container/blast_furnace/burn_progress");
    public static final Identifier TEXTURE=Identifier.fromNamespaceAndPath("realistic_worldgen","textures/gui/container/flux_blast_furnace.png");
    private static final Component FILTER=Component.translatable("gui.recipebook.toggleRecipes.blastable");
    private static final List<RecipeBookComponent.TabInfo> TABS=List.of(
            new RecipeBookComponent.TabInfo(SearchRecipeBookCategory.BLAST_FURNACE),
            new RecipeBookComponent.TabInfo(Items.REDSTONE_ORE,RecipeBookCategories.BLAST_FURNACE_BLOCKS),
            new RecipeBookComponent.TabInfo(Items.IRON_SHOVEL,Items.GOLDEN_LEGGINGS,RecipeBookCategories.BLAST_FURNACE_MISC));

    public FluxBlastFurnaceScreen(FluxBlastFurnaceMenu menu,Inventory inventory,Component title) {
        super(menu,inventory,title,FILTER,TEXTURE,LIT_PROGRESS,BURN_PROGRESS,TABS);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
        var hovered = getHoveredSlot(); // Also respects a narrow recipe book covering the menu.
        if (hovered == null) return;
        var slot = hovered.slot();
        if (slot.index != FluxSlots.MENU_FLUX && slot.index != FluxSlots.MENU_BYPRODUCT) return;
        var output = menu.getSlot(FluxSlots.MENU_BYPRODUCT).getItem();
        String key = Hints.key(slot.index, slot.hasItem(), !menu.getCarried().isEmpty(),
                !output.isEmpty() && output.getCount() >= output.getMaxStackSize(), SampleKnowledge.known(minecraft.player));
        if (key != null) {
            var lines = font.split(Component.translatable(key), Math.max(1, Math.min(200, width - 24)));
            g.setTooltipForNextFrame(font, lines, g.mouseX(), g.mouseY());
        }
    }

    /** Never classify an input or predict a hidden result. Only the reader's own discoveries can name the flux. */
    static final class Hints {
        static String key(int index, boolean occupied, boolean carrying, boolean full, Set<String> known) {
            if (occupied || carrying) return null;
            if (index == FluxSlots.MENU_BYPRODUCT) return "gui.realistic_worldgen.blast.byproduct";
            if (index != FluxSlots.MENU_FLUX) return null;
            if (full) return "gui.realistic_worldgen.blast.full";
            return known.contains("fluorite") ? "gui.realistic_worldgen.blast.fluorite" : "gui.realistic_worldgen.blast.flux";
        }
    }
}
