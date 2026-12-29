package org.realisticworldgen.client;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SampleTrimPreviewTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.DIAMOND_HELMET, Items.AMETHYST_SHARD)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static Holder<TrimPattern> pattern(String name) {
        return Holder.direct(new TrimPattern(Identifier.parse(name), Component.literal(name), false));
    }

    private static ItemStack additive(String name) {
        var stack = new ItemStack(Items.AMETHYST_SHARD);
        var material = new TrimMaterial(Identifier.parse(name), Component.literal(name));
        stack.set(DataComponents.PROVIDES_TRIM_MATERIAL, Holder.direct(material));
        return stack;
    }

    private static boolean masked(ItemStack hovered, ItemStack output, ItemStack base, ItemStack ingredient) {
        var trim = hovered.get(DataComponents.TRIM);
        assertNotNull(trim);
        return SampleDisplay.hiddenTrimPreview(trim, hovered.getComponents(), output, base, ingredient, s -> true);
    }

    @Test void onlyTheLiveResultForThisViewersUnknownAdditionIsAnonymous() {
        checkPreview("realistic_worldgen:tourmaline");
        checkPreview("realistic_worldgen:ruby");
        checkPreview("realistic_worldgen:sapphire");
        checkPreview("realistic_worldgen:jade");
        checkPreview("realistic_worldgen:opal");
        checkPreview("realistic_worldgen:fluorite");
    }

    @Test void replacingRubyWithUnknownSapphireMasksOnlyTheNewMaterial() {
        var ruby = additive("realistic_worldgen:ruby");
        var sapphire = additive("realistic_worldgen:sapphire");
        var coast = pattern("coast");
        var base = SmithingTrimRecipe.applyTrim(new ItemStack(Items.DIAMOND_HELMET), ruby, coast);
        var output = SmithingTrimRecipe.applyTrim(base, sapphire, coast);
        var trim = output.get(DataComponents.TRIM);
        assertNotNull(trim);
        assertTrue(SampleDisplay.hiddenTrimPreview(trim, output.getComponents(), output, base, sapphire,
                addition -> addition == sapphire));
        assertFalse(masked(base, output, base, sapphire));
        assertFalse(masked(output, output, base, ruby));
        assertFalse(SampleDisplay.hiddenTrimPreview(trim, output.getComponents(), output, base, sapphire,
                addition -> addition == ruby));
        assertEquals(ruby.get(DataComponents.PROVIDES_TRIM_MATERIAL), base.get(DataComponents.TRIM).material());
        assertEquals(sapphire.get(DataComponents.PROVIDES_TRIM_MATERIAL), trim.material());
    }

    @Test void switchingGemsAtTheTableConsultsOnlyTheCurrentAddition() {
        var jade = additive("realistic_worldgen:jade");
        var opal = additive("realistic_worldgen:opal");
        var coast = pattern("coast");
        var armor = new ItemStack(Items.DIAMOND_HELMET);
        var first = SmithingTrimRecipe.applyTrim(armor, jade, coast);
        var second = SmithingTrimRecipe.applyTrim(armor, opal, coast);
        assertTrue(masked(first, first, armor, jade));
        assertFalse(masked(first, second, armor, opal));
        assertFalse(masked(second, second, armor, jade));
        assertTrue(masked(second, second, armor, opal));
        assertFalse(armor.has(DataComponents.TRIM));
    }

    private static void checkPreview(String material) {
        var armor = new ItemStack(Items.DIAMOND_HELMET);
        var gem = additive(material);
        var output = SmithingTrimRecipe.applyTrim(armor, gem, pattern("coast"));
        var copy = output.copy();
        var before = gem.copy();
        ArmorTrim trim = output.get(DataComponents.TRIM);
        assertNotNull(trim);
        assertSame(trim, copy.get(DataComponents.TRIM));
        assertNotSame(output.getComponents(), copy.getComponents());
        for (var flag : List.of(TooltipFlag.NORMAL, TooltipFlag.ADVANCED)) {
            var called = new AtomicBoolean();
            output.addToTooltip(DataComponents.TRIM, supplied -> (context, lines, mode, source) -> {
                assertSame(trim, supplied);
                assertSame(output.getComponents(), source);
                assertTrue(SampleDisplay.hiddenTrimPreview(supplied, source, output, armor, gem, s -> true));
                assertFalse(SampleDisplay.hiddenTrimPreview(supplied, source, copy, armor, gem, s -> true));
                assertFalse(called.getAndSet(true));
            }, Item.TooltipContext.EMPTY, TooltipDisplay.DEFAULT, line -> fail(), flag);
            assertTrue(called.get());
        }
        assertTrue(masked(output, output, armor, gem));
        assertFalse(SampleDisplay.hiddenTrimPreview(trim, output.getComponents(), output, armor, gem, s -> false));
        assertTrue(masked(output, output, armor, gem));
        assertFalse(masked(copy, output, armor, gem));
        assertFalse(masked(output, copy, armor, gem));
        assertFalse(masked(output, ItemStack.EMPTY, armor, gem));
        assertFalse(masked(output, output, armor, ItemStack.EMPTY));
        assertFalse(masked(output, output, armor, additive("realistic_worldgen:topaz")));
        assertFalse(masked(output, output, armor, new ItemStack(Items.AMETHYST_SHARD)));
        assertTrue(ItemStack.matches(output, copy));
        assertTrue(ItemStack.matches(gem, before));
        assertFalse(armor.has(DataComponents.TRIM));
        assertEquals(Component.literal(material), trim.material().value().description());
    }

    @Test void untouchedLegacyTrimStaysVisibleAndOnlyTheReplacementCanBeMasked() {
        var armor = new ItemStack(Items.DIAMOND_HELMET);
        var old = additive("realistic_worldgen:apatite");
        var original = SmithingTrimRecipe.applyTrim(armor, old, pattern("coast"));
        var unchanged = original.copy();
        assertFalse(masked(unchanged, unchanged, original, old));
        assertFalse(masked(original, unchanged, original, old));
        var newer = additive("realistic_worldgen:kyanite");
        var proposed = SmithingTrimRecipe.applyTrim(original, newer, pattern("dune"));
        assertTrue(masked(proposed, proposed, original, newer));
        assertFalse(masked(original, proposed, original, newer));
        assertFalse(masked(proposed, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY));
        assertTrue(ItemStack.matches(original, unchanged));
        assertEquals(Component.literal("realistic_worldgen:apatite"),
                original.get(DataComponents.TRIM).material().value().description());
    }
}
