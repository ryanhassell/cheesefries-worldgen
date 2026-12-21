package org.realisticworldgen.client;

import com.google.gson.JsonParser;
import net.minecraft.client.sounds.JOrbisAudioStream;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class WeatherVoiceTests {
    private static final Path ASSETS = Path.of("src/main/resources/assets/realistic_worldgen");
    private static final List<String> STORMS_AND_SUMMIT = List.of(
            "weather.blizzard.roar", "weather.sandstorm.roar",
            "weather.blizzard.grain", "weather.sandstorm.grain",
            "weather.hail.hard", "weather.hail.wood", "weather.hail.leaves",
            "weather.hail.snow", "weather.hail.soft", "weather.hail.water",
            "weather.hail.hit", "weather.hail.tink", "volcano.rumble");
    private static final Set<String> OTHER_LOOPS = Set.of(
            "weather.tornado.roar", "weather.hurricane.howl", "weather.rain.heavy", "weather.rain.roof",
            "weather.rain.roar", "weather.wind.bed", "weather.hail.patter");
    private static final Set<String> DRIPS = Set.of("weather.drip.canopy", "weather.drip.stone");
    private static final Set<String> PEALS_AND_GUSTS = Set.of(
            "weather.thunder.crack", "weather.thunder.close", "weather.thunder.roll", "weather.wind.gust");

    @Test void sandHitsLeaveSpaceEvenWhenDustFlickers() {
        var grains = new StormRoarAudio.SandGrains();
        assertTrue(StormRoarAudio.SAND_GAIN <= .08F);
        assertTrue(StormRoarAudio.SAND_GRAINS_PER_SECOND <= .5);
        assertTrue(StormRoarAudio.SandGrains.MIN_GAP > .69 * 20 / StormRoarAudio.SAND_MIN_PITCH);
        assertFalse(grains.play(1, 0, 0, 0));
        assertTrue(grains.play(1, 0, 1, 0));
        for (int tick = 0; tick < 32; tick++)
            assertFalse(grains.play(1, tick, tick % 2, 0));
        assertTrue(grains.play(1, 32, 1, 0));
        assertTrue(grains.play(1, 8, 1, 0));
        assertTrue(grains.play(2, 8, 1, 0));
        assertFalse(grains.play(2, 100, .001, .1));
    }

    @Test void dryCoastLoopsAndGustsHaveHeadroom() throws Exception {
        var sounds = JsonParser.parseString(Files.readString(ASSETS.resolve("sounds.json"))).getAsJsonObject();
        for (String event : List.of("ambient.sabkha.loop", "ambient.hyperarid_desert.loop", "weather.wind.gust")) {
            var variants = sounds.getAsJsonObject(event).getAsJsonArray("sounds");
            assertEquals(event.equals("weather.wind.gust") ? 3 : 1, variants.size());
            for (var variant : variants) {
                var file = variant.getAsJsonObject();
                double volume = file.get("volume").getAsDouble();
                double pitch = file.get("pitch").getAsDouble();
                assertTrue(volume > 0 && volume <= (event.equals("ambient.sabkha.loop") ? .15 : .23), event);
                assertTrue(pitch >= .6 && pitch <= .85, event);
            }
        }
    }

    @Test void allVariationsDecodeAndOnlyStormBedsStream() throws Exception {
        var sounds = JsonParser.parseString(Files.readString(ASSETS.resolve("sounds.json"))).getAsJsonObject();
        var lang = JsonParser.parseString(Files.readString(ASSETS.resolve("lang/en_us.json"))).getAsJsonObject();
        var hashes = new HashSet<String>();
        var events = new HashSet<>(STORMS_AND_SUMMIT);
        events.addAll(OTHER_LOOPS);
        events.addAll(DRIPS);
        events.addAll(PEALS_AND_GUSTS);
        assertEquals(events, sounds.keySet().stream().filter(k -> k.startsWith("weather.") || k.startsWith("volcano."))
                .collect(Collectors.toSet()), "Include new weather voices in the decoder checks");
        for (var event : events) {
            var entry = sounds.getAsJsonObject(event);
            String subtitle = "subtitles.realistic_worldgen." + event;
            assertEquals(subtitle, entry.get("subtitle").getAsString());
            assertFalse(lang.get(subtitle).getAsString().isBlank());
            boolean loop = OTHER_LOOPS.contains(event) || event.endsWith(".roar");
            var variants = entry.getAsJsonArray("sounds");
            assertEquals(loop || DRIPS.contains(event) ? 1 : 3, variants.size(), event);
            for (int i = 0; i < variants.size(); i++) {
                var file = variants.get(i).getAsJsonObject();
                assertTrue(!file.has("type") || file.get("type").getAsString().equals("file"), event);
                assertTrue(!file.has("weight") || file.get("weight").getAsInt() > 0, event);
                assertTrue(!file.has("volume") || file.get("volume").getAsDouble() > 0, event);
                String stem = "ambient/" + event.replace('.', '_') + (i == 0 ? "" : "_" + (i + 1));
                assertEquals("realistic_worldgen:" + stem, file.get("name").getAsString());
                assertEquals(loop, file.get("stream").getAsBoolean(), stem);
                var path = ASSETS.resolve("sounds/" + stem + ".ogg");
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
                assertTrue(hashes.add(HexFormat.of().formatHex(hash)), stem);
                try (var stream = new JOrbisAudioStream(new BufferedInputStream(Files.newInputStream(path)))) {
                    assertEquals(1, stream.getFormat().getChannels(), stem);
                    assertEquals(32000F, stream.getFormat().getSampleRate(), stem);
                    var meter = new Meter();
                    while (stream.readChunk(meter::sample)) assertTrue(meter.count <= 32000 * 13, stem);
                    int minSeconds = OTHER_LOOPS.contains(event) ? 6 : 10;
                    assertTrue(meter.count >= (loop ? minSeconds * 32000 : 6400), stem);
                    double ceiling = DRIPS.contains(event) || PEALS_AND_GUSTS.contains(event) ? 1 : .5;
                    assertTrue(meter.peak < ceiling && meter.energy / meter.count > .0004, stem);
                }
            }
        }
        assertEquals(56, hashes.size());
    }

    private static final class Meter {
        int count;
        double energy, peak;

        void sample(float v) {
            count++;
            energy += v * v;
            peak = Math.max(peak, Math.abs(v));
        }
    }
}
