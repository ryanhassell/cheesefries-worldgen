package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.WildlifeMap.Sighting;

import static org.junit.jupiter.api.Assertions.*;

class AtlasSelectionTests {
    @Test void openAtlasRetainsOnlyAnExactPersonalPinAfterJournalReplacement() {
        String world = "test:overworld";
        var pin = new Sighting("beaver", "shiny", world, -17, 0);
        var restored = new Sighting("beaver", "shiny", world, -17, 0);
        var ordinary = new Sighting("beaver", "base", world, -17, 0);
        var moved = new Sighting("beaver", "shiny", world, -16, 0);
        var other = new Sighting("beaver", "shiny", "minecraft:overworld", -17, 0);
        assertEquals(pin, AtlasWildlife.retain(pin, world, List.of(ordinary, restored)));
        assertNull(AtlasWildlife.retain(pin, world, List.of(ordinary, moved, other)));
        assertNull(AtlasWildlife.retain(pin, "minecraft:overworld", List.of(restored, other)));
        assertNull(AtlasWildlife.retain(pin, world, List.of()));
    }
}
