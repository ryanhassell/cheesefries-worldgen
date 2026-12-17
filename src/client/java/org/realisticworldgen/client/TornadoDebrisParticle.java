package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import org.realisticworldgen.client.clouds.FunnelGeometryE;

/**
 * One piece of a tornado's debris (TL-e, look E): a soil-coloured dust billow, a condensation puff, a dirt clod, a leaf bit, a
 * grass blade or a splinter. Its path is analytic, a function of its age and the vortex it belongs to: it orbits the axis
 * ({@code theta0 + sense * 0.6 Vt(r) / r * t}, the Rankine profile, capped at 2.5 rad/s), drifts from radius {@code r0} to
 * {@code r1}, and rises to a ceiling. There is no physics and no collision; the spawner ({@link TornadoParticles}) sets what the
 * particle needs in {@link TornadoParticles#CTX} just before it asks the level for one.
 */
final class TornadoDebrisParticle extends SingleQuadParticle {
    private final VortexFeed.Item item;
    private final int kind, sense;
    private final double th0, r0, r1, vy, ymax, y0, size;
    private final boolean fling;
    private final int[] counter;

    private TornadoDebrisParticle(ClientLevel level, double x, double y, double z, FabricSpriteSet sprites, TornadoParticles.Ctx c) {
        super(level, x, y, z, sprites.get(c.kind == 6 ? 0 : c.kind, 5));
        item = c.item;
        kind = c.kind;
        sense = item.sense >= 0 ? 1 : -1;
        th0 = c.th0;
        r0 = c.r0;
        r1 = c.r1;
        vy = c.vy;
        ymax = c.ymax;
        y0 = y;
        size = c.size;
        fling = c.fling;
        counter = c.counter;
        counter[0]++;
        lifetime = c.life;
        quadSize = nearCap((float) (size / 2), x, y, z);
        setColor(((c.rgb >> 16) & 255) / 255F, ((c.rgb >> 8) & 255) / 255F, (c.rgb & 255) / 255F);
        setAlpha(kind == 0 || kind == 1 ? 0.8F : 1F);
        gravity = 0;
        friction = 1;
        hasPhysics = false;
        setSize(0.02F, 0.02F);
    }

    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options, level, x, y, z, dx, dy, dz, random) -> new TornadoDebrisParticle(level, x, y, z, sprites, TornadoParticles.CTX);
    }

    private static float nearCap(float half, double x, double y, double z) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player == null) return half;
        double dx = x - player.getX(), dy = y - player.getEyeY(), dz = z - player.getZ();
        return Math.min(half, (float) FunnelGeometryE.particleHalfCap(Math.sqrt(dx * dx + dy * dy + dz * dz)));
    }

    @Override
    protected Layer getLayer() {
        return Layer.TRANSLUCENT;
    }

    @Override
    public void remove() {
        if (isAlive()) counter[0]--;
        super.remove();
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        if (age++ >= lifetime || item.alpha <= 0.02) {
            remove();
            return;
        }
        double t = age / 20.0, f = (double) age / lifetime;
        double r = Math.max(1, r0 + (r1 - r0) * f);
        double rc = Math.max(1, FunnelGeometryE.visibleRc(item.rc, item.groundY + FunnelGeometryE.visualHeight(item.baseY, item.groundY), item.groundY, item.vmax, item.kind, item.stage));
        double vt = r < rc ? item.vmax * r / rc : item.vmax * rc / r;
        double om = Math.min(2.5, 0.6 * vt / r);
        double th = th0 + sense * om * t;
        double h = FunnelGeometryE.visualHeight(item.baseY, item.groundY);
        double up = Math.min(ymax, vy * t);
        double y = y0 + up;
        if (fling && f > 0.6) {
            double tf = (f - 0.6) * lifetime / 20.0;
            r += 1.5 * rc * Math.min(1, tf / 1.5);
            y -= 4.9 * tf * tf;
        }
        double sp = Math.hypot(item.vx, item.vz);
        double lean = sp > 1e-6 ? 0.25 * h * Math.min(2, sp / 15.0) * Math.pow(Math.max(0, Math.min(1, (y - item.groundY) / h)), 1.3) : 0;
        double ux = sp > 1e-6 ? item.vx / sp : 0, uz = sp > 1e-6 ? item.vz / sp : 0;
        double nx = item.ax + r * Math.cos(th) + ux * lean, nz = item.az + r * Math.sin(th) + uz * lean;
        x = nx;
        z = nz;
        this.y = y;
        setPos(x, this.y, z);
        // billows swell, everything shrinks over its last fifth (a cluster drop, not an alpha ramp)
        float grow = kind == 0 ? (float) (1 + 0.5 * f) : 1F;
        float end = f > 0.8 ? (float) ((1 - f) / 0.2) : 1F;
        quadSize = nearCap((float) (size / 2) * grow * Math.max(0.25F, end), x, this.y, z);
    }
}
