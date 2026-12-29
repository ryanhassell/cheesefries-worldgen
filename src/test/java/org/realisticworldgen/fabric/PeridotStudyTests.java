package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.LensCue.Tier;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PeridotStudyTests {
    @BeforeAll static void setup() { ProspectorTests.setup(); }

    // Vanilla bootstrap. Use two distinct full cubes for the plain and gem faces.
    private static final BlockPos ORIGIN = new BlockPos(-1, 63, 15);
    private final Map<BlockPos, BlockState> blocks = new HashMap<>();

    private Tier read(Direction face, double reach) {
        var normal = face.getUnitVec3();
        var eye = Vec3.atCenterOf(ORIGIN).add(normal.scale(3));
        blocks.put(ORIGIN, Blocks.BASALT.defaultBlockState());
        return PeridotStudy.contact(ORIGIN, face, eye, normal.scale(-1), reach,
                Blocks.STONE, Blocks.EMERALD_ORE, p -> blocks.getOrDefault(p, Blocks.AIR.defaultBlockState()));
    }

    @Test void allSixFacesRespectTheClickedPlaneAndTheStrongestVisibleContact() {
        for (var face : Direction.values()) {
            blocks.clear();
            var side = face.getAxis() == Direction.Axis.X ? Direction.NORTH : Direction.EAST;
            blocks.put(ORIGIN.relative(face.getOpposite()), Blocks.EMERALD_ORE.defaultBlockState());
            blocks.put(ORIGIN.relative(side, 2), Blocks.EMERALD_ORE.defaultBlockState());
            assertEquals(Tier.NEUTRAL, read(face, 4));
            blocks.put(ORIGIN.relative(side), Blocks.STONE.defaultBlockState());
            assertEquals(Tier.TRACE, read(face, 4));
            blocks.put(ORIGIN.relative(side.getOpposite()), Blocks.EMERALD_ORE.defaultBlockState());
            assertEquals(Tier.CLEAR, read(face, 4));
            blocks.put(ORIGIN.relative(side), Blocks.EMERALD_ORE.defaultBlockState());
            blocks.put(ORIGIN.relative(side.getOpposite()), Blocks.STONE.defaultBlockState());
            assertEquals(Tier.CLEAR, read(face, 4));
        }
    }

    @Test void reachCoverAndUnloadedPositionsCannotRevealANodule() {
        var contact = ORIGIN.east();
        blocks.put(contact, Blocks.EMERALD_ORE.defaultBlockState());
        assertEquals(Tier.NEUTRAL, read(Direction.NORTH, 3));
        assertEquals(Tier.CLEAR, read(Direction.NORTH, 4));
        blocks.put(contact.north(), Blocks.GLASS.defaultBlockState());
        assertEquals(Tier.NEUTRAL, read(Direction.NORTH, 4));
        blocks.put(contact.north(), null);
        assertEquals(Tier.NEUTRAL, read(Direction.NORTH, 4));
        blocks.remove(contact.north());
        blocks.put(contact, null);
        assertEquals(Tier.NEUTRAL, read(Direction.NORTH, 4));
    }

    @Test void evenAnOpenContactNeedsAnUnobstructedSightLine() {
        blocks.put(ORIGIN.east(), Blocks.EMERALD_ORE.defaultBlockState());
        var eye = Vec3.atCenterOf(ORIGIN.north(4).east(2));
        var look = Vec3.atCenterOf(ORIGIN).subtract(eye).normalize();
        for (boolean open : new boolean[]{true, false}) {
            if (!open) blocks.put(ORIGIN.east(2).north(2), Blocks.STONE.defaultBlockState());
            assertEquals(open ? Tier.CLEAR : Tier.NEUTRAL, PeridotStudy.contact(ORIGIN, Direction.NORTH, eye, look, 5,
                    Blocks.STONE, Blocks.EMERALD_ORE, p -> blocks.getOrDefault(p, Blocks.AIR.defaultBlockState())));
        }
    }
}
