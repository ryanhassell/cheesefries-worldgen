package org.realisticworldgen.client;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.SampleKnowledge;
import static org.junit.jupiter.api.Assertions.*;

class SampleContainerTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.SHULKER_BOX, Items.GOLD_NUGGET, Items.IRON_NUGGET, Items.CARROT)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void oneBoxKeepsCountsAndNamesWhileItsReaderChanges() {
        var box = new ItemStack(Items.SHULKER_BOX);
        var named = new ItemStack(Items.GOLD_NUGGET, 7);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Gold from the river"));
        var contents = ItemContainerContents.fromItems(List.of(named, ItemStack.EMPTY,
                new ItemStack(Items.IRON_NUGGET, 2), new ItemStack(Items.CARROT)));
        box.set(DataComponents.CONTAINER, contents);
        var before = box.copy();
        var items = contents.nonEmptyItemCopyStream().toList();
        assertFalse(SampleKnowledge.unknown(null, box));
        assertFalse(SampleDisplay.hiddenInContainer(items.getFirst()));
        SampleDisplay.withContainerReader(s -> SampleKnowledge.unknown(null, s), () -> {
            assertTrue(SampleDisplay.hiddenInContainer(items.getFirst()));
            assertTrue(SampleDisplay.hiddenInContainer(items.get(1)));
            assertFalse(SampleDisplay.hiddenInContainer(items.getLast()));
        });
        SampleDisplay.withContainerReader(s -> s.is(Items.IRON_NUGGET), () -> {
            assertFalse(SampleDisplay.hiddenInContainer(items.getFirst()));
            assertTrue(SampleDisplay.hiddenInContainer(items.get(1)));
        });
        assertFalse(SampleDisplay.hiddenInContainer(items.get(1)));
        assertEquals(named.getHoverName(), items.getFirst().getHoverName());
        assertEquals(List.of(7, 2, 1), items.stream().map(ItemStack::getCount).toList());
        assertTrue(ItemStack.matches(before, box));
    }

    @Test void interruptedTooltipCannotLeakReaderIntoAnIndexQuery() {
        assertThrows(IllegalStateException.class, () -> SampleDisplay.withContainerReader(s -> true, () -> {
            throw new IllegalStateException();
        }));
        assertFalse(SampleDisplay.hiddenInContainer(new ItemStack(Items.GOLD_NUGGET)));
    }

    @Test void vanillaStillBuildsContainerLinesOutsideTheChildTooltip() throws Exception {
        assertEquals(1, calls(ItemStack.class, "getTooltipLines", "addDetailsToTooltip"));
        assertEquals(1, calls(ItemContainerContents.class, "addToTooltip", "getHoverName"));
    }

    private static int calls(Class<?> owner, String method, String target) throws Exception {
        try (var bytes = owner.getResourceAsStream(owner.getSimpleName() + ".class")) {
            var member = ClassFile.of().parse(bytes.readAllBytes()).methods().stream()
                    .filter(m -> m.methodName().equalsString(method)).findFirst().orElseThrow();
            int calls = 0;
            for (var op : member.code().orElseThrow())
                if (op instanceof InvokeInstruction i && i.owner().asInternalName().equals("net/minecraft/world/item/ItemStack")
                        && i.name().equalsString(target)) calls++;
            return calls;
        }
    }
}
