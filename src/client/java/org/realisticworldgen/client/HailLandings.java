package org.realisticworldgen.client;

import java.lang.ref.WeakReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.phys.AABB;

/** Watch only existing, engine-owned large hail. Never replace the provider, spawn a second chip or extend its life. */
final class HailLandings {
    private final Fall[] falls = new Fall[64];
    private int count;
    private long epoch;

    void watch(Particle chip, double mm, double dy) {
        if (mm >= 25 && count < falls.length && chip != null && chip.getClass() == TerrainParticle.class
                && chip.getLifetime() > 8 && dy < 0) {
            falls[count++] = new Fall(chip, dy);
        }
    }

    void tick(Air.State s) {
        boolean clear = epoch != s.levelEpoch || s.underwater || s.particles == ParticleStatus.MINIMAL;
        epoch = s.levelEpoch;
        for (int i = count - 1; i >= 0; --i) {
            if (clear || !falls[i].falling(s.level)) {
                falls[i] = falls[--count];
                falls[count] = null;
            }
        }
    }

    // No strong reference to a discarded particle engine or its level during disconnect.
    private static final class Fall extends WeakReference<Particle> {
        private AABB last;
        private double dy;
        private int age, waiting;

        Fall(Particle chip, double dy) {
            super(chip);
            last = chip.getBoundingBox();
            this.dy = dy;
        }

        boolean falling(ClientLevel level) {
            var chip = get();
            if (chip == null || !chip.isAlive()) return false;
            var box = chip.getBoundingBox();
            double descent = last.minY - box.minY;
            // Engine.add queues the chip before its first simulation tick. A fully blocked
            // move after flight has started permanently stops Particle.move.
            if (descent == 0) return age == 0 && ++waiting <= 2;
            if (++age > chip.getLifetime() - 8 || descent <= 1e-5) return false;
            double expected = .04 - dy; // vanilla TerrainParticle gravity, then Particle.tick drag
            dy = -expected * .98f;
            if (Math.abs(descent - expected) < 1e-6) {
                last = box;
                return true;
            }
            // Only a shortened downward step can be first contact. Retire on any other motion.
            double lift = lift(expected, descent, box.minY);
            if (lift > 0 && dryFloor(level, box)) {
                double carry = .98f * .7f * .3;
                chip.setParticleSpeed((box.minX - last.minX) * carry, lift, (box.minZ - last.minZ) * carry);
            }
            return false;
        }
    }

    static double lift(double expected, double descent, double y) {
        if (!(Double.isFinite(expected) && descent > 1e-5 && expected > descent + 1e-6 && expected * .98f > .35
                && Math.abs(y - Math.rint(y)) <= 1e-5)) return 0;
        return Math.min(.17, .18 * expected * .98f);
    }

    private static boolean dryFloor(ClientLevel level, AABB box) {
        var pos = BlockPos.containing((box.minX + box.maxX) * .5, box.minY + 1e-5, (box.minZ + box.maxZ) * .5);
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(pos).isAir()) return false;
        var below = pos.below();
        var floor = chunk.getBlockState(below);
        return hard(floor.getSounds().orElse(null)) && floor.getFluidState().isEmpty()
                && floor.isCollisionShapeFullBlock(chunk, below);
    }

    static boolean hard(ResourceKey<BlockSoundSet> sound) {
        return sound == BlockSoundSets.STONE || sound == BlockSoundSets.METAL || sound == BlockSoundSets.GLASS
                || sound == BlockSoundSets.COPPER || sound == BlockSoundSets.DEEPSLATE
                || sound == BlockSoundSets.ICE || sound == BlockSoundSets.PACKED_ICE || sound == BlockSoundSets.BLUE_ICE;
    }
}
