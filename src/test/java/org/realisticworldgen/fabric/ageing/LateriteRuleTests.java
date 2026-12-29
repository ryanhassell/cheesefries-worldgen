package org.realisticworldgen.fabric.ageing;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** MU-5 tests the pending rule without registering a brick or modifying natural laterite. */
final class LateriteRuleTests {
    private static final BlockPos EDGE = new BlockPos(15, 80, 8);

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static LevelReader wall(BlockPos sky, boolean eastLoaded) {
        return (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(), new Class<?>[]{LevelReader.class},
                (proxy, method, args) -> {
                    var at = (BlockPos) args[0];
                    assertEquals(1, at.distManhattan(EDGE));
                    boolean loaded = eastLoaded || !at.equals(EDGE.east());
                    return switch (method.getName()) {
                        case "hasChunkAt" -> loaded;
                        case "canSeeSky" -> {
                            assertTrue(loaded, "Queried sky across an unloaded edge");
                            yield at.equals(sky);
                        }
                        default -> throw new AssertionError(method);
                    };
                });
    }

    @Test void onlyLoadedTopOrSideSkyCanHardenSoftBrick() {
        var brick = AgeingMetals.LATERITE;
        assertFalse(brick.saltable());
        for (var face : Direction.values()) {
            var level = wall(EDGE.relative(face), true);
            assertEquals(face != Direction.DOWN, brick.trigger().holds(level, EDGE, LateriteAge.SOFT.ordinal()), face::toString);
            assertFalse(brick.trigger().holds(level, EDGE, LateriteAge.HARD.ordinal()));
        }
        assertFalse(brick.trigger().holds(wall(EDGE.east(), false), EDGE, LateriteAge.SOFT.ordinal()));
        assertTrue(brick.trigger().holds(wall(EDGE.west(), false), EDGE, LateriteAge.SOFT.ordinal()));
    }

    @Test void sameAgeWallUsesFlatRollWithoutReadingNeighbourAges() {
        var brick = AgeingMetals.LATERITE;
        int soft = LateriteAge.SOFT.ordinal();
        boolean open = brick.trigger().holds(wall(EDGE.north(), true), EDGE, soft);
        boolean covered = brick.trigger().holds(wall(EDGE, true), EDGE, soft);
        assertEquals(AgeingRules.Decision.ADVANCE,
                AgeingRules.decide(brick.rule(), soft, brick.stageCount(), open, Math.nextDown(.5f), brick.flatChance()));
        assertEquals(AgeingRules.Decision.NONE,
                AgeingRules.decide(brick.rule(), soft, brick.stageCount(), open, .5f, brick.flatChance()));
        assertEquals(AgeingRules.Decision.NONE,
                AgeingRules.decide(brick.rule(), soft, brick.stageCount(), covered, 0f, brick.flatChance()));
    }
}
