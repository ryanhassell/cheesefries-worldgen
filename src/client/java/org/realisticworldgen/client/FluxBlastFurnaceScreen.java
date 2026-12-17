package org.realisticworldgen.client;

import java.util.List;
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.SearchRecipeBookCategory;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeBookCategories;
import org.realisticworldgen.fabric.FluxBlastFurnaceMenu;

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
}
