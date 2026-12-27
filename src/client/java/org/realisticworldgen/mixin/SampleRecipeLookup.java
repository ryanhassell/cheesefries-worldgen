package org.realisticworldgen.mixin;

import java.util.Map;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The overlay button only keeps the display ID. Resolve it against the viewer's current book. */
@Mixin(ClientRecipeBook.class)
public interface SampleRecipeLookup {
    @Accessor("known")
    Map<RecipeDisplayId, RecipeDisplayEntry> realistic_worldgen$known();
}
