package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import org.realisticworldgen.fabric.volcanic.VolcanicDepthsBlockContent;

/**
 * VU-B4 (VOLCANIC-UNDERWORLD D1.7). Sparks and steam in the Volcanic Depths, client side and cheap.
 *
 * <p>Only while the PLAYER'S own quart is the Volcanic Depths, every {@link #EVERY} ticks pick {@link #CELLS} random cells within
 * {@link #RADIUS} blocks. A cell is looked at only if its own quart is the Volcanic Depths too (so nothing is born in the
 * ordinary cave next door). Lava under air lets up a rising {@code ember} (1 in 3) or a {@code lava_spatter} pop (1 in 10); the
 * surface of a boiling pool lets up a {@code spring_steam} wisp; a {@code magma_block} face open to air lets up a
 * {@code shimmer} (1 in 6). No scan, no block ticker, no payload, nothing outside the biome: outside it the whole
 * ticker is one biome read every {@link #EVERY} ticks.
 *
 * <p>A lake or a pool is ONE flat layer of cells in a ball of about 17,000, so a uniformly random cell almost never lands on
 * it. The sampler therefore REMEMBERS the height of the last lava surface and the last boiling surface it found and aims every
 * fourth pick at that height (still a random column, still no scan); the memory is forgotten after {@link #MEMORY} steps
 * without a find and the moment the player leaves the biome.
 *
 * <p>The picking and the rules are pure ({@link Sampler} over a {@link Probe} and a {@link Sink}) so a test can drive them on a
 * synthetic grid; {@link #tick} only wires them to the live level. Every cell draws the same randoms whatever it turns out to be.
 *
 * <p>The rumble's volume is the flat .6 of sounds.json: VO-5b's payload names the volcano's state but the biome loop is
 * played by the game's own ambient handler, and following the state would need a second sound instance (not built).
 */
public final class VolcanicDepthsAmbience {
    private VolcanicDepthsAmbience() {}

    public static final int EVERY = 4, CELLS = 8, RADIUS = 16, MEMORY = 150;

    /** What a cell is, for this ticker. */
    public enum Cell {NONE, LAVA_SURFACE, BOILING_SURFACE, MAGMA_FACE}

    /** The world as the sampler sees it. Every call is one cell. */
    public interface Probe {
        /** Whether the quart holding this block is the Volcanic Depths. */
        boolean volcanic(int x, int y, int z);
        /** What the cell is (only asked of a cell for which {@link #volcanic} is true). */
        Cell cell(int x, int y, int z);
        /** For a {@link Cell#MAGMA_FACE}: the open face to shine from, 0 up, 1..4 the four sides, starting the search at {@code from}; -1 for none. */
        int openFace(int x, int y, int z, int from);
    }

    /** Where particles go. Positions are world coordinates; velocities are blocks a tick. */
    public interface Sink {
        void ember(double x, double y, double z, double dx, double dy, double dz);
        void spatter(double x, double y, double z, double dx, double dy, double dz);
        void steam(double x, double y, double z, double dx, double dy, double dz);
        void shimmer(double x, double y, double z, double dx, double dy, double dz);
    }

    /** The pick state: the remembered surface heights. One per client (or per test). */
    public static final class Sampler {
        private int lavaY, boilY, lavaAge = MEMORY, boilAge = MEMORY;

        public void forget() {lavaAge = boilAge = MEMORY;}
        boolean remembersLava() {return lavaAge < MEMORY;}
        boolean remembersBoil() {return boilAge < MEMORY;}

        /**
         * One step (call it every {@link #EVERY} ticks). Returns the number of cells looked at (0 when the player is not in the
         * biome: then not one cell is read).
         */
        public int step(Probe probe, RandomSource random, int px, int py, int pz, Sink sink) {
            if(!probe.volcanic(px, py, pz)) {forget(); return 0;}
            if(lavaAge < MEMORY) lavaAge++;
            if(boilAge < MEMORY) boilAge++;
            int looked = 0;
            for(int i = 0; i < CELLS; i++) {
                // Three draws place the cell, then four more are drawn whatever the cell is, so the stream does not depend on the world.
                int dx = random.nextInt(2 * RADIUS + 1) - RADIUS, dz = random.nextInt(2 * RADIUS + 1) - RADIUS;
                int dy = random.nextInt(2 * RADIUS + 1) - RADIUS;
                double r1 = random.nextDouble(), r2 = random.nextDouble(), r3 = random.nextDouble(), r4 = random.nextDouble();
                int x = px + dx, z = pz + dz, y = py + dy;
                if(i % 4 == 0 && lavaAge < MEMORY) y = lavaY;
                else if(i % 4 == 1 && boilAge < MEMORY) y = boilY;
                if(dx * dx + dz * dz + (y - py) * (y - py) > RADIUS * RADIUS) continue;
                if(!probe.volcanic(x, y, z)) continue;
                looked++;
                switch(probe.cell(x, y, z)) {
                    case LAVA_SURFACE -> {
                        lavaY = y; lavaAge = 0;
                        // The top face of the lake is at y + 1 only when the lava is full; a flowing cell is lower, so the spark leaves from the cell's own top.
                        double top = y + .9;
                        if(r1 < 1.0 / 3.0) sink.ember(x + .1 + .8 * r2, top, z + .1 + .8 * r3, (r2 - .5) * .03, .5 + .5 * r3, (r3 - .5) * .03);
                        if(r4 < .1) sink.spatter(x + .5, top, z + .5, (r1 - .5) * .1, EruptionShow.launchSpeed(.6 + 1.2 * r3), (r3 - .5) * .1);
                    }
                    case BOILING_SURFACE -> {
                        boilY = y; boilAge = 0;
                        sink.steam(x + .25 + .5 * r1, y + 1.05 + .2 * r2, z + .25 + .5 * r3, 0, .02 + .02 * r2, 0);
                    }
                    case MAGMA_FACE -> {
                        if(r1 < 1.0 / 6.0) {
                            int face = probe.openFace(x, y, z, (int) (r2 * 5) % 5);
                            if(face >= 0) {
                                double fx = x + .5, fy = y + .5, fz = z + .5;
                                switch(face) {
                                    case 0 -> {fx += (r2 - .5) * .8; fz += (r3 - .5) * .8; fy = y + 1.1;}
                                    case 1 -> {fz -= .6; fx += (r2 - .5) * .8; fy += (r3 - .5) * .8;}
                                    case 2 -> {fx += .6; fz += (r2 - .5) * .8; fy += (r3 - .5) * .8;}
                                    case 3 -> {fz += .6; fx += (r2 - .5) * .8; fy += (r3 - .5) * .8;}
                                    default -> {fx -= .6; fz += (r2 - .5) * .8; fy += (r3 - .5) * .8;}
                                }
                                sink.shimmer(fx, fy, fz, 0, .02, 0);
                            }
                        }
                    }
                    case NONE -> {}
                }
            }
            return looked;
        }
    }

    /** The lake or a rim of it: lava (any level) with air over it. */
    public static boolean lavaSurface(BlockState at, BlockState above) {
        return at.getFluidState().is(FluidTags.LAVA) && above.isAir();
    }

    /** The surface of a boiling pool: its water with air over it and the bubble column (or the magma that makes it) in the top two cells. */
    public static boolean boilingSurface(BlockState at, BlockState below, BlockState below2, BlockState above) {
        if(!above.isAir()) return false;
        if(at.is(Blocks.BUBBLE_COLUMN)) return true;
        return at.getFluidState().is(FluidTags.WATER)
                && (below.is(Blocks.BUBBLE_COLUMN) || below.is(Blocks.MAGMA_BLOCK) || below2.is(Blocks.BUBBLE_COLUMN) || below2.is(Blocks.MAGMA_BLOCK));
    }

    private static final Sampler SAMPLER = new Sampler();

    /** Client end-of-level tick (registered by PlanetClient). */
    public static void tick(ClientLevel level) {
        var player = Minecraft.getInstance().player;
        if(player == null || player.level() != level) return;
        if(level.getGameTime() % EVERY != 0) return;
        SAMPLER.step(new LiveProbe(level), level.getRandom(), player.getBlockX(), player.getBlockY(), player.getBlockZ(), new LiveSink(level));
    }

    /** The live level behind a {@link Probe}. */
    static final class LiveProbe implements Probe {
        private final ClientLevel level;
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        LiveProbe(ClientLevel level) {this.level = level;}
        @Override public boolean volcanic(int x, int y, int z) {
            return level.getBiome(pos.set(x, y, z)).is(VolcanicDepthsBlockContent.VOLCANIC_DEPTHS_BIOME);
        }
        @Override public Cell cell(int x, int y, int z) {
            if(!level.hasChunk(x >> 4, z >> 4)) return Cell.NONE;
            var at = level.getBlockState(pos.set(x, y, z));
            if(at.isAir()) return Cell.NONE;
            if(at.is(Blocks.MAGMA_BLOCK)) return openFace(x, y, z, 0) >= 0 ? Cell.MAGMA_FACE : Cell.NONE;
            var above = level.getBlockState(pos.set(x, y + 1, z));
            if(lavaSurface(at, above)) return Cell.LAVA_SURFACE;
            var below = level.getBlockState(pos.set(x, y - 1, z));
            var below2 = level.getBlockState(pos.set(x, y - 2, z));
            return boilingSurface(at, below, below2, above) ? Cell.BOILING_SURFACE : Cell.NONE;
        }
        @Override public int openFace(int x, int y, int z, int from) {
            for(int k = 0; k < 5; k++) {
                int f = (from + k) % 5;
                int ox = f == 2 ? 1 : f == 4 ? -1 : 0, oy = f == 0 ? 1 : 0, oz = f == 3 ? 1 : f == 1 ? -1 : 0;
                if(level.getBlockState(pos.set(x + ox, y + oy, z + oz)).isAir()) return f;
            }
            return -1;
        }
    }

    /** The live level behind a {@link Sink}: the near field, plain {@code addParticle}, each particle type behind its own player option. */
    static final class LiveSink implements Sink {
        private final ClientLevel level;
        LiveSink(ClientLevel level) {this.level = level;}
        @Override public void ember(double x, double y, double z, double dx, double dy, double dz) {
            if(ParticleSettings.enabled(AtmosphereContent.EMBER)) level.addParticle(AtmosphereContent.EMBER, x, y, z, dx, dy, dz);
        }
        @Override public void spatter(double x, double y, double z, double dx, double dy, double dz) {
            if(ParticleSettings.enabled(AtmosphereContent.LAVA_SPATTER)) level.addParticle(AtmosphereContent.LAVA_SPATTER, x, y, z, dx, dy, dz);
        }
        @Override public void steam(double x, double y, double z, double dx, double dy, double dz) {
            if(ParticleSettings.enabled(WorldgenContent.SPRING_STEAM)) level.addParticle(WorldgenContent.SPRING_STEAM, x, y, z, dx, dy, dz);
        }
        @Override public void shimmer(double x, double y, double z, double dx, double dy, double dz) {
            // These faces open into air. The separate vent shimmer requires immersion.
            if(ParticleSettings.enabled(AtmosphereContent.SHIMMER)) level.addParticle(AtmosphereContent.SHIMMER, x, y, z, dx, dy, dz);
        }
    }

    /** Called when the world is left. */
    public static void forget() {SAMPLER.forget();}
}
