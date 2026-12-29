package org.realisticworldgen.client;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.RiverCurrentPackets.Chunk;
import org.realisticworldgen.fabric.RiverCurrentPackets.State;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.RiverParityFixture;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowLaw;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.RiverScaleTrack;
import org.realisticworldgen.surf.SurfField;

import java.io.*;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.RiverParityFixture.*;

/** Pin the shipped v2 projection separately from the lossless Core codec. No global client lookup or world. */
class RiverParityTests {
    private static final double SPEED_ERROR = RiverFlowLaw.ABS_CAP / (2 * 65535) + Math.ulp((float)RiverFlowLaw.ABS_CAP);
    private static final double DIRECTION_ERROR = Math.sqrt(2) / (2 * 32767) + 2 * Math.ulp(1f);

    private static RiverCurrentView.Window receive(RiverCurrentView.Window old, long seq, int cx, Chunk... chunks) {
        var state = new State("minecraft:overworld", 37, seq, cx, -1, List.of(chunks));
        assertEquals("realistic_worldgen:river_currents_v2", state.type().id().toString());
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            State.CODEC.encode(buf, state);
            // ASCII dimension, two longs, two ints and one-byte counts for this small fixture.
            int size = 20 + 24 + 1;
            for (var chunk : chunks) size += 9 + 17 * chunk.columns().size();
            assertEquals(size, buf.readableBytes());
            var decoded = State.CODEC.decode(buf);
            assertEquals(state, decoded);
            assertEquals(0, buf.readableBytes());
            return new RiverCurrentView.Window(old, decoded);
        } finally {
            buf.release();
        }
    }

    private static RiverFlowSample check(RiverCurrentView.Window window, int x, RiverFlowSample server) {
        var c = window.sample(x, Z);
        assertNotNull(c);
        assertEquals(server.minY(), c.minY());
        assertEquals(server.maxY(), c.maxY());
        assertEquals(2, RiverFlow.LIP);
        for (int y = c.minY() - 1; y <= c.maxY() + 3; y++) {
            boolean wet = y >= c.minY() && y <= c.maxY() + 2;
            assertEquals(wet, immersed(y, server));
            assertEquals(wet, RiverWaterLook.carriesCurrent(c.minY(), c.maxY(), y));
            assertEquals(wet, RiverCurrentView.velocityAt(c, y) != null);
        }
        var v = RiverCurrentView.velocityAt(c, c.maxY() + 2);
        var client = RiverFlow.clientSample(v, c.rapid() & 255, c.minY(), c.maxY());
        assertNotNull(client);
        assertEquals(server.minY(), client.minY());
        assertEquals(server.maxY(), client.maxY());
        assertEquals(server.rapidClass(), client.rapidClass());
        assertEquals(server.rapid(), client.rapid());
        assertEquals(server.speed(), client.speed(), SPEED_ERROR);
        assertEquals(server.dirX(), client.dirX(), DIRECTION_ERROR);
        assertEquals(server.dirZ(), client.dirZ(), DIRECTION_ERROR);
        // v2 sends live velocity. These are documented placeholders, not rounding tolerances.
        assertEquals(-1L, client.scaleKey());
        assertEquals(1f, client.scale());
        assertEquals(client.speed(), client.baseSpeed());
        assertEquals(0f, client.lateral());
        return client;
    }

    @Test void rapidSurfaceCannotBorrowSpeedFromAnotherHeightAcrossAChunkSeam() {
        try (var f = new RiverParityFixture()) {
            RiverCurrentView.Window view = null;
            long sequence = 0;
            for (double scale : new double[]{1, 3, .375}) {
                f.route(sequence * 1280, Map.of(REACH, scale));
                view = receive(view, ++sequence, 0, f.send(-1), f.send(0));
                for (int x : new int[]{-1, 0}) {
                    var server = f.at(x);
                    var column = view.sample(x, Z);
                    for (int y = server.minY() - 1; y <= server.maxY() + RiverFlow.LIP + 1; y++) {
                        var sample = RiverCurrentView.surfaceSample(column, y + SurfField.WATER_TOP);
                        assertEquals(immersed(y, server), sample != null, "surface y=" + y);
                        if (sample != null) {
                            assertEquals(server.speed(), sample.speed(), SPEED_ERROR);
                            assertEquals(server.rapidClass(), sample.rapidClass());
                            assertEquals(server.rapid(), sample.rapid());
                        }
                    }
                    assertNull(RiverCurrentView.surfaceSample(column, Float.NaN));
                }
            }
            f.pond(-1, true);
            view = receive(view, ++sequence, 0, f.send(-1));
            assertNull(RiverCurrentView.surfaceSample(view.sample(-1, Z), 62 + SurfField.WATER_TOP));
            assertNotNull(RiverCurrentView.surfaceSample(view.sample(0, Z), 62 + SurfField.WATER_TOP));
        }
    }

    @Test void v2CachedColumnsUseTheNewScaleOnBothSidesOfTheNegativeSeam() {
        try (var f = new RiverParityFixture()) {
            var initial = f.route(0, Map.of());
            var first = receive(null, 1, -1, f.send(-1), f.send(0));
            assertEquals(255, first.sample(-1, Z).local());
            assertEquals(240, first.sample(0, Z).local());
            var before = f.at(-1);
            for (int x : new int[]{-1, 0}) {
                var s = f.at(x);
                assertEquals(REACH, s.scaleKey());
                assertEquals(1f, s.scale());
                assertEquals(s.baseSpeed(), s.speed());
                assertEquals((x < 0 ? -80 : 80) / 127f, s.lateral());
                assertEquals(RiverFlowLaw.RAPID_CATARACT, s.rapidClass());
                assertEquals(46 / 63f, s.rapid());
                assertEquals(s.speedClass(), check(first, x, s).speedClass());
            }
            var other = f.at(1);
            assertEquals(9, other.scaleKey());
            assertEquals(RiverFlowLaw.RAPID_NONE, other.rapidClass());
            var next = f.route(1280, Map.of(REACH, 3.0));
            assertTrue(next.revision() > initial.revision());
            var after = receive(first, 2, 0, f.send(-1), f.send(0));
            for (int x : new int[]{-1, 0}) {
                var s = f.at(x);
                var client = check(after, x, s);
                assertEquals(REACH, s.scaleKey());
                assertEquals(3f, s.scale());
                assertEquals(before.baseSpeed(), s.baseSpeed());
                assertEquals((float)RiverFlowLaw.riverSpeed(s.baseSpeed(), 3), s.speed());
                assertEquals(s.speedClass(), client.speedClass());
                assertNotEquals(before.speedClass(), s.speedClass());
                assertNotEquals(s.baseSpeed(), client.baseSpeed());
                assertTrue(RiverWaterLook.needsRemesh(first.sample(x, Z), after.sample(x, Z), x, Z));
            }
            assertEquals(other, f.at(1));
            assertEquals(first.sample(1, Z), after.sample(1, Z));
            assertFalse(RiverWaterLook.needsRemesh(first.sample(1, Z), after.sample(1, Z), 1, Z));
            var left = check(after, -1, f.at(-1));
            var right = check(after, 0, f.at(0));
            assertEquals(left, right);
            assertTrue(push(left, right).distanceTo(push(f.at(-1), f.at(0))) < .00002);
            check(first, -1, before); // previous immutable window remains usable by a mesh worker
        }
    }

    @Test void v2RoutedCommitChangesPhysicsBeforeTheResendEpoch() {
        try (var f = new RiverParityFixture()) {
            var initial = f.route(0, Map.of(REACH, 1.));
            var old = receive(null, 1, -1, f.send(-1), f.send(0));
            var committed = f.commitFirstInterval(.375);
            assertEquals(initial.revision(), committed.revision());
            assertEquals(.375f, f.at(0).scale());
            assertEquals(f.at(-1).speed(), f.at(0).speed());
            assertTrue(old.sample(-1, Z).speedBlocksPerTick() - f.at(-1).speed() > .03);
            assertNull(f.poll(1279));
            assertEquals(initial.revision() + 1, f.poll(1280).revision());
            assertNull(f.poll(1281));
            var fresh = receive(old, 2, -1, f.send(-1), f.send(0));
            assertEquals(check(fresh, -1, f.at(-1)), check(fresh, 0, f.at(0)));
        }
    }

    @Test void v2PondReplacesOneColumnOrTheWholeChunkAndDryOrUnseenCellsStayEmpty() {
        try (var f = new RiverParityFixture()) {
            var start = receive(null, 1, 0, f.send(-1), f.send(0));
            assertNull(f.at(2));
            assertNull(start.sample(2, Z));
            assertNull(start.sample(16, Z));
            f.pond(-1, true);
            f.pond(0, true);
            var west = f.send(-1);
            var east = f.send(0);
            assertTrue(west.columns().isEmpty());
            assertEquals(1, east.columns().size());
            var pond = receive(start, 2, 0, west, east);
            for (int x : new int[]{-1, 0}) {
                assertNull(f.at(x));
                assertNull(RiverCurrentView.velocityAt(pond.sample(x, Z), 62));
                f.pond(x, false);
            }
            check(pond, 1, f.at(1));
            var restored = receive(pond, 3, 0, f.send(-1), f.send(0));
            check(restored, 0, f.at(0));
            check(restored, -1, f.at(-1));
            f.unload(-1);
            assertNull(f.at(-1));
            // Unloading is not itself a v2 erase. Crossing the window edge evicts the old client entry.
            var moved = receive(restored, 4, 5);
            assertNull(moved.sample(-1, Z));
            check(moved, 0, f.at(0));
        }
    }

    @Test void v2RoundingAtASpeedBoundaryIsDistinctFromRapidAndSpriteClasses() {
        try (var f = new RiverParityFixture()) {
            double target = .055 - 1e-7; // 0.055 is 12014.75 wire steps
            double scale = Math.pow(target / f.at(1).baseSpeed(), 1 / RiverFlowLaw.M);
            f.route(0, Map.of(9L, scale, REACH, 0.0));
            var window = receive(null, 1, 0, f.send(0));
            var s = f.at(1);
            var c = check(window, 1, s);
            assertEquals(RiverFlowLaw.SpeedClass.SLOW, s.speedClassValue());
            assertEquals(RiverFlowLaw.SpeedClass.RUN, c.speedClassValue());
            assertEquals(RiverWaterLook.cellClass(s.speed(), 1, Z), RiverWaterLook.cellClass(c.speed(), 1, Z));
            assertEquals((float)RiverFlowLaw.RIVER_FLOOR, f.at(0).speed());
            check(window, 0, f.at(0)); // zero discharge on a present column is distinct from a dry column
        }
    }

    @Test void coreV1RoundTripPreservesEveryFieldAtEqualRampTicksAndRejectsForeignIdentity() throws IOException {
        try (var f = new RiverParityFixture()) {
            for (int cx : new int[]{-1, 0}) {
                var original = f.field(cx);
                var scales = new RiverFlowChunk.Scale[original.scaleCount()];
                for (int i = 0; i < scales.length; i++) {
                    long key = original.scale(i).key();
                    var track = key == REACH ? RiverScaleTrack.ONE.retarget(100, 3) : RiverScaleTrack.ONE;
                    scales[i] = new RiverFlowChunk.Scale(key, track.fromQ(), track.toQ(), track.rampStart());
                }
                var source = original.withScales(scales);
                var bytes = new ByteArrayOutputStream();
                source.write(new DataOutputStream(bytes));
                assertEquals(source.encodedSize(), bytes.size());
                var in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
                assertThrows(RiverFlowChunk.DecodeException.class, () -> RiverFlowChunk.read(in, source.identity() + 1));
                in.reset();
                var copy = RiverFlowChunk.read(in, source.identity());
                assertEquals(0, in.available());
                assertEquals(source.chunkX(), copy.chunkX());
                assertEquals(source.chunkZ(), copy.chunkZ());
                for (int i = 0; i < 256; i++) {
                    assertEquals(source.present(i), copy.present(i));
                    if (!source.present(i)) continue;
                    for (long tick : new long[]{99, 100, 200, 300, 301}) {
                        var a = source.scale(source.scaleIndex(i)).track();
                        var b = copy.scale(copy.scaleIndex(i)).track();
                        assertEquals(source.sample(i, a.value(tick)), copy.sample(i, b.value(tick)));
                    }
                }
            }
        }
    }
}
