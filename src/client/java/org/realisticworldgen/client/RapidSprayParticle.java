package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import org.realisticworldgen.fabric.RiverFlow;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** RL-24. One world-lit quad per puff. Release the spray from the surface current into the breeze. */
final class RapidSprayParticle extends SingleQuadParticle {
    // Fabric rebinds this handle on resource reload. Never cache the availability of the old atlas.
    private static FabricSpriteSet atlas;
    private final List<TextureAtlasSprite> frames;
    private final double windX, windZ;

    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        atlas = sprites;
        return (type, level, x, y, z, dx, dy, dz, random) -> {
            var list = sprites.getSprites();
            if (!ready(sprites, list)) return null;
            return new RapidSprayParticle(level, x, y, z, dx, dy, dz, list);
        };
    }

    static boolean available() {
        return atlas != null && ready(atlas, atlas.getSprites());
    }

    private static boolean ready(FabricSpriteSet set, List<TextureAtlasSprite> sprites) {
        return Spray.complete(sprites,
                sprite -> !MissingTextureAtlasSprite.getLocation().equals(sprite.contents().name()),
                sprite -> set.getAtlas().getSprite(sprite.contents().name()));
    }

    private RapidSprayParticle(ClientLevel level, double x, double y, double z, double dx, double dy, double dz,
                               List<TextureAtlasSprite> frames) {
        super(level, x, y, z, frames.getFirst());
        this.frames = frames;
        lifetime = 12 + random.nextInt(17);
        setSize(.02f, .02f);
        quadSize = .11f + random.nextFloat() * .035f;
        setAlpha(0);
        hasPhysics = false;
        // Read only the client flow at launch. A puff is already up to 0.4 blocks above the surface.
        var water = RiverFlow.velocity(level, BlockPos.containing(x, y - .5, z));
        xd = dx + Spray.carry(water == null ? 0 : water.x);
        yd = dy;
        zd = dz + Spray.carry(water == null ? 0 : water.z);
        var wind = PlumeWind.velocity(level, .25);
        windX = wind.x();
        windZ = wind.z();
    }

    @Override protected Layer getLayer() { return Layer.TRANSLUCENT; }

    @Override public void tick() {
        xo = x;
        yo = y;
        zo = z;
        if (++age >= lifetime) {
            remove();
            return;
        }
        setSprite(frames.get(Spray.frame(age, lifetime)));
        setAlpha(Spray.opacity(age, lifetime));
        quadSize *= 1.03f;
        move(xd, yd + .004, zd);
        xd = Spray.drag(xd, windX);
        yd = Spray.drag(yd + .004, 0);
        zd = Spray.drag(zd, windZ);
    }

    /** Kept independent of the atlas and level so an offline test can exercise every age and reload case. */
    static final class Spray {
        static <T> boolean complete(List<T> list, Predicate<T> present, UnaryOperator<T> resolve) {
            if (list == null || list.size() != 4) return false;
            for (int i = 0; i < 4; i++) {
                T frame = list.get(i);
                if (frame == null || !present.test(frame)) return false;
            }
            // Filtering the JSON skips rebind and leaves the old list intact. Vanilla binds
            // all frames at once, so one identity lookup is sufficient to detect a restitch.
            return resolve.apply(list.getFirst()) == list.getFirst();
        }

        static int frame(int age, int lifetime) {
            // The vanilla age helper first reaches the final sprite at expiry.
            return Math.clamp((age - 1) * 4 / (lifetime - 1), 0, 3);
        }

        static float opacity(int age, int lifetime) {
            float t = (float) age / lifetime;
            return .44f * Math.min(1, 6 * t) * Math.min(1, (1 - t) * 2);
        }

        static double carry(double current) {
            return Double.isFinite(current) ? Math.clamp(current * .25, -.05, .05) : 0;
        }

        static double drag(double speed, double target) {
            return .86 * speed + .14 * target;
        }
    }
}
