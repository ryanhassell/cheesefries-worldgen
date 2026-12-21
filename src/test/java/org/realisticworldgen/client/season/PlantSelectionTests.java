package org.realisticworldgen.client.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.season.SeasonalPlantModels.PlantLookup;
import org.realisticworldgen.planet.season.FlowerModelChoice;
import org.realisticworldgen.planet.season.FlowerPhenology.Flower;
import org.realisticworldgen.planet.season.FlowerPhenology.State;

import static org.junit.jupiter.api.Assertions.*;

class PlantSelectionTests {
    @Test void descriptionsMatchEveryStateHalfAndRotation() {
        for (Flower f : Flower.values()) for (State state : State.values()) {
            var model = PlantLookup.small(f, state);
            assertEquals(FlowerModelChoice.modelId(f, state), model == null ? null : model.id());
            if (FlowerModelChoice.bed(f)) {
                for (String facing : new String[]{"north", "east", "south", "west"})
                    for (int n = 1; n <= 4; n++) check(f, state, false, n, facing);
            } else {
                check(f, state, false, 0, null);
                if (FlowerModelChoice.tallPlant(f)) check(f, state, true, 0, null);
            }
        }
    }

    private static void check(Flower f, State state, boolean upper, int amount, String facing) {
        var parts = PlantLookup.parts(f, state, upper, amount, facing);
        assertEquals(FlowerModelChoice.plantParts(f, state, upper, amount, facing), parts);
        if (!parts.isEmpty()) {
            assertSame(parts, PlantLookup.parts(f, state, upper, amount, facing));
            assertThrows(UnsupportedOperationException.class, parts::clear);
        }
    }
}
