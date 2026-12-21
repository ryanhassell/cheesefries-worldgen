package org.realisticworldgen.client.season;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.season.SeasonFieldPackets.Payload;
import org.realisticworldgen.planet.Year;

import static org.junit.jupiter.api.Assertions.*;

class SeasonMeshSampleTests {
    private static final Identifier DIM = Identifier.withDefaultNamespace("overworld");

    private static Payload packet(int heat) {
        var data = new byte[4 * 14];
        for (int i = 0; i < 4; i++) {
            int off = i * 14;
            data[off + 1] = (byte) (heat + i * 6);
            data[off + 5] = (byte) (50 + i * 15);
            data[off + 7] = (byte) 0x80;
            data[off + 10] = 75;
            data[off + 12] = 64;
        }
        return new Payload(DIM, 16384, 256, false, 127, 127, 2, 2, Year.TICKS / 2, data);
    }

    @Test void modelAndTintReuseOnlyTheSameBlockInTheSameWindow() {
        try {
            SeasonClientField.accept(packet(4));
            var cursor = new BlockPos.MutableBlockPos();
            var window = SeasonClientField.windowFor(DIM);
            for (var pos : new BlockPos[]{new BlockPos(-1, 63, 1), new BlockPos(0, 63, 1),
                    new BlockPos(0, 64, 1), new BlockPos(0, 64, 2)}) {
                cursor.set(pos);
                var model = SeasonClientField.sample(DIM, cursor);
                assertNotNull(model);
                assertEquals(window.sample(pos.getX() + .5, pos.getY(), pos.getZ() + .5), model);
                assertSame(model, SeasonClientField.sample(DIM, pos), "duplicate leaf blend");
            }
            var old = SeasonClientField.sample(DIM, cursor);
            assertNull(SeasonClientField.sample(Identifier.withDefaultNamespace("the_end"), cursor));
            SeasonClientField.accept(packet(24)); // same dimension and tick, different climate
            var fresh = SeasonClientField.sample(DIM, cursor);
            assertNotEquals(old, fresh);
            assertEquals(SeasonClientField.windowFor(DIM).sample(.5, 64, 2.5), fresh);
            assertNull(SeasonClientField.sample(DIM, cursor.set(-4096, 64, 2)));
            assertNull(SeasonClientField.sample(DIM, cursor));
            assertEquals(fresh, SeasonClientField.sample(DIM, cursor.set(0, 64, 2)));
            SeasonClientField.forget();
            assertNull(SeasonClientField.sample(DIM, cursor));
        } finally {
            SeasonClientField.forget();
        }
    }
}
