package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Phase 2, task P2-9: what the client shows of the atmosphere's lightning flashes ({@link AtmosphereView#player()}'s
 * {@code flashes}, the same list the server strikes real bolts from), on planet levels.
 * On any other level nothing here runs.
 *
 * <ul>
 *   <li><b>Sky flash.</b> An intra-cloud flash within {@value #SKY_FLASH_RANGE} blocks, seen from under open sky, lights
 *       the sky for {@value #SKY_FLASH_TICKS} ticks (vanilla's own {@code setSkyFlashTime}).</li>
 *   <li><b>Client bolt.</b> A cloud-to-ground flash is drawn as bolt geometry from the cloud base to the ground for
 *       {@value #BOLT_LIFE} ticks ({@link BoltParticle}'s far form, a chain of lit segments). It is drawn
 *       {@value #DELAY_TICKS} ticks after the flash and dropped when a vanilla bolt entity stands within
 *       {@value #DROP_RADIUS} blocks of the flash, because the server strikes a real bolt for most flashes near players and
 *       a second drawing over a real bolt would double it.</li>
 * </ul>
 *
 * <p>Deviation from the plan text, recorded for review: the plan delays and drops only flashes within 160 blocks and draws
 * farther ones at once. The server, however, strikes real bolts anywhere in an entity-ticking chunk (up to the simulation
 * distance, past 160 blocks), so an immediate far drawing could double a real bolt. Every ground flash therefore takes the
 * 3-tick delay and the drop rule ({@link #delayed} stays the plan's 160-block predicate for the record and for the tests);
 * three ticks are not perceptible for a bolt hundreds of blocks away.
 *
 * <p>The rules ({@link #classify}, {@link Queue}, {@link #path}) are pure and tested; {@link #tick} is the glue.
 */
public final class AtmosphereFlashes {
    private AtmosphereFlashes() {}

    /** Intra-cloud flashes light the sky within this horizontal range (6 km). */
    public static final double SKY_FLASH_RANGE = 6_000;
    /** Ticks the sky stays lit by a flash (vanilla's value for a bolt). */
    public static final int SKY_FLASH_TICKS = 2;
    /** Ground flashes closer than this are the server's real bolts' territory (the plan's delay rule). */
    public static final double NEAR_BOLT = 160;
    /** A client bolt is dropped when a vanilla bolt stands within this many blocks of the flash. */
    public static final double DROP_RADIUS = 48;
    /** Ticks between a ground flash and its drawing, so a real bolt can arrive first. */
    public static final int DELAY_TICKS = 3;
    /** Ticks a client bolt stands. */
    public static final int BOLT_LIFE = 6;
    /** Segments of a bolt: at least this many, at most {@link #MAX_SEGMENTS}. */
    static final int MIN_SEGMENTS = 8, MAX_SEGMENTS = 100;

    /** What to do with a flash. */
    public enum Action { NONE, SKY_FLASH, BOLT }

    /**
     * The action for one flash seen from {@code (camX, camZ)}: a ground flash is a bolt at any distance; an intra-cloud flash
     * within {@link #SKY_FLASH_RANGE} lights the sky when the viewer is under open sky.
     */
    public static Action classify(FlashEvent f, double camX, double camZ, boolean openSky) {
        return classify(f, camX, camZ, openSky, null);
    }

    static Action classify(FlashEvent f, double camX, double camZ, boolean openSky, WeatherFrame frame) {
        if (f.cloudToGround()) return Action.BOLT;
        double d = AtmosphereSkyMapping.flashDistance(f.x(), f.z(), camX, camZ, frame);
        return openSky && d <= SKY_FLASH_RANGE ? Action.SKY_FLASH : Action.NONE;
    }

    /** The plan's rule for a flash within 160 blocks: delayed and droppable (see the class note). */
    public static boolean delayed(FlashEvent f, double camX, double camZ) {
        return f.cloudToGround() && Math.hypot(f.x() - camX, f.z() - camZ) < NEAR_BOLT;
    }

    /** Asks whether a vanilla bolt stands within {@link #DROP_RADIUS} blocks (horizontally) of a column. */
    @FunctionalInterface
    public interface BoltNear {
        boolean near(double x, double z, double radius);
    }

    /** Receives what the queue decides. */
    public interface Sink {
        void drawBolt(FlashEvent flash);
    }

    /** Ground flashes waiting for their delay. Client thread. */
    public static final class Queue {
        private record Pending(long due, FlashEvent flash) {}
        private final List<Pending> pending = new ArrayList<>();
        private int drawn;
        private int dropped;

        public int drawn() {
            return drawn;
        }

        public int dropped() {
            return dropped;
        }

        public int size() {
            return pending.size();
        }

        public void clear() {
            pending.clear();
        }

        /** Takes a ground flash seen at {@code now}; it is due {@link #DELAY_TICKS} ticks later. */
        public void offer(FlashEvent f, long now) {
            pending.add(new Pending(now + DELAY_TICKS, f));
        }

        /** Draws every flash due at {@code now} unless a vanilla bolt stands within {@link #DROP_RADIUS} of it. */
        public void drain(long now, BoltNear vanilla, Sink sink) {
            drain(now, null, 0, 0, vanilla, (flash, x, z) -> sink.drawBolt(flash));
        }

        @FunctionalInterface
        interface LocalSink {
            void drawBolt(FlashEvent flash, double x, double z);
        }

        // A viewer can cross the seam during the delay. Check for a real bolt and draw
        // at the same current image, keeping the canonical flash for the path seed.
        void drain(long now, WeatherFrame frame, double eyeX, double eyeZ, BoltNear vanilla, LocalSink sink) {
            for (int i = 0; i < pending.size(); ) {
                Pending p = pending.get(i);
                if (p.due() > now) {
                    i++;
                    continue;
                }
                pending.remove(i);
                double x = AtmosphereSkyMapping.nearest(p.flash().x(), eyeX, frame, true);
                double z = AtmosphereSkyMapping.nearest(p.flash().z(), eyeZ, frame, false);
                if (vanilla.near(x, z, DROP_RADIUS)) {
                    dropped++;
                } else {
                    drawn++;
                    sink.drawBolt(p.flash(), x, z);
                }
            }
        }
    }

    /** The geometry of one client bolt: points from the cloud base to the ground, and the quad size of each segment. */
    public record Path(double[] x, double[] y, double[] z, double size) {
        public int points() {
            return y.length;
        }
    }

    /**
     * A bolt from {@code (f.x, f.y, f.z)} down to {@code (f.x, groundY, f.z)}: a jagged channel whose sideways wander is
     * zero at both ends and seeded by the flash alone (every client draws the same bolt). {@code distance} is the viewer's
     * distance, which sets the quad size so a bolt far away is still a visible thin line. Null when the cloud base is not
     * clearly above the ground.
     */
    public static Path path(FlashEvent f, double groundY, double distance) {
        double length = f.y() - groundY;
        if (!(length > 8) || !Double.isFinite(length)) return null;
        int n = Math.max(MIN_SEGMENTS, Math.min(MAX_SEGMENTS, (int) Math.ceil(length / 12)));
        SplittableRandom r = new SplittableRandom(f.cellId() * 0x9E3779B97F4A7C15L ^ f.tick() * 31
                ^ Double.doubleToLongBits(f.x()) ^ Double.doubleToLongBits(f.z()) * 7);
        double[] xs = new double[n + 1], ys = new double[n + 1], zs = new double[n + 1];
        double wander = Math.min(60, length * 0.06), reach = Math.min(120, length * 0.07);
        double ox = 0, oz = 0;
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            ox += (r.nextDouble() - 0.5) * wander * 0.7;
            oz += (r.nextDouble() - 0.5) * wander * 0.7;
            ox = Math.max(-reach, Math.min(reach, ox));
            oz = Math.max(-reach, Math.min(reach, oz));
            double envelope = Math.sin(Math.PI * t);
            xs[i] = f.x() + ox * envelope;
            zs[i] = f.z() + oz * envelope;
            ys[i] = f.y() - length * t;
        }
        double spacing = length / n;
        double size = Math.max(spacing * 0.9, Math.min(distance * 0.004, 40));
        return new Path(xs, ys, zs, Math.max(1.5, size));
    }

    // ---- Minecraft glue -----------------------------------------------------------------------------------------------

    private static final Queue QUEUE = new Queue();
    private static long lastGameTime = Long.MIN_VALUE;
    private static long lastGeneration = Long.MIN_VALUE;

    /** Once per client level tick, after {@link AtmosphereView#tick}. */
    public static void tick(ClientLevel level) {
        var minecraft = Minecraft.getInstance();
        var player = minecraft.player;
        if (player == null || !AtmosphereFacade.active(level)) {
            QUEUE.clear();
            lastGameTime = Long.MIN_VALUE;
            return;
        }
        AtmosphereNow now = AtmosphereView.player();
        if (!now.ready()) return;
        if (now.generation() != lastGeneration) {
            QUEUE.clear();
            lastGeneration = now.generation();
        }
        long game = level.getGameTime();
        Vec3 eye = player.getEyePosition();
        WeatherFrame frame = now.frameB() != null ? now.frameB() : now.frameA();
        if (now.gameTime() != lastGameTime) {
            lastGameTime = now.gameTime();
            boolean open = level.canSeeSky(BlockPos.containing(eye));
            for (FlashEvent f : now.flashes()) {
                switch (classify(f, eye.x, eye.z, open, frame)) {
                    case SKY_FLASH -> level.setSkyFlashTime(SKY_FLASH_TICKS);
                    case BOLT -> QUEUE.offer(f, game);
                    case NONE -> { }
                }
            }
        }
        if (QUEUE.size() == 0) return;
        QUEUE.drain(game, frame, eye.x, eye.z, (x, z, radius) -> vanillaBoltNear(level, x, z, radius),
                (flash, x, z) -> draw(level, flash, eye, x, z));
    }

    private static boolean vanillaBoltNear(ClientLevel level, double x, double z, double radius) {
        AABB box = new AABB(x - radius, level.getMinY(), z - radius, x + radius, level.getMaxY() + 1, z + radius);
        for (LightningBolt bolt : level.getEntitiesOfClass(LightningBolt.class, box)) {
            if (Math.hypot(bolt.getX() - x, bolt.getZ() - z) <= radius) return true;
        }
        return false;
    }

    private static void draw(ClientLevel level, FlashEvent flash, Vec3 eye, double x, double z) {
        if (Minecraft.getInstance().options.particles().get() == ParticleStatus.MINIMAL) return;
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        double ground = level.getChunkSource().hasChunk(bx >> 4, bz >> 4)
                ? Heights.free(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz)
                : Math.min(eye.y, flash.y() - 100);
        Path p = path(flash, ground, Math.hypot(x - eye.x, z - eye.z));
        if (p == null) return;
        double dx = x - flash.x(), dz = z - flash.z();
        for (int i = 0; i < p.points(); i++) {
            // dx is the quad size and dy the force (BoltParticle's far form); always visible, whatever the distance.
            level.addParticle(AtmosphereContent.BOLT, true, false, p.x()[i] + dx, p.y()[i], p.z()[i] + dz, p.size(), 1, 0);
        }
    }

    /** Forgets everything: on disconnect. */
    public static void forget() {
        QUEUE.clear();
        lastGameTime = Long.MIN_VALUE;
        lastGeneration = Long.MIN_VALUE;
    }
}
