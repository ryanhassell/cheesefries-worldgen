package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.registry.FabricRegistry;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LegacyRegistryAliasTests {
    private static final Identifier FROST = Identifier.parse("realistic_worldgen:hoar_frost");
    private static final Identifier SNOW = Identifier.parse("minecraft:snow");
    private static final Identifier ICICLE = Identifier.parse("realistic_worldgen:icicle");
    private static final Identifier VANILLA = Identifier.parse("minecraft:icicle");

    private static final class Entries implements FabricRegistry {
        final Map<Identifier, Identifier> keys = new HashMap<>();

        Entries(Identifier... existing) {
            for (var id : existing) keys.put(id, id);
        }

        @Override public void addAlias(Identifier key, Identifier replacement) {
            assertTrue(keys.containsKey(replacement));
            assertNull(keys.putIfAbsent(key, replacement));
        }

        void installItems() {
            RealisticWorldgen.legacyItemAliases(this, keys::containsKey);
        }
    }

    @Test void recoversOnlyAbsentItemsAndKeepsPriorAliases() {
        var items = new Entries(SNOW, VANILLA, ICICLE);
        items.installItems();
        assertEquals(SNOW, items.keys.get(FROST));
        assertEquals(ICICLE, items.keys.get(ICICLE));
        items.installItems();
        var custom = new Entries(SNOW, VANILLA, FROST);
        custom.installItems();
        assertEquals(FROST, custom.keys.get(FROST));
        assertEquals(VANILLA, custom.keys.get(ICICLE));
    }

    @Test void retiredPalmFrondsFollowTheCurrentCrownOnlyWhenMissing() {
        var old = Identifier.parse("realistic_worldgen:date_palm_fronds");
        var crown = Identifier.parse("minecraft:jungle_leaves");
        var foreign = Identifier.parse("other:date_palm_fronds");
        var blocks = new Entries(crown, foreign);
        RealisticWorldgen.legacyAliasesFor(blocks, blocks.keys::containsKey);
        assertEquals(crown, blocks.keys.get(old));
        assertEquals(foreign, blocks.keys.get(foreign));
        var items = new Entries(crown);
        items.installItems();
        items.installItems();
        assertEquals(crown, items.keys.get(old));

        var installed = new Entries(crown, old);
        RealisticWorldgen.legacyAliasesFor(installed, installed.keys::containsKey);
        installed.installItems();
        assertEquals(old, installed.keys.get(old));
        var missing = new Entries();
        RealisticWorldgen.legacyAliasesFor(missing, missing.keys::containsKey);
        missing.installItems();
        assertTrue(missing.keys.isEmpty());
    }

    @Test void ignoresAbsentTargetAndForeignNamespace() {
        var other = Identifier.parse("other:hoar_frost");
        var entries = new Entries(other, Identifier.parse("realistic_worldgen:surface_frost"));
        entries.installItems();
        assertFalse(entries.keys.containsKey(FROST));
        assertEquals(other, entries.keys.get(other));
        assertEquals(2, entries.keys.size());
    }
}
