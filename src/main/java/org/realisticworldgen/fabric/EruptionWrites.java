package org.realisticworldgen.fabric;

import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The block-write policy for eruptions (VOLCANOES-V2 2.6, card VO-6): the one gate every runtime volcano block write (lava
 * fronts, ash layers, bombs, lahars, regrowing crystals) asks first, the way the tornado rules gate a storm. This class is the
 * pure core, with no Minecraft types, so the whole policy is unit-testable on a fake world; {@link EruptionWritesLevel} is the
 * bridge to a live {@code ServerLevel} (game rules, the {@code player_built} tag, chunk lookups, the block-change hook).
 *
 * <p>One instance per level. A caller calls {@link #sync} once per tick (the bridge does it), then {@link #claim} per write; a
 * write the policy refused returns a {@link Verdict} saying why, and the writer stops (a lava front that meets a deny box stops
 * and cools in place outside it).
 *
 * <ul>
 *   <li><b>Gates</b> (WRITE channel): {@code mob_griefing} AND the rule {@code volcano_changes_blocks}; with either false there
 *       are no block changes at all and the volcano is a show of particles and entities.</li>
 *   <li><b>Budget</b>: at most {@code volcano_block_budget} claimed writes a tick, in at most {@value #MAX_CHUNKS_PER_TICK} chunks
 *       a tick, only in loaded, block-ticking chunks.</li>
 *   <li><b>Never replaced</b>: block entities, {@code player_built} blocks, unbreakable blocks (bedrock, end portal frames),
 *       spawners and water sources ({@link Occupant}).</li>
 *   <li><b>Deny box</b>: no write within {@value #DENY_HORIZONTAL} blocks horizontally and {@value #DENY_VERTICAL} vertically
 *       of a {@code player_built} block, nor within {@value #INHABITED_CHUNK_RADIUS} chunks of a chunk players have lived in for
 *       more than {@value #INHABITED_LIMIT_TICKS} ticks. A neighbouring chunk that is not loaded cannot be read, so it denies.</li>
 *   <li><b>COOL channel</b>: converting lava the program itself placed back to rock. Allowed with the gates closed, but only on
 *       a cell in the owned-lava set (refusing it would leave permanent lava), and counted like any write. COOL also has a
 *       reserve of {@value #COOL_RESERVE} writes a tick above the budget, so a budget of 0 cannot freeze lava in place.</li>
 *   <li><b>Fire</b>: none by default. {@link #checkFire} allows one fire block only where writes are allowed, no flammable block
 *       lies within {@value #FIRE_FLAMMABLE_RADIUS} blocks and, when fire ticks, no player-built block within
 *       {@value #FIRE_BUILD_RADIUS} blocks.</li>
 * </ul>
 *
 * <p>The per-chunk {@code builtMask} (one bit per 4x4x4 cell that holds a player-built block) is built on first query and
 * discarded on chunk unload or tag reload. Block changes add bits. A stale set bit only triggers an exact scan.
 * A probe reads a handful of bits and scans exact blocks only inside cells whose bit is set, so the 13x9x13 box of the design is
 * never walked block by block near open ground.
 */
public final class EruptionWrites {
    public static final int DENY_HORIZONTAL = 6;
    public static final int DENY_VERTICAL = 4;
    public static final long INHABITED_LIMIT_TICKS = 72_000L;
    public static final int INHABITED_CHUNK_RADIUS = 2;
    public static final int MAX_CHUNKS_PER_TICK = 4;
    public static final int FIRE_FLAMMABLE_RADIUS = 8;
    public static final int FIRE_BUILD_RADIUS = 16;
    public static final int COOL_RESERVE = 16;
    public static final int BUDGET_DEFAULT = 256;
    public static final int BUDGET_MAX = 4_096;
    /** The edge of one {@code builtMask} cell. */
    static final int CELL = 4;
    /** Every this many ticks, masks of chunks that are no longer loaded are dropped. */
    static final long SWEEP_TICKS = 1_200L;

    /** What a write is for. */
    public enum Channel {
        /** A new block: lava, ash, a bomb, a crystal. Needs every gate. */
        WRITE,
        /** Lava the program placed turning to rock. Needs only the owned-lava set. */
        COOL
    }

    /** What stands at a cell now, as far as the never-replace list cares. */
    public enum Occupant {
        FREE, BLOCK_ENTITY, PLAYER_BUILT, UNBREAKABLE, SPAWNER, WATER_SOURCE;

        /** Everything but {@link #FREE} is never replaced. */
        public boolean neverReplaced() {
            return this != FREE;
        }
    }

    /** The answer of the policy: {@link #OK} or the first reason the write was refused. */
    public enum Verdict {
        OK, GRIEFING_OFF, RULE_OFF, BUDGET_SPENT, CHUNK_LIMIT, NOT_TICKING, NOT_LOADED, NEVER_REPLACE, INHABITED, DENY_BOX,
        UNKNOWN_NEIGHBOUR, NOT_OWNED, FLAMMABLE_NEAR, BUILD_NEAR_FIRE;

        public boolean ok() {
            return this == OK;
        }
    }

    /** The switches and the budget of one tick: both gates, the budget and whether fire ticks in this level. */
    public record Gates(boolean mobGriefing, boolean volcanoChangesBlocks, int budget, boolean fireTicks) {
        public Gates {
            budget = Math.clamp(budget, 0, BUDGET_MAX);
        }

        /** Whether the WRITE channel is open at all. */
        public boolean writesAllowed() {
            return mobGriefing && volcanoChangesBlocks;
        }

        /** The defaults of a fresh world: both gates open, budget 256, fire ticks. */
        public static Gates defaults() {
            return new Gates(true, true, BUDGET_DEFAULT, true);
        }
    }

    /** Receives each cell of a chunk's player-built blocks while the mask is built. */
    @FunctionalInterface
    public interface CellSink {
        void accept(int x, int y, int z);
    }

    /** Everything the policy asks of the world. Cell arguments are world block coordinates, chunk arguments chunk coordinates. */
    public interface World {
        /** Is the chunk in memory (readable)? */
        boolean loaded(int cx, int cz);

        /** Does the chunk tick blocks (a write there is safe and seen)? */
        boolean ticking(int cx, int cz);

        /** The chunk's InhabitedTime in ticks; asked only for a loaded chunk. */
        long inhabited(int cx, int cz);

        /** What stands at the cell now. */
        Occupant occupant(int x, int y, int z);

        /** Is the exact block at the cell a {@code player_built} block? */
        boolean playerBuilt(int x, int y, int z);

        /** Calls {@code sink} for every player-built block of the loaded chunk (the builtMask is built from this once). */
        void scanBuilt(int cx, int cz, CellSink sink);

        /** Can the block at the cell catch fire (vanilla ignite odds above 0)? */
        boolean flammable(int x, int y, int z);

        /** Is the cell lava the program itself placed (the owned-lava set)? */
        boolean ownedLava(int x, int y, int z);

        int minY();

        /** The highest valid block y (inclusive). */
        int maxY();
    }

    /** One bit per 4x4x4 cell of a chunk: does it hold a player-built block (or did it once). */
    static final class Mask {
        private final BitSet bits;
        private final int minY;
        private final int cellsY;

        Mask(int minY, int maxY) {
            this.minY = minY;
            this.cellsY = ((maxY - minY) >> 2) + 1;
            this.bits = new BitSet(cellsY * 16);
        }

        private int index(int cx4, int cy4, int cz4) {
            return (cy4 * 4 + cz4) * 4 + cx4;
        }

        synchronized void set(int x, int y, int z) {
            int cy4 = (y - minY) >> 2;
            if (cy4 < 0 || cy4 >= cellsY) {
                return;
            }
            bits.set(index((x & 15) >> 2, cy4, (z & 15) >> 2));
        }

        synchronized boolean get(int cx4, int cy4, int cz4) {
            return cy4 >= 0 && cy4 < cellsY && bits.get(index(cx4, cy4, cz4));
        }

        synchronized int count() {
            return bits.cardinality();
        }
    }

    private enum Found { NONE, YES, UNKNOWN }

    private final World world;
    private final Map<Long, Mask> masks = new ConcurrentHashMap<>();
    private final Map<Long, Found> inhabitedDeny = new HashMap<>();
    private final Map<Channel, Long> granted = new EnumMap<>(Channel.class);
    private final Map<Verdict, Long> refused = new EnumMap<>(Verdict.class);
    private final long[] touched = new long[MAX_CHUNKS_PER_TICK];
    private Gates gates = Gates.defaults();
    private long tick = Long.MIN_VALUE;
    private long lastSweep = Long.MIN_VALUE;
    private int spent;
    private int touchedCount;

    public EruptionWrites(World world) {
        this.world = world;
    }

    private static long chunkKey(int cx, int cz) {
        return (long) cx & 0xFFFFFFFFL | ((long) cz & 0xFFFFFFFFL) << 32;
    }

    // ---------------------------------------------------------------- the tick

    /**
     * Starts the tick {@code gameTime} with these gates: the first call of a new tick resets the budget and the chunk set. Later
     * calls in the same tick only refresh the gates (a game rule changed mid-tick closes at once, and the budget already spent
     * stays spent).
     */
    public void sync(long gameTime, Gates newGates) {
        this.gates = newGates;
        if (gameTime == tick) {
            return;
        }
        tick = gameTime;
        spent = 0;
        touchedCount = 0;
        inhabitedDeny.clear();
        if (lastSweep == Long.MIN_VALUE) {
            lastSweep = gameTime;
        } else if (gameTime - lastSweep >= SWEEP_TICKS) {
            lastSweep = gameTime;
            masks.keySet().removeIf(k -> !world.loaded((int) (long) k, (int) (k >> 32)));
        }
    }

    public Gates gates() {
        return gates;
    }

    /** Writes granted so far this tick (both channels). */
    public int spentThisTick() {
        return spent;
    }

    /** Chunks touched so far this tick. */
    public int chunksTouchedThisTick() {
        return touchedCount;
    }

    /** Writes granted since the policy was made, per channel. */
    public long granted(Channel channel) {
        return granted.getOrDefault(channel, 0L);
    }

    /** Writes refused since the policy was made, for one reason. */
    public long refused(Verdict verdict) {
        return refused.getOrDefault(verdict, 0L);
    }

    // ---------------------------------------------------------------- the decision

    /** Would {@link #claim} grant this write now? Changes nothing. */
    public Verdict check(Channel channel, int x, int y, int z) {
        int cx = x >> 4;
        int cz = z >> 4;
        if (channel == Channel.COOL) {
            if (!world.loaded(cx, cz)) {
                return Verdict.NOT_LOADED;
            }
            if (!world.ownedLava(x, y, z)) {
                return Verdict.NOT_OWNED;
            }
            // A stale owned set must never turn what a player placed into lava (or chest, spawner...) into rock; lava itself is FREE.
            if (world.occupant(x, y, z).neverReplaced()) {
                return Verdict.NEVER_REPLACE;
            }
            return chargeable(channel, cx, cz);
        }
        if (!gates.mobGriefing()) {
            return Verdict.GRIEFING_OFF;
        }
        if (!gates.volcanoChangesBlocks()) {
            return Verdict.RULE_OFF;
        }
        Verdict v = chargeable(channel, cx, cz);
        if (!v.ok()) {
            return v;
        }
        if (!world.loaded(cx, cz)) {
            return Verdict.NOT_LOADED;
        }
        if (!world.ticking(cx, cz)) {
            return Verdict.NOT_TICKING;
        }
        if (y < world.minY() || y > world.maxY() || world.occupant(x, y, z).neverReplaced()) {
            return Verdict.NEVER_REPLACE;
        }
        switch (inhabitedNear(cx, cz)) {
            case YES -> {
                return Verdict.INHABITED;
            }
            case UNKNOWN -> {
                return Verdict.UNKNOWN_NEIGHBOUR;
            }
            case NONE -> { }
        }
        return switch (builtNear(x, y, z, DENY_HORIZONTAL, DENY_VERTICAL)) {
            case YES -> Verdict.DENY_BOX;
            case UNKNOWN -> Verdict.UNKNOWN_NEIGHBOUR;
            case NONE -> Verdict.OK;
        };
    }

    /** The budget and chunk-count part of the decision (no world reads). */
    private Verdict chargeable(Channel channel, int cx, int cz) {
        int limit = channel == Channel.COOL ? gates.budget() + COOL_RESERVE : gates.budget();
        if (spent >= limit) {
            return Verdict.BUDGET_SPENT;
        }
        if (touchedCount >= MAX_CHUNKS_PER_TICK && !hasTouched(chunkKey(cx, cz))) {
            return Verdict.CHUNK_LIMIT;
        }
        return Verdict.OK;
    }

    private boolean hasTouched(long key) {
        for (int i = 0; i < touchedCount; i++) {
            if (touched[i] == key) {
                return true;
            }
        }
        return false;
    }

    /**
     * Asks for one write. On {@link Verdict#OK} the write is counted against this tick (budget and chunk set) and the caller MUST
     * make it; otherwise nothing is counted and the caller must not write.
     */
    public Verdict claim(Channel channel, int x, int y, int z) {
        return charge(channel, check(channel, x, y, z), x, z);
    }

    private Verdict charge(Channel channel, Verdict v, int x, int z) {
        if (!v.ok()) {
            refused.merge(v, 1L, Long::sum);
            return v;
        }
        long key = chunkKey(x >> 4, z >> 4);
        if (!hasTouched(key)) {
            touched[touchedCount++] = key;
        }
        spent++;
        granted.merge(channel, 1L, Long::sum);
        return v;
    }

    // ---------------------------------------------------------------- fire

    /** Would one fire block at this cell be allowed now? Changes nothing. */
    public Verdict checkFire(int x, int y, int z) {
        Verdict v = check(Channel.WRITE, x, y, z);
        if (!v.ok()) {
            return v;
        }
        int r = FIRE_FLAMMABLE_RADIUS;
        for (int cz = (z - r) >> 4; cz <= (z + r) >> 4; cz++) {
            for (int cx = (x - r) >> 4; cx <= (x + r) >> 4; cx++) {
                if (!world.loaded(cx, cz)) {
                    return Verdict.UNKNOWN_NEIGHBOUR;
                }
            }
        }
        for (int yy = Math.max(y - r, world.minY()); yy <= Math.min(y + r, world.maxY()); yy++) {
            for (int zz = z - r; zz <= z + r; zz++) {
                for (int xx = x - r; xx <= x + r; xx++) {
                    if (world.flammable(xx, yy, zz)) {
                        return Verdict.FLAMMABLE_NEAR;
                    }
                }
            }
        }
        if (gates.fireTicks() && builtNear(x, y, z, FIRE_BUILD_RADIUS, FIRE_BUILD_RADIUS) != Found.NONE) {
            return Verdict.BUILD_NEAR_FIRE;
        }
        return Verdict.OK;
    }

    /** {@link #checkFire} as the design names it. */
    public boolean mayPlaceFire(int x, int y, int z) {
        return checkFire(x, y, z).ok();
    }

    /** Asks for one fire block: {@link #checkFire}, then counted like a WRITE. */
    public Verdict claimFire(int x, int y, int z) {
        return charge(Channel.WRITE, checkFire(x, y, z), x, z);
    }

    // ---------------------------------------------------------------- player-built probes

    /** YES: a loaded chunk in the radius is over the limit. UNKNOWN: none is, but one cannot be read (unloaded), so it denies. */
    private Found inhabitedNear(int cx, int cz) {
        return inhabitedDeny.computeIfAbsent(chunkKey(cx, cz), k -> {
            boolean unknown = false;
            for (int dz = -INHABITED_CHUNK_RADIUS; dz <= INHABITED_CHUNK_RADIUS; dz++) {
                for (int dx = -INHABITED_CHUNK_RADIUS; dx <= INHABITED_CHUNK_RADIUS; dx++) {
                    if (!world.loaded(cx + dx, cz + dz)) {
                        unknown = true;
                    } else if (world.inhabited(cx + dx, cz + dz) > INHABITED_LIMIT_TICKS) {
                        return Found.YES;
                    }
                }
            }
            return unknown ? Found.UNKNOWN : Found.NONE;
        });
    }

    private Mask mask(int cx, int cz) {
        long key = chunkKey(cx, cz);
        Mask m = masks.get(key);
        if (m == null) {
            Mask built = new Mask(world.minY(), world.maxY());
            world.scanBuilt(cx, cz, built::set);
            m = masks.putIfAbsent(key, built);
            if (m == null) {
                m = built;
            }
        }
        return m;
    }

    /** Is any block within {@code rh} blocks horizontally and {@code rv} vertically of the cell player-built (or unreadable)? */
    private Found builtNear(int x, int y, int z, int rh, int rv) {
        int x0 = x - rh;
        int x1 = x + rh;
        int z0 = z - rh;
        int z1 = z + rh;
        int y0 = Math.max(y - rv, world.minY());
        int y1 = Math.min(y + rv, world.maxY());
        for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
            for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
                if (!world.loaded(cx, cz)) {
                    return Found.UNKNOWN;
                }
                Mask m = mask(cx, cz);
                int lx0 = Math.max(x0, cx << 4);
                int lx1 = Math.min(x1, (cx << 4) + 15);
                int lz0 = Math.max(z0, cz << 4);
                int lz1 = Math.min(z1, (cz << 4) + 15);
                for (int cy4 = (y0 - world.minY()) >> 2; cy4 <= (y1 - world.minY()) >> 2; cy4++) {
                    for (int cz4 = (lz0 & 15) >> 2; cz4 <= (lz1 & 15) >> 2; cz4++) {
                        for (int cx4 = (lx0 & 15) >> 2; cx4 <= (lx1 & 15) >> 2; cx4++) {
                            if (!m.get(cx4, cy4, cz4)) {
                                continue;
                            }
                            // The cell may hold a player-built block: scan exactly the part of it inside the box.
                            int bx0 = Math.max(lx0, (cx << 4) + cx4 * CELL);
                            int bx1 = Math.min(lx1, (cx << 4) + cx4 * CELL + CELL - 1);
                            int bz0 = Math.max(lz0, (cz << 4) + cz4 * CELL);
                            int bz1 = Math.min(lz1, (cz << 4) + cz4 * CELL + CELL - 1);
                            int by0 = Math.max(y0, world.minY() + cy4 * CELL);
                            int by1 = Math.min(y1, world.minY() + cy4 * CELL + CELL - 1);
                            for (int yy = by0; yy <= by1; yy++) {
                                for (int zz = bz0; zz <= bz1; zz++) {
                                    for (int xx = bx0; xx <= bx1; xx++) {
                                        if (world.playerBuilt(xx, yy, zz)) {
                                            return Found.YES;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return Found.NONE;
    }

    /** The next incarnation of this chunk may have a different palette. A same-tick
     * neighbour check must also see that the old chunk disappeared. */
    void chunkUnloaded(int cx, int cz) {
        masks.remove(chunkKey(cx, cz));
        inhabitedDeny.clear();
    }

    /** A reload can add protected blocks without a single block-change notification. */
    void builtTagsChanged() {
        masks.clear();
    }

    // ---------------------------------------------------------------- the block-change hook

    /**
     * A player-built block was set at this cell (the block-change hook). Sets the bit of that cell if the chunk already has a
     * mask; a chunk without one builds it later from the world, which then holds the block.
     */
    public void builtPlaced(int x, int y, int z) {
        Mask m = masks.get(chunkKey(x >> 4, z >> 4));
        if (m != null) {
            m.set(x, y, z);
        }
    }

    /** Is a mask held for this chunk (a test hook)? */
    boolean hasMask(int cx, int cz) {
        return masks.containsKey(chunkKey(cx, cz));
    }

    /** The number of set cells in the chunk's mask, or -1 when it has none (a test hook). */
    int maskCells(int cx, int cz) {
        Mask m = masks.get(chunkKey(cx, cz));
        return m == null ? -1 : m.count();
    }
}
