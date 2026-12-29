package org.realisticworldgen.client;

import java.util.HashMap;
import net.minecraft.world.level.LevelHeightAccessor;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.DistantStormLayout.Cue;
import org.realisticworldgen.client.DistantStormTerrainSight.ColumnTop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.realisticworldgen.client.DistantStormTerrainSight.UNKNOWN;
import static org.realisticworldgen.client.DistantStormTerrainSight.anchorGround;

class DistantStormCeilingTests {
    private static final int MAX_Y = LevelHeightAccessor.create(-64, 768).getMaxY();
    private static final Cue RAIN = new Cue(128.5, .5, .84, 0);

    @Test void missingCentreUsesTheFirstOpenColumnEvenAfterACeilingHit() {
        var anchors = new HashMap<Cue, Integer>();
        ColumnTop pending = (x, z) -> UNKNOWN;

        assertEquals(UNKNOWN, anchorGround(RAIN, MAX_Y, MAX_Y, pending, anchors));
        assertEquals(63, anchorGround(RAIN, 63, MAX_Y, pending, anchors));
        // A later ceiling point is still blocked and cannot replace the shared anchor.
        assertEquals(UNKNOWN, anchorGround(RAIN, MAX_Y, MAX_Y, pending, anchors));
        assertEquals(63, anchorGround(RAIN, 78, MAX_Y, pending, anchors));
    }

    @Test void loadedCeilingBlocksItsStormWithoutHidingTheNextStorm() {
        var anchors = new HashMap<Cue, Integer>();
        var snow = new Cue(-127.5, .5, 0, .82);
        ColumnTop loaded = (x, z) -> {
            if (x == 128 && z == 0) return MAX_Y;
            if (x == -128 && z == 0) return 74;
            throw new AssertionError("Unexpected storm centre " + x + ", " + z);
        };

        assertEquals(UNKNOWN, anchorGround(RAIN, 63, MAX_Y, loaded, anchors));
        assertEquals(74, anchorGround(snow, 63, MAX_Y, loaded, anchors));
    }

    @Test void theBlockBelowTheCeilingRemainsEligible() {
        ColumnTop high = (x, z) -> MAX_Y - 1;
        assertEquals(MAX_Y - 1, anchorGround(RAIN, MAX_Y - 1, MAX_Y, high, new HashMap<>()));
    }
}
