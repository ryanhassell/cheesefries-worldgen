package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.client.clouds.FunnelGeometryE;
import org.realisticworldgen.fabric.AtmosphereContent;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * The debris of a look E tornado (TL-e): up to 700 live pieces for an EF3 at the ALL setting (EF0 200, EF1 350, EF2 500, EF3 700, EF4 900,
 * EF5 1,000), taken from what is at the axis (soil clods and dust in the soil's map colour, leaf bits tinted with foliage, grass
 * blades, splinters) plus condensation puffs and inflow dust. Client-only, in its own pool outside {@link Air}'s budget, spawned
 * through the level's {@code overrideLimiter} route beyond the game's own distance (as {@link Air#draw} does), only within 200
 * blocks of the camera and only when the axis is in front of it. DECREASED keeps 40 percent, MINIMAL none. The pieces are
 * analytic ({@link TornadoDebrisParticle}); the choices here are hashes of (vortex id, tick, index), so a given tick always
 * spawns the same pieces.
 */
final class TornadoParticles {
    /** What the spawner hands the provider for the next particle (the provider runs inside the same call). */
    static final class Ctx {
        VortexFeed.Item item;
        int kind, life, rgb;
        double th0, r0, r1, vy, ymax, size;
        boolean fling;
        int[] counter;
    }

    static final Ctx CTX = new Ctx();
    private static final int[] BASE = {200, 350, 500, 700, 900, 1000};
    private static final double[] SHARE = {0.42, 0.15, 0.15, 0.12, 0.06, 0.04, 0.06};
    private static final Map<Long, int[]> COUNTERS = new HashMap<>();
    private static WeakReference<ClientLevel> counterLevel;
    private static long lastTick = Long.MIN_VALUE;
    private static double daylight = 1;

    private TornadoParticles() {}

    /** Pieces alive now (for the fixture log). */
    static int live() {
        int n = 0;
        for (var c : COUNTERS.values()) n += c[0];
        return n;
    }

    private static void clearCounters() {
        // Old particles still decrement their own arrays on removal. Detach them instead of zeroing them.
        COUNTERS.clear();
        CTX.item = null;
        CTX.counter = null;
    }

    private static double h(VortexFeed.Item it, long tick, int i, int salt) {
        return FunnelGeometryE.hash(FunnelGeometryE.mix(it.id + 77), (int) tick, i, salt);
    }

    static void tick(ClientLevel level) {
        long tick = level.getGameTime();
        boolean changed = counterLevel != null && counterLevel.get() != level;
        if (counterLevel == null || changed) counterLevel = new WeakReference<>(level);
        boolean rewound = tick < lastTick;
        lastTick = tick;
        if (changed || rewound) {
            clearCounters();
            return; // The renderer may still be publishing the previous tick's feed.
        }
        boolean enabled = ParticleSettings.tornadoLook() == 4 && ParticleSettings.tornadoDebrisEnabled();
        if (!enabled && COUNTERS.isEmpty()) return;
        var items = StormFunnelRenderer.feedItems();
        if (items.isEmpty()) {
            clearCounters();
            return;
        }
        COUNTERS.keySet().removeIf(id -> { for (var it : items) if (it.id == id) return false; return true; });
        if (!enabled) return;
        var mc = Minecraft.getInstance();
        var status = mc.options.particles().get();
        if (status == ParticleStatus.MINIMAL || mc.player == null) return;
        double factor = status == ParticleStatus.ALL ? 1 : 0.4;
        var camera = mc.gameRenderer.mainCamera();
        double cx = mc.player.getX(), cy = mc.player.getEyeY(), cz = mc.player.getZ();
        daylight = Math.max(0.25, Math.min(1, 1 - 0.75 * (level.getSkyDarken() / 11F)));
        int handled = 0;
        for (var it : items) {
            if (handled++ >= 2) break;
            if (it.distance > 200 + 2 * it.rc || Double.isNaN(it.groundY) || it.reach < 0.3 || it.alpha < 0.3) continue;
            if (camera.isInitialized()) {
                var fw = camera.forwardVector();
                double dx = it.ax - cx, dz = it.az - cz, dl = Math.max(1, Math.hypot(dx, dz));
                if (it.distance > 3 * it.rc + 40 && (dx * fw.x() + dz * fw.z()) / dl < -0.35) continue;
            }
            int[] counter = COUNTERS.computeIfAbsent(it.id, k -> new int[1]);
            int ef = FunnelGeometryE.ef(it.vmax);
            double target = BASE[ef] * factor * Math.min(1, it.windFactor()) * Math.min(1, it.alpha);
            int room = (int) target - counter[0];
            if (room <= 0) continue;
            // Reserve near-eye leaf bits and dust within the same live target, even for the last free slot.
            int near = it.distance < 4 * it.rc + 30 ? Math.min(room, (int) Math.round(3 * factor)) : 0;
            int deficit = Math.min(40, room - near);
            double hgt = FunnelGeometryE.visualHeight(it.baseY, it.groundY);
            for (int i = 0; i < deficit; i++) spawn(level, it, counter, tick, i, hgt, false, cx, cy, cz);
            for (int i = 0; i < near; i++) spawn(level, it, counter, tick, 1000 + i, hgt, true, cx, cy, cz);
        }
    }

    private static int soilRgb(VortexFeed.Item it, double k) {
        int out = 0;
        for (int sh = 16; sh >= 0; sh -= 8) {
            double base = (it.groundRgb >> sh & 255) * 0.75 + (FunnelGeometry.DUST >> sh & 255) * 0.25;
            out = out << 8 | Math.max(0, Math.min(255, (int) Math.round(base * k * (0.45 + 0.55 * daylight))));
        }
        return out;
    }

    private static int leafRgb(double u) {
        double k = 0.45 + 0.55 * daylight;
        int r = (int) ((70 + 60 * u) * k), g = (int) ((110 + 40 * u) * k), b = (int) (45 * k);
        return r << 16 | g << 8 | b;
    }

    private static void spawn(ClientLevel level, VortexFeed.Item it, int[] counter, long tick, int i, double hgt, boolean nearEye,
                              double cx, double cy, double cz) {
        double u = h(it, tick, i, 1), v = h(it, tick, i, 2), w = h(it, tick, i, 3), q = h(it, tick, i, 4);
        double rc = Math.max(4, FunnelGeometryE.visibleRc(it.rc, it.groundY + FunnelGeometryE.visualHeight(it.baseY, it.groundY), it.groundY, it.vmax, it.kind, it.stage)); // the radius the funnel is drawn with
        double ground = it.groundY;
        var c = CTX;
        c.item = it;
        c.counter = counter;
        c.fling = false;
        c.th0 = q * Math.PI * 2;
        int kind;
        double x, y, z;
        if (nearEye) {
            kind = u < 0.55 ? 3 : u < 0.8 ? 0 : u < 0.9 ? 2 : 4;
            x = cx + (v - 0.5) * 24;
            z = cz + (w - 0.5) * 24;
            y = cy + (q - 0.6) * 9;
            double dx = x - it.ax, dz = z - it.az;
            c.r0 = Math.max(2, Math.hypot(dx, dz));
            c.r1 = c.r0;
            c.th0 = Math.atan2(dz, dx);
            c.vy = 0.3 + 1.2 * u;
            c.ymax = 3 + 8 * w;
            c.life = 50 + (int) (50 * v);
        } else {
            double s = u;
            kind = s < SHARE[0] ? 0 : s < SHARE[0] + SHARE[1] ? 1 : s < 0.72 ? 2 : s < 0.84 ? 3 : s < 0.90 ? 4 : s < 0.94 ? 5 : 6;
            if (kind == 6) {
                c.r0 = 3 * rc;
                c.r1 = 1.2 * rc;
                c.vy = 0.5 + 1.5 * v;
                c.ymax = 4 * w;
                c.life = 70 + (int) (60 * q);
                y = ground + 0.3;
            } else if (kind == 0) {
                c.r0 = (1.0 + 0.8 * v) * rc;
                c.r1 = c.r0 * 1.3;
                c.vy = 1 + 2 * w;
                c.ymax = 0.35 * hgt;
                c.life = 80 + (int) (60 * q);
                y = ground + 1 + 3 * w;
            } else if (kind == 1) {
                c.r0 = (0.5 + 0.8 * v) * rc * 0.7;
                c.r1 = c.r0 * 1.2;
                c.vy = 1 + 2 * w;
                c.ymax = 0.8 * hgt;
                c.life = 70 + (int) (60 * q);
                y = ground + (0.05 + 0.5 * w) * hgt;
            } else {
                c.r0 = rc * (0.15 + 0.7 * v);
                c.r1 = c.r0 * 2.2;
                c.vy = (kind == 3 ? 3 : 2) + 4 * w;
                c.ymax = (kind == 3 ? 0.6 : 0.3) * hgt;
                c.life = 70 + (int) (70 * q);
                c.fling = kind == 3 && w < 0.2;
                y = ground + 1 + 2 * v;
            }
            x = it.ax + c.r0 * Math.cos(c.th0);
            z = it.az + c.r0 * Math.sin(c.th0);
        }
        c.kind = kind;
        c.size = switch (kind) {
            case 0 -> 1.5 + 3.5 * v;
            case 1 -> 2 + 3 * v;
            case 2 -> 0.2 + 0.15 * v;
            case 3 -> 0.2 + 0.1 * v;
            case 4 -> 0.2 + 0.1 * v;
            case 5 -> 0.25 + 0.15 * v;
            default -> 1 + 2 * v;
        };
        c.rgb = switch (kind) {
            case 0, 6 -> soilRgb(it, 0.55 + 0.35 * w);
            case 1 -> {
                int g = (int) (215 * (0.55 + 0.45 * daylight));
                yield g << 16 | g << 8 | (int) (g * 1.03 > 255 ? 255 : g * 1.03);
            }
            case 2 -> soilRgb(it, 0.4 + 0.3 * w);
            case 3 -> leafRgb(w);
            case 4 -> leafRgb(0.7 + 0.3 * w);
            default -> soilRgb(it, 0.9);
        };
        level.addParticle(AtmosphereContent.TORNADO_DEBRIS, true, false, x, y, z, 0, 0, 0);
    }
}
