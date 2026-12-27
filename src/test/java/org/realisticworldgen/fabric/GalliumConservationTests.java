package org.realisticworldgen.fabric;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.FluxSlots;
import static org.junit.jupiter.api.Assertions.*;

/** Standalone JUnit. Exercise the actual call boundary without installing a second mixin.
 * An interrupted operation must return before the flux roll or the discovery ledger.
 * Vanilla placeholders suffice here and keep the test independent of mod item registration. */
class GalliumConservationTests {
    private static Method wrap;

    @BeforeAll static void setup() throws Exception {
        ProspectorTests.setup();
        for (var item : List.of(Items.RAW_IRON, Items.IRON_NUGGET, Items.GOLD_NUGGET)) {
            var h = item.builtInRegistryHolder();
            if (!h.areComponentsBound()) h.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
        wrap = Class.forName("org.realisticworldgen.mixin.BlastByproductMixin").getDeclaredMethod(
                "realisticWorldgen$byproduct", NonNullList.class, ItemStack.class, ItemStack.class,
                Operation.class, AbstractFurnaceBlockEntity.class);
        wrap.setAccessible(true);
    }

    private static final class Kiln extends BlastFurnaceBlockEntity implements SampleBatch.Source {
        Kiln(int count) {
            super(BlockPos.ZERO, Blocks.BLAST_FURNACE.defaultBlockState());
            items = NonNullList.withSize(FluxSlots.SIZE, ItemStack.EMPTY);
            items.set(0, new ItemStack(Items.RAW_IRON, count));
        }

        @Override public SampleBatch realisticWorldgen$batch() {
            throw new AssertionError("An incomplete blast reached the discovery ledger");
        }

        void attempt(Operation<Void> op) throws Exception {
            wrap.invoke(null, items, getItem(0), new ItemStack(Items.IRON_NUGGET), op, this);
        }
    }

    @Test void cancelledAndIncompleteBurnsDoNotCommit() throws Exception {
        for (int n : new int[]{1, 2}) {
            for (int fault = 0; fault < 5; fault++) {
                int kind = fault;
                var k = new Kiln(n);
                int[] calls = {0};
                k.attempt(args -> {
                    calls[0]++;
                    if (kind == 1 || kind >= 3) k.getItem(0).shrink(1);
                    if (kind == 2) k.setItem(2, new ItemStack(Items.IRON_NUGGET));
                    if (kind == 3) k.setItem(2, new ItemStack(Items.GOLD_NUGGET));
                    if (kind == 4) k.setItem(2, new ItemStack(Items.IRON_NUGGET, 2));
                    return null;
                });
                assertEquals(1, calls[0]);
                assertTrue(k.getItem(FluxSlots.BYPRODUCT).isEmpty());
            }
        }
    }

    @Test void failingBurnPropagatesWithoutASecondAttempt() {
        var k = new Kiln(1);
        var failure = new IllegalStateException("abort");
        int[] calls = {0};
        var thrown = assertThrows(InvocationTargetException.class,
                () -> k.attempt(args -> { calls[0]++; throw failure; }));
        assertSame(failure, thrown.getCause());
        assertEquals(1, calls[0]);
        assertEquals(1, k.getItem(0).getCount());
        assertTrue(k.getItem(FluxSlots.BYPRODUCT).isEmpty());
    }
}
