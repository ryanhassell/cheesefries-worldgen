package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

final class ProspectingUpgradeTests {
    @BeforeAll static void setup() { ProspectorGuideTests.setup(); }

    @Test void bothLegacyKeysStayIndependentThroughBindingAndReload() {
        for (var keys : List.of(Set.of("tin"), Set.of("saltpeter"), Set.of("peridot"), Set.of("saltpeter", "peridot"))) {
            var saved = SampleKnowledge.CODEC.encodeStart(NbtOps.INSTANCE, keys).getOrThrow();
            var known = SampleKnowledge.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
            assertEquals(keys, known);
            var book = reload(GuideDiscoveries.merge(plain(), known));
            var original = book.copy();
            var tag = book.get(DataComponents.CUSTOM_DATA).copyTag().getCompoundOrEmpty(ProspectorGuide.TAG);
            assertEquals(keys.contains("saltpeter"), tag.contains("field.saltpeter"));
            assertEquals(keys.contains("peridot"), tag.getBooleanOr("tested.peridot", false));
            var folio = GuideFolio.open(book);
            assertEquals(keys.size(), folio.minerals().size());
            assertEquals(0, folio.compared());
            for (var page : folio.minerals()) {
                assertTrue(keys.contains(page.key()));
                if (page.key().equals("peridot")) {
                    assertEquals(Component.translatable("gui.realistic_worldgen.notebook.extra.peridot"), page.field());
                    assertNull(page.host());
                } else if (page.key().equals("saltpeter")) {
                    assertEquals(ProspectorGuide.text("find.saltpeter"), page.field());
                    assertNotNull(page.host());
                    assertNull(page.notes());
                }
            }
            assertTrue(GuideDiscoveries.merge(book, known).isEmpty());
            assertTrue(ItemStack.matches(original, book));
        }
    }

    @Test void aLaterGemNotePreservesTheSaltpeterHostAndRefusesFutureEditions() {
        var book = GuideDiscoveries.merge(plain(), Set.of("saltpeter"));
        var marked = ProspectorGuide.examine(null, ProspectorGuide.Supplement.SALTPETER.hosts.getFirst(), book).replacement();
        var copy = reload(GuideDiscoveries.merge(marked, Set.of("peridot")));
        var plates = GuideFolio.open(copy).minerals();
        assertEquals(2, plates.size());
        assertEquals(ProspectorGuide.text("study.saltpeter"), plates.getFirst().notes());
        assertEquals("peridot", plates.getLast().key());
        assertEquals(1, GuideFolio.open(copy).compared());
        assertTrue(ProspectorGuide.read(marked).other().isEmpty());
        CustomData.update(DataComponents.CUSTOM_DATA, copy, data -> {
            var entries = data.getCompoundOrEmpty(ProspectorGuide.TAG);
            entries.putBoolean("tested.future_edition", true);
            data.put(ProspectorGuide.TAG, entries);
        });
        var before = copy.copy();
        assertNull(ProspectorGuide.read(copy));
        assertTrue(GuideDiscoveries.merge(copy, Set.of("tin")).isEmpty());
        assertTrue(ItemStack.matches(before, copy));
    }
}
