package org.realisticworldgen.fabric;

import net.minecraft.network.chat.Component;
import org.realisticworldgen.planet.Year;

import java.util.LinkedHashMap;
import java.util.Map;

/** Recent, server-thread observations in one level. No level, player or frame is retained. */
final class ThermometerSpells {
    static final int MAX_CELLS = 512;
    static final double DEPARTURE_C = 7;
    static final long DURATION = Year.TICKS_A_DAY / 4;
    private static final long MAX_GAP = ThermometerBlock.UPDATE_TICKS + 20;

    enum Label {
        HEATWAVE("heatwave", "%s °C · Heatwave (%s °C above normal)"),
        WARM("warm_spell", "%s °C · Warm spell (%s °C above normal)"),
        COLD("cold_snap", "%s °C · Cold snap (%s °C below normal)");

        final String key;
        final String fallback;

        Label(String name, String fallback) {
            this.key = "block.realistic_worldgen.thermometer." + name;
            this.fallback = fallback;
        }
    }

    record Notice(Label label, long degrees) {
        Component message(ThermometerReading.Reading reading) {
            return Component.translatableWithFallback(label.key, label.fallback,
                    reading.formattedCelsius(), Long.toString(degrees));
        }
    }

    private record Run(long source, long start, long last, long game, boolean warm) {}

    private final Map<Integer, Run> runs = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Run> entry) {
            return size() > MAX_CELLS;
        }
    };

    // Held frames can still supply an air reading, but cannot establish a spell.
    static boolean live(AtmosphereService.AtmosphereSnapshot snapshot, long tick) {
        if (snapshot == null || snapshot.health() != AtmosphereService.Health.RUNNING) return false;
        var a = snapshot.frameA();
        var b = snapshot.frameB();
        var ahead = snapshot.frameAhead();
        if (a == null || b == null || a.sourceId() != b.sourceId() || b.tick() <= a.tick() || tick < a.tick()) return false;
        if (tick <= b.tick()) return true;
        return ahead != null && ahead.sourceId() == b.sourceId() && tick <= ahead.tick();
    }

    // SurfaceAir has already removed the normal seasonal and time-of-day variation.
    // Count elapsed weather time, never clicks. Gaps, jumps and reloads break the run.
    Notice observe(int cell, long source, long tick, long game, double anomaly, double localAir) {
        if (!Double.isFinite(anomaly) || Math.abs(anomaly) < DEPARTURE_C || !Double.isFinite(localAir)) {
            runs.remove(cell);
            return null;
        }
        boolean warm = anomaly > 0;
        var last = runs.get(cell);
        boolean continuous = last != null && last.source == source && last.warm == warm
                && tick >= last.last && tick - last.last <= MAX_GAP && tick - last.last == game - last.game;
        long start = continuous ? last.start : tick;
        runs.put(cell, new Run(source, start, tick, game, warm));
        if (tick - start < DURATION) return null;
        // A large winter thaw need not mean hot air at this elevation.
        Label label = !warm ? Label.COLD : localAir >= 30 ? Label.HEATWAVE : Label.WARM;
        return new Notice(label, Math.round(Math.abs(anomaly)));
    }
}
