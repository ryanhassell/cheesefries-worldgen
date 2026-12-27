package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.advancements.predicates.MinMaxBounds;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.ConditionalItemModel;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.item.crafting.BookCloningRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

final class GuideCoverModelsTests {
    private static final Identifier BOOK = Identifier.parse("minecraft:written_book");

    @BeforeAll static void prepare() { ProspectorGuideTests.setup(); }

    private static ClientItem stock() {
        return new ClientItem(new CuboidItemModelWrapper.Unbaked(BOOK.withPrefix("item/"),
                Optional.empty(), List.of()), ClientItem.Properties.DEFAULT);
    }

    private static ConditionalItemModel.Unbaked choice() {
        return assertInstanceOf(ConditionalItemModel.Unbaked.class, GuideCoverModels.extend(BOOK, stock()).model());
    }

    @Test void hooksOnlyStockWrittenBookAndKeepsTheOriginalFallback() throws Exception {
        var base = stock();
        var changed = GuideCoverModels.extend(BOOK, base);
        var pick = assertInstanceOf(ConditionalItemModel.Unbaked.class, changed.model());
        assertSame(base.model(), pick.onFalse());
        assertSame(base.properties(), changed.properties());
        assertSame(base.registrySwapper(), changed.registrySwapper());
        assertSame(changed, GuideCoverModels.extend(BOOK, changed));
        assertSame(base, GuideCoverModels.extend(Identifier.parse("other:written_book"), base));
        assertSame(base, GuideCoverModels.extend(Identifier.parse("minecraft:book"), base));
        var guide = add(ProspectorGuide.Entry.IRON, plain());
        guide.set(DataComponents.ITEM_MODEL, Identifier.parse("pack:diary"));
        assertSame(base, GuideCoverModels.extend(guide.get(DataComponents.ITEM_MODEL), base));
        assertNotNull(GuideFolio.open(guide));
        var custom = new ClientItem(new CuboidItemModelWrapper.Unbaked(Identifier.parse("pack:item/diary"),
                Optional.empty(), List.of()), ClientItem.Properties.DEFAULT);
        assertSame(custom, GuideCoverModels.extend(BOOK, custom));

        var models = new ArrayList<Identifier>();
        pick.resolveDependencies(models::add);
        var cover = Identifier.parse("realistic_worldgen:item/prospector_guide");
        assertEquals(Set.of(cover, BOOK.withPrefix("item/")), Set.copyOf(models));
        var resources = Path.of("src/main/resources");
        var item = JsonParser.parseString(Files.readString(resources.resolve("assets/realistic_worldgen/models/"
                + cover.getPath() + ".json"))).getAsJsonObject();
        var sprite = Identifier.parse(item.getAsJsonObject("textures").get("layer0").getAsString());
        assertNotNull(getClass().getResource("/assets/" + sprite.getNamespace() + "/textures/" + sprite.getPath() + ".png"));
        var client = JsonParser.parseString(Files.readString(resources.resolve("fabric.mod.json"))).getAsJsonObject()
                .getAsJsonObject("entrypoints").getAsJsonArray("client");
        assertTrue(client.asList().stream().anyMatch(id -> id.getAsString().equals(GuideCoverModels.class.getName())));
    }

    @Test void vanillaDispatchFollowsExistingCopiesInGuiHandsFramesAndDropsWithoutWriting() {
        var old = add(ProspectorGuide.Entry.COAL, plain());
        old.set(DataComponents.CUSTOM_NAME, Component.literal("Loaned notebook"));
        // The standalone bootstrap binds only COMMON_ITEM_COMPONENTS. Reproduce the stock model id.
        old.set(DataComponents.ITEM_MODEL, BOOK);
        var recipe = new BookCloningRecipe(Ingredient.of(Items.WRITTEN_BOOK), Ingredient.of(Items.WRITABLE_BOOK),
                MinMaxBounds.Ints.between(0, 1), new ItemStackTemplate(Items.WRITTEN_BOOK));
        var copy = old;
        for (int generation = 1; generation <= 2; generation++) {
            var input = CraftingInput.of(2, 1, List.of(copy, new ItemStack(Items.WRITABLE_BOOK)));
            assertTrue(recipe.matches(input, null));
            copy = reload(recipe.assemble(input));
            assertEquals(generation, copy.get(DataComponents.WRITTEN_BOOK_CONTENT).generation());
            assertEquals(BOOK, copy.get(DataComponents.ITEM_MODEL));
            assertNotNull(GuideFolio.open(copy));
        }
        assertEquals(0, old.get(DataComponents.WRITTEN_BOOK_CONTENT).generation());
        var before = copy.copy();
        var seen = new ArrayList<Boolean>();
        var model = new ConditionalItemModel(choice().property(),
                (s, i, m, c, l, o, n) -> seen.add(true), (s, i, m, c, l, o, n) -> seen.add(false));
        var named = new ItemStack(Items.WRITTEN_BOOK);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Prospector's Guide"));
        var updated = reload(GuideDiscoveries.merge(copy, Set.of("kyanite")));
        for (var context : List.of(ItemDisplayContext.GUI, ItemDisplayContext.GROUND,
                ItemDisplayContext.FIXED, ItemDisplayContext.ON_SHELF,
                ItemDisplayContext.FIRST_PERSON_LEFT_HAND, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                ItemDisplayContext.THIRD_PERSON_LEFT_HAND, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND)) {
            seen.clear();
            for (var stack : List.of(copy, named, updated, plain(), copy.copyWithCount(2), copy)) {
                model.update(new ItemStackRenderState(), stack, null, context, null, null, 0);
            }
            assertEquals(List.of(true, false, true, false, false, true), seen, context.name());
        }
        assertTrue(ItemStack.matches(before, copy));
        assertTrue(copy.is(Items.WRITTEN_BOOK));
        assertEquals(before.get(DataComponents.ITEM_MODEL), updated.get(DataComponents.ITEM_MODEL));
        assertEquals(2, updated.get(DataComponents.WRITTEN_BOOK_CONTENT).generation());
        assertEquals("Loaned notebook", updated.get(DataComponents.CUSTOM_NAME).getString());
        assertEquals(1, GuideFolio.open(copy).minerals().size());
        assertEquals(2, GuideFolio.open(updated).minerals().size());
        assertEquals(0, GuideFolio.open(updated).compared());
    }

    @Test void validationTracksBothComponentsAndRejectsAlteredOrUnmarkedPages() {
        var pick = choice().property();
        var guide = reload(GuideDiscoveries.merge(plain(), SampleCatalog.ids()));
        var data = guide.get(DataComponents.CUSTOM_DATA);
        var pages = guide.get(DataComponents.WRITTEN_BOOK_CONTENT);
        assertTrue(pick.get(guide, null, null, 0, ItemDisplayContext.GUI));
        var changed = guide.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, changed,
                n -> n.getCompoundOrEmpty(ProspectorGuide.TAG).putBoolean("future", true));
        assertFalse(pick.get(changed, null, null, 0, ItemDisplayContext.GUI));
        assertTrue(pick.get(guide, null, null, 0, ItemDisplayContext.GUI));
        guide.remove(DataComponents.CUSTOM_DATA);
        assertFalse(pick.get(guide, null, null, 0, ItemDisplayContext.GUI));
        guide.set(DataComponents.CUSTOM_DATA, data);
        guide.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(pages.title(), pages.author(),
                pages.generation(), List.of(Filterable.passThrough(Component.literal("Private text"))), true));
        assertFalse(pick.get(guide, null, null, 0, ItemDisplayContext.GUI));
        assertNull(GuideFolio.open(guide));
        guide.remove(DataComponents.WRITTEN_BOOK_CONTENT);
        assertFalse(pick.get(guide, null, null, 0, ItemDisplayContext.GUI));
        guide.set(DataComponents.WRITTEN_BOOK_CONTENT, pages);
        assertTrue(pick.get(guide, null, null, 0, ItemDisplayContext.GUI));
        assertEquals(SampleCatalog.ids().size(), GuideFolio.open(guide).minerals().size());
    }
}
