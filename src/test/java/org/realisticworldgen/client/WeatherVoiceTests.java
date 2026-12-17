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

import static org.junit.jupiter.api.Assertions.*;

class WeatherVoiceTests {
    private static final Path ASSETS = Path.of("src/main/resources/assets/realistic_worldgen");
    private static final List<String> EVENTS = List.of(
            "weather.blizzard.roar", "weather.sandstorm.roar",
            "weather.blizzard.grain", "weather.sandstorm.grain",
            "weather.hail.hard", "weather.hail.wood", "weather.hail.leaves",
            "weather.hail.snow", "weather.hail.soft", "weather.hail.water",
            "weather.hail.hit", "weather.hail.tink", "volcano.rumble");

    @Test void allVariationsDecodeAndOnlyStormBedsStream() throws Exception {
        var sounds = JsonParser.parseString(Files.readString(ASSETS.resolve("sounds.json"))).getAsJsonObject();
        var lang = JsonParser.parseString(Files.readString(ASSETS.resolve("lang/en_us.json"))).getAsJsonObject();
        var hashes = new HashSet<String>();
        for (var event : EVENTS) {
            var entry = sounds.getAsJsonObject(event);
            String subtitle = "subtitles.realistic_worldgen." + event;
            assertEquals(subtitle, entry.get("subtitle").getAsString());
            assertFalse(lang.get(subtitle).getAsString().isBlank());
            boolean loop = event.endsWith(".roar");
            var variants = entry.getAsJsonArray("sounds");
            assertEquals(loop ? 1 : 3, variants.size(), event);
            for (int i = 0; i < variants.size(); i++) {
                var file = variants.get(i).getAsJsonObject();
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
                    assertTrue(meter.count >= (loop ? 320000 : 6400), stem);
                    assertTrue(meter.peak < .5 && meter.energy / meter.count > .0004, stem);
                }
            }
        }
        assertEquals(35, hashes.size());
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
