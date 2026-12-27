package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.RiverCurrents.Flow;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.RiverFlowState;
import org.realisticworldgen.planet.RiverPushLaw;
import org.realisticworldgen.planet.RiverVolumeRouter;

import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

/** Two prepared chunks, no level, workers or network. Exposes package-local sender and movement rules to the client tests. */
public final class RiverParityFixture implements AutoCloseable {
    public static final long REACH = 0x100000005L;
    public static final int Z = -1;
    private final Object level = new Object();
    private final RiverFlowField.Engine engine = new RiverFlowField.Engine(false);
    private final RiverFlowField.Field field = new RiverFlowField.Field(engine, null, 47);
    private final Map<Object, Map<Long, Double>> scales = new HashMap<>();
    private final Map<Object, Long> revisions = new HashMap<>(), ticks = new HashMap<>();
    private final Map<Object, RiverFlowState> states = new HashMap<>();
    private final Set<Object> dirty = new HashSet<>();
    private final Map<Long, List<RiverCurrentPackets.Sample>> samples = new HashMap<>();

    public RiverParityFixture() {
        for (int cx = -1; cx <= 0; cx++) {
            var columns = new Flow[256];
            // Locals 255 and 240 straddle the origin. Same current but opposite lateral signs.
            columns[240 + (cx & 15)] = new Flow(17, REACH, .4, .6, .8, cx < 0 ? -.63 : .63, .73, 2, .105, 60, 62);
            if (cx == 0) columns[241] = new Flow(18, 9, .2, -.8, .6, .3, 0, -1, .04, 59, 61);
            field.accept(cx, -1, RiverFlowChunk.of(cx, -1, 47, columns), 0);
            field.onLoad(cx, -1); // promotes the already-prepared chunk from the real LRU
        }
    }

    public RiverFlowState route(long tick, Map<Long, Double> values) {
        return SurfaceRiverSliceRoute.commitRouted(scales, revisions, ticks, states, dirty, level, 47, tick, tick, values, Map.of());
    }

    public RiverFlowState commitFirstInterval(double inflow) {
        var router = new RiverVolumeRouter(List.of(new RiverVolumeRouter.Reach(REACH, RiverVolumeRouter.EXPORT, 100, 1)));
        var routed = SurfaceRiverSliceRoute.route(router, router.empty(0), Map.of(REACH, inflow), 200);
        assertEquals(0., routed.balanceError(), 1e-9);
        return route(200, SurfaceRiverSliceRoute.scales(router, routed.outflowPerTick()));
    }

    public RiverFlowState poll(long tick) {
        return SurfaceRiverSliceRoute.pollRevision(revisions, ticks, states, dirty, level, tick);
    }

    public RiverFlowChunk field(int cx) { return field.get(cx, -1); }

    public RiverFlowSample at(int x) {
        var chunk = field(x >> 4);
        int i = 240 + (x & 15);
        if (chunk == null || !chunk.present(i) || StandingWater.contains(level, x, Z)) return null;
        return chunk.sample(i, SurfaceRiverFlowService.scaleOf(scales.get(level), chunk.scaleKey(i)));
    }

    public RiverCurrentPackets.Chunk send(int cx) {
        assertTrue(field.loaded.contains(RiverFlowField.pack(cx, -1)));
        var cached = samples.computeIfAbsent(RiverFlowField.pack(cx, -1), k ->
                RiverCurrentPackets.sampleChunk(() -> field.ready(cx, -1), () -> field(cx)));
        var cols = cached.stream()
                .filter(s -> !StandingWater.contains(level, cx * 16 + (s.local() & 15), Z))
                .map(s -> RiverCurrentPackets.encode(s, SurfaceRiverFlowService.scaleOf(scales.get(level), s.scaleKey())))
                .toList();
        return new RiverCurrentPackets.Chunk(cx, -1, cols);
    }

    public void pond(int x, boolean fill) {
        long[] floors = {BlockPos.asLong(x, 59, Z)};
        if (fill) StandingWater.add(level, floors);
        else StandingWater.remove(level, floors, 59);
        assertEquals(Set.of(RiverCurrentPackets.key(x >> 4, -1)), StandingWater.drainChanges(level));
    }

    public void unload(int cx) {
        field.onUnload(cx, -1);
        assertNull(field(cx));
        var walk = RiverCurrentPackets.walk(cx, -1, Set.of(), field.loaded::contains, samples::get,
                k -> fail("no reads for missing chunks"), () -> fail("unexpected build"), RiverCurrentPackets.MAX_COLUMNS);
        assertTrue(walk.hits().stream().noneMatch(hit -> hit.cx() == cx));
        assertFalse(walk.deferred());
        assertNull(RiverCurrentPackets.sampleChunk(() -> false, () -> fail("unprepared field lookup")));
    }

    public static boolean immersed(int y, RiverFlowSample col) {
        return RiverEntityCurrent.isRiverVoxel(y, col.minY(), col.maxY());
    }

    /** One fully immersed living-body step from rest, no equipment, modifiers or stroke. */
    public static Vec3 push(RiverFlowSample a, RiverFlowSample b) {
        var scan = new RiverEntityCurrent.Scan();
        for (var s : new RiverFlowSample[]{a, b}) {
            scan.river(1, s.dirX() * (double)s.speed(), s.dirZ() * (double)s.speed());
            scan.endColumn();
        }
        var eff = RiverEntityCurrent.effectiveVelocity(scan.meanX(), scan.meanZ(), 1, 1);
        var step = RiverEntityCurrent.step(RiverPushLaw.Kind.LIVING, eff[0], eff[1], Vec3.ZERO, .8, 1, false, false);
        return new Vec3(step.dx(), step.dy(), step.dz());
    }

    @Override public void close() {
        StandingWater.clear(level);
        StandingWater.drainChanges(level);
        field.close();
        assertEquals(0, engine.queued());
    }
}
