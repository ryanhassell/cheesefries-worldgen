package org.realisticworldgen.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import net.minecraft.client.resources.sounds.SoundEventRegistration;
import net.minecraft.client.resources.sounds.SoundEventRegistrationSerializer;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereContent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class SoundRegistryTests {
    private static final Path ASSETS = Path.of("src/main/resources/assets/realistic_worldgen");

    @Test void everyRegisteredSoundHasASubtitleAndEveryClipHasAnOwner() throws Exception {
        var sounds = JsonParser.parseString(Files.readString(ASSETS.resolve("sounds.json"))).getAsJsonObject();
        var lang = JsonParser.parseString(Files.readString(ASSETS.resolve("lang/en_us.json"))).getAsJsonObject();
        // Set.of also rejects duplicate registry keys.
        assertEquals(Set.of(AtmosphereContent.AMBIENT), sounds.keySet());
        assertFalse(sounds.has("mob.dung_beetle.shove"), "The beetle contest was retired");
        var folder = ASSETS.resolve("sounds");
        var referenced = new HashSet<Path>();
        for (var id : sounds.keySet()) {
            var event = sounds.getAsJsonObject(id);
            String subtitle = "subtitles.realistic_worldgen." + id;
            assertEquals(subtitle, event.get("subtitle").getAsString(), id);
            assertTrue(lang.has(subtitle) && !lang.get(subtitle).getAsString().isBlank(), subtitle);
            var variants = event.getAsJsonArray("sounds");
            assertFalse(variants.isEmpty(), id);
            for (var variant : variants) {
                var entry = variant.getAsJsonObject();
                String name = entry.get("name").getAsString();
                if (entry.has("type") && entry.get("type").getAsString().equals("event")) {
                    assertTrue(name.startsWith("minecraft:"), id);
                    continue;
                }
                assertTrue(name.startsWith("realistic_worldgen:"), id);
                referenced.add(folder.resolve(name.substring(name.indexOf(':') + 1) + ".ogg"));
            }
        }
        try (var paths = Files.walk(folder)) {
            var shipped = paths.filter(p -> p.toString().endsWith(".ogg")).collect(Collectors.toSet());
            assertEquals(referenced, shipped);
        }
    }

    @Test void catchmentRainReachesItsSurveyedRidgeFromSilentStart() throws Exception {
        var events = JsonParser.parseString(Files.readString(ASSETS.resolve("sounds.json"))).getAsJsonObject();
        var event = events.getAsJsonObject("water.catchment.rain");
        var gson = new GsonBuilder().registerTypeAdapter(SoundEventRegistration.class,
                new SoundEventRegistrationSerializer()).create();
        var sounds = gson.fromJson(event, SoundEventRegistration.class).getSounds();
        assertEquals(1, sounds.size());
        var clip = sounds.getFirst();
        assertEquals("realistic_worldgen:ambient/water_catchment_rain", clip.getLocation().toString());
        assertTrue(clip.shouldStream());
        var random = RandomSource.create(146);
        assertEquals(1F, clip.getVolume().sample(random));
        assertEquals(1F, clip.getPitch().sample(random));
        // SoundEngine fixes the linear range when this loop starts at zero gain, before WaterVoice ramps.
        assertEquals((float) Catchment.CATCH_FAR, clip.getAttenuationDistance(0F));
        assertEquals((float) Catchment.CATCH_FAR, clip.getAttenuationDistance(Catchment.ROAR));
    }

    @Test void closeRangeAndQuietEffectsKeepTheirPlaybackSettings() throws Exception {
        var events = JsonParser.parseString(Files.readString(ASSETS.resolve("sounds.json"))).getAsJsonObject();
        var clamp = events.getAsJsonObject("mob.freshwater_mussel.clamp").getAsJsonArray("sounds");
        for (var take : clamp) assertEquals(8, take.getAsJsonObject().get("attenuation_distance").getAsInt());
        var steps = events.getAsJsonObject("mob.lava_lizard.step").getAsJsonArray("sounds");
        assertEquals(3, steps.size());
        for (var take : steps) {
            var step = take.getAsJsonObject();
            assertTrue(step.get("name").getAsString().startsWith("realistic_worldgen:ambient/mob_lava_lizard_step"));
            assertEquals(.5, step.get("volume").getAsDouble());
        }
    }
}
