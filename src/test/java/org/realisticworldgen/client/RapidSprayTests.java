package org.realisticworldgen.client;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.RapidSprayParticle.Spray;
import org.realisticworldgen.surf.RapidEmitters;
import org.realisticworldgen.surf.RapidSprayModel;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RapidSprayTests {
    @Test void allFourPosesAreVisibleBeforeRemovalEvenAtShortestLifetime() {
        for (int life = 12; life <= 28; life++) {
            int[] ticks = new int[4];
            int last = 0;
            assertEquals(0f, Spray.opacity(0, life));
            for (int age = 1; age < life; age++) {
                int frame = Spray.frame(age, life);
                assertTrue(frame >= last);
                last = frame;
                ticks[frame]++;
                assertTrue(Spray.opacity(age, life) > 0 && Spray.opacity(age, life) <= .44f);
            }
            for (int length : ticks) assertTrue(length >= 2 && length <= 7);
            assertEquals(0f, Spray.opacity(life, life));
        }
    }

    @Test void missingAtlasOrFrameUsesOneFoamSlotAndRecoversOnRebind() {
        assertFalse(Spray.complete(null, s -> true, s -> fail("no atlas")));
        for (var bad : List.of(List.of(), List.of(1, 2, 3), Arrays.asList(1, null, 3, 4), List.of(1, 2, -1, 4))) {
            boolean ready = Spray.complete(bad, s -> !s.equals(-1), s -> fail("invalid list"));
            assertFalse(ready);
            assertEquals(RapidSpray.Puff.FOAM, RapidSpray.puff(false, true, () -> ready));
        }
        // The resource filter removes the definition, but the PNGs still exist with the same names.
        record Sprite(int id) {}
        var before = List.of(new Sprite(0), new Sprite(1), new Sprite(2), new Sprite(3));
        var after = List.of(new Sprite(0), new Sprite(1), new Sprite(2), new Sprite(3));
        assertEquals(before, after);
        assertTrue(Spray.complete(before, s -> true, s -> before.get(s.id())));
        assertEquals(RapidSpray.Puff.FOAM, RapidSpray.puff(false, true,
                () -> Spray.complete(before, s -> true, s -> after.get(s.id()))));
        assertEquals(RapidSpray.Puff.SPRAY, RapidSpray.puff(false, true,
                () -> Spray.complete(after, s -> true, s -> after.get(s.id()))));
        assertEquals(RapidSpray.Puff.OFF, RapidSpray.puff(true, true, () -> fail("Minimal touched atlas")));
        assertEquals(RapidSpray.Puff.OFF, RapidSpray.puff(false, false, () -> fail("Disabled touched atlas")));
    }

    @Test void waterImpulseIsBoundedAndHandsOffToWind() {
        assertEquals(0, Spray.carry(Double.NaN));
        assertEquals(.05, Spray.carry(2));
        assertEquals(-.05, Spray.carry(-2));
        double speed = Spray.carry(.12);
        assertEquals(.03, speed);
        for (int age = 1; age <= 27; age++) {
            double next = Spray.drag(speed, -.01);
            assertTrue(next < speed && next > -.01);
            speed = next;
        }
        assertEquals(-.01, speed, .001);
    }

    @Test void realRockLipAndHoleDrawsStayWithinTheExistingModelShare() {
        assertEquals(40, new RapidSpray().cap());
        for (var type : RapidEmitters.Type.values()) {
            var emitter = new RapidEmitters.Emitter(type, 0, 0, .5f, 64, .5f, 1, 0, 1, 1, 5, 2, 5);
            var model = new RapidSprayModel();
            var plan = new RapidSprayModel.Plan(List.of(emitter), new double[]{1});
            var random = new Random(9124);
            assertTrue(model.want(plan, 1, 64, 1, false, RapidSprayModel.Live.FIELD, (x,y,z) -> true, 10) > 0);
            int[] counts = new int[2];
            for (double share : new double[]{.25, 1, 4.5, 17, 40, 80}) {
                int before = counts[0] + counts[1];
                int spent = model.emit(share, random::nextDouble, (kind,x,y,z,dx,dy,dz) ->
                        counts[kind == RapidSprayModel.Kind.SPLASH ? 0 : 1]++);
                assertEquals(counts[0] + counts[1] - before, spent);
                assertTrue(spent <= Math.min(40, Math.ceil(share)));
            }
            assertTrue(counts[0] > 0);
            assertEquals(type != RapidEmitters.Type.LIP, counts[1] > 0);
            assertEquals(0, model.want(plan, 1, 64, 1, true, RapidSprayModel.Live.FIELD, (x,y,z) -> true, 11));
        }
    }

    @Test void clientAtlasHasFourDifferentTransparentFramesInOrder() throws IOException {
        var dir = Path.of("src/client/resources/assets/realistic_worldgen");
        var textures = JsonParser.parseString(Files.readString(dir.resolve("particles/rapid_spray.json")))
                .getAsJsonObject().getAsJsonArray("textures");
        assertEquals(4, textures.size());
        int[] previous = null;
        for (int i = 0; i < textures.size(); i++) {
            String name = "rapid_spray_" + i;
            assertEquals("realistic_worldgen:" + name, textures.get(i).getAsString());
            var image = ImageIO.read(dir.resolve("textures/particle/" + name + ".png").toFile());
            assertEquals(16, image.getWidth());
            assertEquals(16, image.getHeight());
            int[] pixels = image.getRGB(0, 0, 16, 16, null, 0, 16);
            long visible = Arrays.stream(pixels).filter(p -> (p >>> 24) != 0).count();
            assertTrue(visible > 0 && visible < pixels.length / 2);
            assertFalse(Arrays.equals(previous, pixels));
            previous = pixels;
        }
    }
}
