package org.realisticworldgen.client;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.OreTooltips;
import org.realisticworldgen.fabric.SampleKnowledge;
import static org.junit.jupiter.api.Assertions.*;

class SampleDisplayTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.EMERALD, Items.AMETHYST_SHARD)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void normalAdvancedAndCreativeMasksLeaveEveryNameAndComponentIntact() {
        // Stand-in for an already classified result, vanilla bootstrap has no custom items.
        var sample = new ItemStack(Items.AMETHYST_SHARD, 3);
        var custom = Component.literal("realistic_worldgen:raw_tin");
        sample.set(DataComponents.CUSTOM_NAME, custom);
        var before = sample.copy();
        for (var flag : List.of(TooltipFlag.Default.NORMAL, TooltipFlag.Default.ADVANCED,
                TooltipFlag.Default.NORMAL.asCreative(), TooltipFlag.Default.ADVANCED.asCreative())) {
            assertEquals(List.of(Component.translatable("item.realistic_worldgen.unidentified_sample"),
                            Component.translatable("tooltip.realistic_worldgen.unidentified_sample").withStyle(net.minecraft.ChatFormatting.GRAY)),
                    SampleDisplay.lines(sample, flag));
            assertEquals(custom, sample.getHoverName());
            assertEquals(before.getItemName(), sample.getItemName());
            assertTrue(ItemStack.matches(before, sample));
        }
        sample.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(false, true, new LinkedHashSet<>()));
        assertTrue(SampleDisplay.lines(sample, TooltipFlag.ADVANCED).isEmpty());
        assertEquals(SampleDisplay.unidentifiedLines(), SampleDisplay.lines(sample, TooltipFlag.Default.NORMAL.asCreative()));
    }

    @Test void privateSearchDoesNotMutateTheIndexOrLearnFromAnotherReader() {
        var sample = new ItemStack(Items.AMETHYST_SHARD);
        var ordinary = new ItemStack(Items.EMERALD);
        assertFalse(SampleKnowledge.unknown(null, ordinary));
        assertFalse(SampleKnowledge.unknown(null, ItemStack.EMPTY));
        var catalogue = List.of(sample, ordinary);
        var result = List.of(sample);
        Predicate<ItemStack> first = s -> s == sample, second = s -> false;
        assertEquals(List.of(), SampleDisplay.search(result, catalogue, "#c:gems/ruby", first));
        assertEquals(result, SampleDisplay.search(result, catalogue, "#c:gems/ruby", second));
        assertEquals(List.of(), SampleDisplay.search(result, catalogue, "realistic_worldgen:ruby", first));
        assertEquals(result, SampleDisplay.search(List.of(), catalogue, SampleDisplay.label().getString(), first));
        assertEquals(List.of(ordinary), SampleDisplay.search(catalogue, catalogue, "gem", first));
        assertEquals(List.of(sample, ordinary), catalogue);
        assertEquals(List.of(sample), result);
    }

    @Test void mixedRecipeGroupStillMatchesItsOrdinaryResult() {
        var sample = new ItemStack(Items.AMETHYST_SHARD);
        var ordinary = new ItemStack(Items.EMERALD);
        var group = List.of(sample, ordinary);
        assertFalse(SampleDisplay.matches(group, "minecraft:amethyst_shard", Item.TooltipContext.EMPTY, s -> s == sample));
        assertTrue(SampleDisplay.matches(group, "minecraft:emerald", Item.TooltipContext.EMPTY, s -> s == sample));
        assertTrue(SampleDisplay.matches(group, "minecraft:amethyst_shard", Item.TooltipContext.EMPTY, s -> false));
    }

    @Test void lensReadoutIsDisconnectedAndQueriesRemainOrdinary() throws Exception {
        try (var bytes = OreTooltips.class.getResourceAsStream("OreTooltips.class")) {
            var insert = ClassFile.of().parse(bytes.readAllBytes()).methods().stream()
                    .filter(m -> m.methodName().equalsString("insert")).findFirst().orElseThrow();
            for (var op : insert.code().orElseThrow()) if (op instanceof InvokeInstruction call)
                assertFalse(call.owner().asInternalName().endsWith("/FieldSurvey") && call.name().equalsString("tooltip"));
        }
        assertEquals("minecraft:emerald", Items.EMERALD.builtInRegistryHolder().unwrapKey().orElseThrow().identifier().toString());
    }
}
