package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.StormWarningPolicy.*;

class StormContactTests {
    @Test void recedingCoreUsesGroundCentreAndWrappedDistanceEvenDuringFade() {
        var v = new VortexView();
        v.kind = KIND_BAND_TORNADO;
        v.touchdown = true;
        v.presence = 1;
        v.radius = 20;
        v.cx = 15;
        v.vx = 1;
        var views = List.of(v);
        var present = StormWarningService.scan(views, 1009, 0, 1024);
        assertNull(present.nearest());
        assertTrue(present.contact());
        assertFalse(StormWarningService.scan(views, 1008.99, 0, 1024).contact());
        v.presence = .05792f;
        assertTrue(StormWarningService.scan(views, 1009, 0, 1024).contact());
        v.presence = .05f;
        assertFalse(StormWarningService.scan(views, 1009, 0, 1024).contact());
        v.presence = 1;
        v.touchdown = false;
        assertFalse(StormWarningService.scan(views, 1009, 0, 1024).contact());
    }

    @Test void recedingFunnelCannotReplaceARealHurricaneReading() {
        var v = new VortexView();
        v.kind = KIND_TORNADO;
        v.touchdown = true;
        v.radius = 20;
        v.cx = 7;
        v.vx = 1;
        var h = new VortexView();
        h.kind = KIND_CYCLONE;
        h.x = 10000;
        h.vx = 1;
        h.vmax = 42;
        h.presence = v.presence = 1;
        var both = StormWarningService.scan(List.of(v, h), 0, 0, 0);
        assertTrue(both.contact());
        assertEquals(Kind.HURRICANE, both.nearest().kind());
        assertTrue(Double.isNaN(both.nearest().etaSeconds()));
    }

    @Test void aDescendingFunnelBeyondTheEtaLimitChangesOnlyTheClearText() throws IOException {
        // Small 847, EF5 here at 5632.5, 1536.5. The track slows and the funnel is still descending at tick 800.
        var v = new VortexView();
        v.kind = KIND_TORNADO;
        v.cx = -397.1f;
        v.cz = 31.3f;
        v.vx = 1.19f;
        v.vz = -.04f;
        v.radius = 62.8f;
        v.vmax = 89;
        v.funnelReach = .9f;
        var views = List.of(v);
        var scan = StormWarningService.scan(views, 0, 0, 0);
        assertNull(scan.nearest());
        assertFalse(scan.contact());
        var state = new PlayerState();
        assertTrue(decide(state, true, assess(KIND_TORNADO, 0, -396, -23, 4.98, -.17), 460).chime());
        for (long tick = 600; tick < 800; tick += 20) {
            assertEquals(Action.NONE, decide(state, true, scan.nearest(), tick, scan.contact()).action());
        }
        var clear = decide(state, true, scan.nearest(), 800, scan.contact());
        assertEquals(Action.CLEAR, clear.action());
        assertFalse(clear.chime());
        var lang = JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json")));
        String key = "message.realistic_worldgen.storm_warning.funnel_nearby";
        String line = "Tornado funnel nearby. Check local conditions.";
        assertEquals(line, lang.getAsJsonObject().get(key).getAsString());
        assertEquals(Component.translatableWithFallback(key, line), StormWarningService.overlay(clear, views, 0, 0, 0));
        assertEquals(Action.NONE, decide(state, true, null, 820).action());
        var warning = decide(state, true, assess(KIND_TORNADO, 92.5, -352, 26, 1.19, -.04), 940);
        assertTrue(warning.chime());
        var m = warning.message();
        assertEquals(Component.translatableWithFallback(m.template().key, m.template().english, m.args().toArray()),
                StormWarningService.overlay(warning, views, 0, 0, 0));
    }

    @Test void aRecedingBandFunnelUsesTheWrappedGroundPositionAndOnlyWhilePresent() {
        var v = new VortexView();
        v.kind = KIND_BAND_TORNADO;
        v.touchdown = true;
        v.cx = 100;
        v.vx = 1;
        v.radius = 20;
        v.vmax = 46;
        var views = List.of(v);
        var clear = new Decision(Action.CLEAR, new Message(Template.CLEAR, List.of()), false);
        var normal = Component.translatableWithFallback(Template.CLEAR.key, Template.CLEAR.english);
        assertEquals(normal, StormWarningService.overlay(clear, views, 1548, 0, 2048));
        assertNotEquals(normal, StormWarningService.overlay(clear, views, 1549, 0, 2048));
        assertEquals(normal, StormWarningService.overlay(clear, views, 1549, 0, 0));
        v.presence = .49f;
        assertEquals(normal, StormWarningService.overlay(clear, views, 1549, 0, 2048));
        v.presence = 1;
        v.vmax = 0;
        assertEquals(normal, StormWarningService.overlay(clear, views, 1549, 0, 2048));
        v.vmax = 46;
        v.kind = KIND_LANDSPOUT;
        assertEquals(normal, StormWarningService.overlay(clear, views, 1549, 0, 2048));
    }
}
