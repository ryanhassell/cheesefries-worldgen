package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SavedSampleBatchTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.IRON_NUGGET, Items.IRON_INGOT, Items.STONE)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static CompoundTag save(SampleBatch batch, ItemStack slot, boolean blast) {
        var data = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
        batch.save(data, slot, blast);
        return data.buildResult();
    }

    private static SampleBatch load(CompoundTag tag, ItemStack result, boolean blast) {
        var batch = new SampleBatch();
        // Even a reused batch must forget its prior proof before reading an absent or invalid tag.
        batch.finished(result, 0, "raw_bauxite", "fluorite");
        var input = TagValueInput.create(ProblemReporter.DISCARDING, HolderLookup.Provider.create(Stream.empty()), tag);
        batch.load(input, result, blast);
        return batch;
    }

    private static void rejected(CompoundTag tag, ItemStack result, boolean blast) {
        var loaded = load(tag, result, blast);
        assertFalse(loaded.owns(result));
        assertNull(loaded.sample(64));
        assertNull(loaded.flux(64));
        assertTrue(save(loaded, result, blast).isEmpty());
    }

    @Test void waitingResultsRebindOnlyToTheLoadedObjectWithoutStackChanges() {
        var result = new ItemStack(Items.IRON_INGOT, 2);
        var saved = new SampleBatch();
        saved.finished(result, 0, "iron", null);
        var next = result.copy();
        var tag = save(saved, result, false);
        assertEquals(1, tag.size());
        var loaded = load(tag, next, false);
        assertTrue(loaded.owns(next));
        assertFalse(loaded.owns(result));
        assertFalse(loaded.owns(next.copy()));
        assertEquals("iron", loaded.sample(1));
        assertNull(loaded.flux(2));
        assertEquals(tag, save(loaded, next, false));
        assertTrue(ItemStack.matches(result, next));
        assertTrue(next.getComponentsPatch().isEmpty());
        assertTrue(save(loaded, next.copy(), false).isEmpty());
        rejected(tag, result.copy(), true);
        assertFalse(SampleBatch.matches("ilmenite", "minecraft:white_dye", true, true));
        assertFalse(SampleBatch.matches("", "minecraft:stone", true, true));
        assertFalse(SampleBatch.matches("", "minecraft:iron_ingot", true, false));
    }

    @Test void ambiguousNuggetsAndSpentFluxKeepIndependentConservativeBounds() {
        var pile = new ItemStack(Items.IRON_NUGGET);
        var batch = new SampleBatch();
        batch.finished(pile, 0, "raw_chromite", "fluorite");
        pile.grow(1);
        batch.finished(pile, 1, "raw_bauxite", null);
        var next = pile.copy();
        var loaded = load(save(batch, pile, true), next, true);
        assertNull(loaded.sample(1));
        assertNull(loaded.flux(1));
        assertEquals("raw_bauxite", loaded.sample(2));
        assertEquals("fluorite", loaded.flux(2));
        next.shrink(1); // A hopper may have taken either nugget.
        assertTrue(save(loaded, next, true).isEmpty());
        next.grow(1);
        loaded.finished(next, 1, "raw_bauxite", null);
        var again = load(save(loaded, next, true), next.copy(), true);
        assertNull(again.sample(1));
        assertEquals("raw_bauxite", again.sample(2));
        assertNull(again.flux(2));
    }

    @Test void ordinaryRecyclingDoesNotEraseOrMultiplyEvidence() {
        for (String key : List.of("raw_bauxite", "raw_chromite")) {
            var pile = new ItemStack(Items.IRON_NUGGET);
            var batch = new SampleBatch();
            batch.finished(pile, 0, key, null);
            for (int previous = 1; previous <= 2; previous++) {
                pile.grow(1);
                batch.finished(pile, previous, null, null);
            }
            var saved = save(batch, pile, true);
            var next = pile.copy();
            var loaded = load(saved, next, true);
            assertEquals(key, loaded.sample(3));
            assertNull(loaded.sample(2), "Both could be ordinary salvage");
            assertNull(loaded.flux(3));
            assertEquals(saved, save(loaded, next, true));

            next.shrink(1); // A hopper may have removed the one informative unit.
            assertTrue(save(loaded, next, true).isEmpty());
            next.grow(1);
            loaded.finished(next, 2, null, null);
            assertFalse(loaded.owns(next));
            assertNull(loaded.sample(3));
            assertTrue(save(loaded, next, true).isEmpty());
        }
    }

    @Test void hopperRemovalNeverRestoresAnEmptyResultOrAttributesVanillaInputs() {
        var pile = new ItemStack(Items.IRON_INGOT, 2);
        var batch = new SampleBatch();
        batch.finished(pile, 0, null, "fluorite");
        pile.shrink(1);
        var loaded = load(save(batch, pile, true), pile.copy(), true);
        assertNull(loaded.sample(1));
        assertEquals("fluorite", loaded.flux(1));
        pile.shrink(1);
        assertTrue(save(batch, pile, true).isEmpty());
        assertTrue(save(batch, ItemStack.EMPTY, true).isEmpty());
        var ordinary = new ItemStack(Items.IRON_INGOT);
        batch.finished(ordinary, 0, null, null);
        assertTrue(save(batch, ordinary, false).isEmpty());
    }

    @Test void changedContentsLegacyInputAndUnrecognisedPairsRemainUnproven() {
        var pile = new ItemStack(Items.IRON_NUGGET);
        var batch = new SampleBatch();
        batch.finished(pile, 0, "raw_chromite", null);
        var tag = save(batch, pile, true);
        rejected(new CompoundTag(), pile.copy(), true);
        rejected(tag, ItemStack.EMPTY, true);
        rejected(tag, new ItemStack(Items.IRON_INGOT), true);
        rejected(tag, new ItemStack(Items.IRON_NUGGET, 2), true);
        var renamed = pile.copy();
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("Different"));
        rejected(tag, renamed, true);
        pile.grow(1);
        assertTrue(save(batch, pile, true).isEmpty());
        batch.collect(null, pile, 1, false);
        assertFalse(batch.owns(pile), "unexplained growth must invalidate proof");
        batch.finished(renamed, 0, "raw_chromite", null);
        assertTrue(save(batch, renamed, true).isEmpty());
        var unrelated = new ItemStack(Items.STONE);
        batch.finished(unrelated, 0, "raw_chromite", null);
        assertTrue(save(batch, unrelated, true).isEmpty());
    }

    @Test void malformedOrIncompatibleDataCannotCreateOrCarryOverEvidence() {
        var result = new ItemStack(Items.IRON_NUGGET);
        var batch = new SampleBatch();
        batch.finished(result, 0, "raw_chromite", null);
        var tag = save(batch, result, true);
        for (Consumer<CompoundTag> corrupt : List.<Consumer<CompoundTag>>of(
                t -> t.remove("item"), t -> t.putString("item", "minecraft:stone"),
                t -> t.putString("sample", "ruby"), t -> t.putString("sample", "obsolete"),
                t -> t.putString("type", "smelt"), t -> t.putInt("count", 0),
                t -> t.putLong("count", 1), t -> t.putFloat("other", 0.5F),
                t -> t.putInt("other", -1), t -> t.putInt("other", 1),
                t -> t.putInt("unfluxed", -1), t -> t.putInt("unfluxed", 2),
                t -> t.putString("sample", ""), t -> t.putInt("future", 1))) {
            var bad = tag.copy();
            corrupt.accept(bad.getCompoundOrEmpty(SampleBatch.TAG));
            rejected(bad, result.copy(), true);
        }
        tag.putString(SampleBatch.TAG, "malformed");
        rejected(tag, result, true);
    }
}
