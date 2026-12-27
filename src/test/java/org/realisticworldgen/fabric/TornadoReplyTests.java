package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.Perturbations;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereCommands.*;

class TornadoReplyTests {
    @Test void hereReportsTheBirthAnchorWithoutPromisingATrackOrTouchdown() {
        // Small 847. The surface sample suggested 255 degrees and 2.8 m/s. The funnel actually began at 269 degrees.
        String reply = tornadoReply(5, true, 254.634, 2.813, false);
        assertEquals("Tornado EF5 (peak gust about 93 m/s) forming over the next ~15 s. "
                + "The funnel starts 400 blocks upwind of the command point (west in calm air). "
                + "Use /weather query for the current position.", reply);
        assertEquals(reply, tornadoReply(99, true, Double.NaN, 0, false));
    }

    @Test void distantPlacementBelongsToTheParentAndTheEvictionNoticeSurvives() {
        String reply = tornadoReply(-1, false, 90, Double.NaN, true);
        assertEquals("Tornado EF0 (peak gust about 33 m/s) forming over the next ~15 s. "
                + "The parent storm starts 6000 blocks upwind of the command point (west in calm air). "
                + "Use /weather query for the current position. "
                + "The limit of " + Perturbations.CAP + " commands was full. The oldest was replaced.", reply);
        assertEquals(reply, tornadoReply(0, false, 180, 7, true));
    }

    @Test void translatedComponentsAndEnglishFallbackAgreeForEveryRating() throws IOException {
        var lang = JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json")));
        String prefix = "message.realistic_worldgen.weather.tornado.";
        for (boolean here : new boolean[]{true, false}) {
            String key = prefix + (here ? "here" : "distant");
            String pattern = lang.getAsJsonObject().get(key).getAsString();
            for (int ef = 0; ef <= 5; ++ef) {
                String gust = String.format(Locale.ROOT, "%.0f", Perturbations.efMid(ef));
                int distance = here ? 400 : 6000;
                var expected = Component.translatableWithFallback(key, pattern, ef, gust, distance);
                assertEquals(expected, tornadoNotice(ef, here, false));
                assertEquals(String.format(Locale.ROOT, pattern, ef, gust, distance), tornadoReply(ef, here, 0, 0, false));
                String replace = prefix + "replaced";
                expected.append(" ").append(Component.translatableWithFallback(replace,
                        lang.getAsJsonObject().get(replace).getAsString(), Perturbations.CAP));
                assertEquals(expected, tornadoNotice(ef, here, true));
            }
        }
    }
}
