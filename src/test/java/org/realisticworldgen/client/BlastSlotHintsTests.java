package org.realisticworldgen.client;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.FluxBlastFurnaceScreen.Hints;
import org.realisticworldgen.planet.BlastByproducts;
import org.realisticworldgen.planet.FluxSlots;

import static org.junit.jupiter.api.Assertions.*;

class BlastSlotHintsTests {
    private static final int INPUT = FluxSlots.MENU_FLUX, OUTPUT = FluxSlots.MENU_BYPRODUCT;
    private static final Set<String> STUDIED = Set.of("fluorite");

    @Test void neverReplaceItemTooltipsOrAddressVanillaSlots() {
        for (int index = 0; index <= OUTPUT; index++) {
            assertNull(Hints.key(index, true, false, true, STUDIED));
            assertNull(Hints.key(index, false, true, false, STUDIED));
            if (index < INPUT) assertNull(Hints.key(index, false, false, false, STUDIED));
        }
    }

    @Test void onlyPersonalFluxDiscoveryCanNameTheAdditive() throws IOException {
        try (var in = getClass().getResourceAsStream("/assets/realistic_worldgen/lang/en_us.json")) {
            assertNotNull(in);
            var lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            var first = Hints.key(INPUT, false, false, false, Set.of());
            var known = Hints.key(INPUT, false, false, false, STUDIED);
            assertTrue(lang.get(known).getAsString().contains("fluorite"));
            assertEquals(first, Hints.key(INPUT, false, false, false, Set.of("raw_chromite", "chromium_nugget")));
            var full = Hints.key(INPUT, false, false, true, Set.of());
            var below = Hints.key(OUTPUT, false, false, false, Set.of());
            assertEquals(full, Hints.key(INPUT, false, false, true, STUDIED));
            assertEquals(below, Hints.key(OUTPUT, false, false, false, STUDIED));
            assertTrue(lang.get(first).getAsString().contains("calcite"));
            assertTrue(lang.get(full).getAsString().contains("full"));
            assertTrue(lang.get(below).getAsString().contains("hopper below"));
            for (String key : Set.of(first, full, below)) {
                String text = lang.get(key).getAsString().toLowerCase(java.util.Locale.ROOT);
                for (String name : Set.of("fluorite", "fluorspar", "chromite", "chromium", "gallium"))
                    assertFalse(text.contains(name), key);
            }
        }
    }

    @Test void advertisedShiftAndHopperRoutesAreDistinct() {
        for (int i = 3; i < INPUT; i++) {
            assertArrayEquals(new int[]{INPUT, INPUT + 1, 0}, FluxSlots.route(i, true));
            assertNull(FluxSlots.route(i, false));
        }
        assertEquals(Boolean.TRUE, FluxSlots.placeOverride(FluxSlots.FLUX, true));
        assertEquals(Boolean.FALSE, FluxSlots.placeOverride(FluxSlots.FLUX, false));
        for (Direction face : Direction.values()) {
            int[] slots = FluxSlots.slotsForFace(face);
            if (face == Direction.UP) assertArrayEquals(new int[]{0}, slots);
            else if (face == Direction.DOWN) assertArrayEquals(new int[]{2, 1, FluxSlots.BYPRODUCT}, slots);
            else assertArrayEquals(new int[]{1, FluxSlots.FLUX}, slots);
            assertEquals(Boolean.FALSE, FluxSlots.takeOverride(FluxSlots.FLUX, face));
            assertEquals(Boolean.valueOf(face == Direction.DOWN), FluxSlots.takeOverride(FluxSlots.BYPRODUCT, face));
        }
    }

    @Test void blockedByproductsCanStillCostFlux() {
        String ore = "realistic_worldgen:raw_bauxite", result = "minecraft:iron_nugget";
        String extra = "realistic_worldgen:gallium_nugget";
        var free = RandomSource.create(847);
        var full = RandomSource.create(847);
        var other = RandomSource.create(847);
        int lost = 0;
        for (int i = 0; i < 64; i++) {
            var open = BlastByproducts.roll(ore, result, true, extra, 63, 64, free);
            var blocked = BlastByproducts.roll(ore, result, true, extra, 64, 64, full);
            var mixed = BlastByproducts.roll(ore, result, true, "realistic_worldgen:silver_nugget", 1, 64, other);
            assertEquals(new BlastByproducts.Outcome(null, open.spendFlux()), blocked);
            assertEquals(blocked, mixed);
            if (extra.equals(open.byproduct()) && blocked.spendFlux()) lost++;
        }
        assertTrue(lost > 0);
    }
}
