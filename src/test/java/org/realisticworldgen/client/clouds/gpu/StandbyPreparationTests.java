package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StandbyPreparationTests {
    private final CloudPipelines.StandbyPreparation start = new CloudPipelines.StandbyPreparation();
    private final List<RenderPipeline> seen = new ArrayList<>();
    private final List<RenderPipeline> expected = List.of(CloudPipelines.COMPOSITE,
            CloudPipelines.MESH_OPAQUE, CloudPipelines.MESH_EDGE, CloudPipelines.MESH_RIM,
            CloudPipelines.MESH_RIM_LAYER, CloudPipelines.GROWTH_CAPTURE, CloudPipelines.GROWTH_BLEND);

    @Test void oneAttemptPerPrepareAndOnlyForTheRequiredFallbacks() {
        Thread render = Thread.currentThread();
        for (int i = 0; i < expected.size(); i++) {
            for (int tick = 0; tick < 10; tick++) assertFalse(start.ready());
            assertEquals(i == expected.size() - 1, start.step(p -> {
                assertSame(render, Thread.currentThread());
                seen.add(p);
            }));
            assertEquals(expected.subList(0, i + 1), seen);
        }
        assertTrue(start.ready());
        assertTrue(start.step(p -> fail("hot frame revisited a shader")));
    }

    @Test void anInterruptedFirstSwitchResumesButAPackChangeRestarts() {
        assertFalse(start.step(seen::add));
        assertFalse(start.step(seen::add));
        assertEquals(expected.subList(0, 2), seen);
        start.discardPartial();
        seen.clear();
        for (int i = 0; i < expected.size(); i++) start.step(seen::add);
        assertTrue(start.ready());
        assertEquals(expected, seen);
    }

    @Test void fullBarrierAtTitleOrOnProbeWinsOverPartialWork() {
        assertFalse(start.step(seen::add));
        start.warmed();
        start.discardPartial();
        assertTrue(start.ready());
        assertTrue(start.step(p -> fail("must preserve the existing replacement path")));
    }

    @Test void anExceptionCannotAdvancePastAnUnresolvedShader() {
        assertThrows(IllegalStateException.class, () -> start.step(p -> { throw new IllegalStateException(); }));
        assertFalse(start.ready());
        assertFalse(start.step(seen::add));
        assertEquals(List.of(expected.getFirst()), seen);
    }
}
