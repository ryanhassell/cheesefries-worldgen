package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.client.TornadoSkirt.Surface;
import org.realisticworldgen.fabric.Heights;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.client.clouds.FunnelGeometryE;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.joml.Vector3fc;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * The debris of a look E tornado (TL-e): up to 700 live pieces for an EF3 at the ALL setting (EF0 200, EF1 350, EF2 500, EF3 700, EF4 900,
 * EF5 1,000), taken from what is at the axis (soil clods and dust in the soil's map colour, leaf bits tinted with foliage, grass
 * blades, splinters) plus condensation puffs and inflow dust. Two regular slots at most sample the actual outer skirt
 * after touchdown. Client-only, in its own pool outside {@link Air}'s budget, spawned
 * through the level's {@code overrideLimiter} route beyond the game's own distance (as {@link Air#draw} does), only within 200
 * blocks of the camera and only when the axis is in front of it. DECREASED keeps 40 percent, MINIMAL none. The pieces are
 * analytic ({@link TornadoDebrisParticle}); the choices here are hashes of (vortex id, tick, index), so a given tick always
 * spawns the same pieces.
 */
public final class TornadoParticles {
    /** What the spawner hands the provider for the next particle (the provider runs inside the same call). */
    static final class Ctx {
        VortexFeed.Item item;
        int kind, life, rgb;
        double th0, r0, r1, vy, ymax, size, y0;
        boolean fling;
        int[] counter;
    }

    static final Ctx CTX = new Ctx();
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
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

    /** Also called when a resource reload drops the particle queues without individual remove calls. */
    public static void clearCounters() {
        // Old particles still decrement their own arrays on removal. Detach them instead of zeroing them.
        COUNTERS.clear();
        CTX.item = null;
        CTX.counter = null;
    }

    private static double h(VortexFeed.Item it, long tick, int i, int salt) {
        return FunnelGeometryE.hash(FunnelGeometryE.mix(it.id + 77), (int) tick, i, salt);
    }

    static boolean beginTick(long tick, boolean levelChanged) {
        // A server clock correction can rewind game time without removing a single particle.
        // Skip a repeated or stale feed, but keep charging the pieces until remove() runs.
        boolean advance = tick > lastTick;
        lastTick = tick;
        if (levelChanged) clearCounters();
        return !levelChanged && advance;
    }

    static int[] counterFor(long id) {
        return COUNTERS.computeIfAbsent(id, ignored -> new int[1]);
    }

    // The feed belongs to the last render. A same-level respawn or teleport can move the
    // player before the next frame. Keep both the camera and the current pickup site in range.
    // Negative rejects the column, zero allows only ordinary debris, positive reserves eye slots.
    static int eyeSlots(VortexFeed.Item it, double cx, double cz, Vector3fc forward, double factor) {
        double limit = 200 + 2 * it.rc;
        if (it.distance > limit) return -1;
        double dx = it.ax - cx, dz = it.az - cz, current = Math.hypot(dx, dz);
        if (current > limit) return -1;
        double distance = Math.max(it.distance, current);
        if (forward != null && distance > 3 * it.rc + 40
                && (dx * forward.x() + dz * forward.z()) / Math.max(1, current) < -0.35) return -1;
        return distance < 4 * it.rc + 30 ? (int) Math.round(3 * factor) : 0;
    }

    static void tick(ClientLevel level) {
        long tick = level.getGameTime();
        boolean changed = counterLevel != null && counterLevel.get() != level;
        if (counterLevel == null || changed) counterLevel = new WeakReference<>(level);
        if (!beginTick(tick, changed)) return;
        boolean enabled = ParticleSettings.tornadoLook() == 4 && ParticleSettings.tornadoFunnelEnabled()
                && ParticleSettings.tornadoDebrisEnabled();
        if (!enabled && COUNTERS.isEmpty()) return;
        var items = StormFunnelRenderer.feedItems();
        // Count still airborne pieces after a vortex leaves the feed until their provider releases them.
        COUNTERS.entrySet().removeIf(e -> {
            if (e.getValue()[0] > 0) return false;
            for (var item : items) if (e.getKey() == item.id) return false;
            return true;
        });
        if (!enabled || items.isEmpty()) {
            CTX.item = null;
            CTX.counter = null;
            return;
        }
        var mc = Minecraft.getInstance();
        var status = mc.options.particles().get();
        if (status == ParticleStatus.MINIMAL || mc.player == null) return;
        double factor = status == ParticleStatus.ALL ? 1 : 0.4;
        var camera = mc.gameRenderer.mainCamera();
        double cx = mc.player.getX(), cy = mc.player.getEyeY(), cz = mc.player.getZ();
        daylight = Math.max(0.25, Math.min(1, 1 - 0.75 * (level.getSkyDarken() / 11F)));
        double health = AtmosphereView.healthFade();
        int handled = 0;
        for (var it : items) {
            if (handled++ >= 2) break;
            double alpha = TornadoSkirt.pickupAlpha(it, health);
            if (alpha == 0) continue;
            int slots = eyeSlots(it, cx, cz, camera.isInitialized() ? camera.forwardVector() : null, factor);
            if (slots < 0) continue;
            int ef = FunnelGeometryE.ef(it.vmax);
            double target = BASE[ef] * factor * Math.min(1, it.windFactor()) * alpha;
            int[] counter = COUNTERS.get(it.id);
            int room = Math.min((int) target - (counter == null ? 0 : counter[0]), (int) (2 * BASE[5] * factor) - live());
            if (room <= 0) continue;
            Surface axis = sample(level, it.ax, it.az);
            if (axis == null) continue;
            boolean bulk = axis.bulk() && it.kind != FunnelGeometry.KIND_WATERSPOUT;
            if (counter == null) counter = counterFor(it.id);
            // Replace regular slots, never add to the old 40 + near-eye budget.
            int near = bulk ? Math.min(room, slots) : 0;
            int deficit = Math.min(40, room - near);
            int pickups = TornadoSkirt.slots(deficit, status == ParticleStatus.DECREASED);
            double hgt = FunnelGeometryE.visualHeight(it.baseY, it.groundY);
            double rc = FunnelGeometryE.visibleRc(it.rc, it.groundY + hgt, it.groundY, it.vmax, it.kind, it.stage);
            for (int i = 0; i < pickups; i++) skirt(level, it, counter, tick, i, rc);
            if (!bulk) continue;
            rc = Math.max(4, rc);
            for (int i = pickups; i < deficit; i++) spawn(level, it, counter, tick, i, hgt, rc, false, cx, cy, cz, axis);
            for (int i = 0; i < near; i++) spawn(level, it, counter, tick, 1000 + i, hgt, rc, true, cx, cy, cz, axis);
        }
    }

    // The axis and at most two pickup columns per funnel per tick. A missing chunk is never requested.
    private static Surface sample(ClientLevel level, double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        var chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
        if (chunk == null) return null;
        int top = Heights.top(chunk, Heightmap.Types.MOTION_BLOCKING, bx, bz);
        if (top < level.getMinY()) return null;
        // Thin snow need not count in the motion-blocking heightmap.
        BlockState state = chunk.getBlockState(POS.set(bx, top + 1, bz));
        if (state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW)) top++;
        else state = chunk.getBlockState(POS.set(bx, top, bz));
        if (state.isAir()) return null;
        Surface material;
        if (state.is(Blocks.WATER)) material = Surface.WATER;
        else if (!state.getFluidState().isEmpty()) return Surface.HARD;
        else if (state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW)) material = Surface.SNOW;
        else if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) material = Surface.TREE;
        else if (state.is(Blocks.GRASS_BLOCK)) material = Surface.GRASS;
        else material = switch (WindGroundDebris.material(state)) {
            case SAND -> Surface.SAND;
            case DIRT -> Surface.SOIL;
            case GRAVEL -> Surface.GRAVEL;
            case MUD -> Surface.MUD;
            case STONE -> Surface.HARD;
            case null -> Surface.HARD;
        };
        if (material == Surface.HARD) return material;
        CTX.rgb = state.getMapColor(level, POS).col;
        CTX.y0 = top + (state.is(Blocks.SNOW) ? state.getValue(SnowLayerBlock.LAYERS) / 8.0 : 1);
        return material;
    }

    private static void skirt(ClientLevel level, VortexFeed.Item it, int[] counter, long tick, int i, double rc) {
        double u = h(it, tick, i, 1), v = h(it, tick, i, 2), w = h(it, tick, i, 3);
        double angle = 2 * Math.PI * h(it, tick, i, 4);
        double radius = TornadoSkirt.radius(it.rc, rc, it.windFactor(), u);
        double x = it.ax + radius * Math.cos(angle), z = it.az + radius * Math.sin(angle);
        Surface material = sample(level, x, z);
        if (material == null || !TornadoSkirt.lifts(material, it.kind)) return;
        var c = CTX;
        c.item = it;
        c.counter = counter;
        c.fling = false;
        c.kind = material.sprite;
        c.th0 = angle;
        c.r0 = radius;
        c.r1 = Math.max(1, radius * (.60 + .18 * w));
        c.vy = material.speed * (.85 + .30 * v);
        c.ymax = material.lift;
        c.size = material.size * (.8 + .4 * w);
        c.life = 24 + (int) (20 * v);
        c.rgb = switch (material) {
            case WATER -> tint(0xb0c8d5, .85 + .15 * w);
            case SNOW -> tint(0xd6e3ed, .85 + .15 * w);
            default -> tint(c.rgb, .75 + .25 * w);
        };
        level.addParticle(AtmosphereContent.TORNADO_DEBRIS, true, false, x, c.y0 + .12, z, 0, 0, 0);
    }

    private static int tint(int rgb, double scale) {
        double k = scale * (.45 + .55 * daylight);
        return (int) ((rgb >> 16 & 255) * k) << 16 | (int) ((rgb >> 8 & 255) * k) << 8 | (int) ((rgb & 255) * k);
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

    private static void spawn(ClientLevel level, VortexFeed.Item it, int[] counter, long tick, int i, double hgt, double rc, boolean nearEye,
                              double cx, double cy, double cz, Surface axis) {
        double u = h(it, tick, i, 1), v = h(it, tick, i, 2), w = h(it, tick, i, 3), q = h(it, tick, i, 4);
        double ground = it.groundY;
        var c = CTX;
        c.item = it;
        c.counter = counter;
        c.fling = false;
        c.th0 = q * Math.PI * 2;
        int kind;
        double x, y, z;
        if (nearEye) {
            kind = axis.piece(u < 0.55 ? 3 : u < 0.8 ? 0 : u < 0.9 ? 2 : 4);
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
            kind = axis.piece(kind);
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
