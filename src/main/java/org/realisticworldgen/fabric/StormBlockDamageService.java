package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.StormBreakBudget;
import org.realisticworldgen.planet.StormColumnWalk;
import org.realisticworldgen.planet.StormColumnWalk.Kind;
import org.realisticworldgen.planet.StormDamageEngine;
import org.realisticworldgen.planet.StormDamagePolicy;
import org.realisticworldgen.planet.StormDamagePolicy.BreakClass;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;
import org.realisticworldgen.planet.atmosphere.VortexRec;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Regrowable storm damage and the destructive levels (SEVERE-VORTICES-V2 4.1 to 4.9, task SV-7): the server adapter of the pure
 * {@link StormDamageEngine}. Each level tick it reads the touched-down tornadoes near players, lets the engine scour open grass to exactly
 * {@code minecraft:dirt} (leaves are never changed),
 * and (levels 2 and 3 only) breaks the blocks V1 2.3 allows.
 *
 * <p>At {@code storm_block_damage} 1 (the default) nothing is removed: grass becomes dirt and tufts stay, and it regrows
 * (grass by vanilla
 * spread from the keeper columns). Levels 2 and 3 also need {@code mobGriefing} and respect the dedicated server's spawn
 * protection. Nothing runs while the atmosphere catches up, pauses or has failed; chunks only through {@code getChunkNow}.
 */
public final class StormBlockDamageService {
    /** The vanilla grass tufts: they stay standing on scoured dirt at level 1 and are removed from scoured columns at level 2+. */
    private static final Set<Block> TUFTS = Set.of(Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN, Blocks.LARGE_FERN,
            Blocks.SHORT_DRY_GRASS, Blocks.TALL_DRY_GRASS, Blocks.BUSH, Blocks.LEAF_LITTER);
    /** Plants the walk passes through and never touches at level 1. */
    private static final Set<Block> OTHER_PLANTS = Set.of(Blocks.WILDFLOWERS, Blocks.FIREFLY_BUSH, Blocks.DEAD_BUSH);

    public static final TagKey<Block> WALK_THROUGH_LOGS = tag("storm_walk_through_logs");
    public static final TagKey<Block> TORNADO_BREAKABLE = tag("tornado_breakable");
    public static final TagKey<Block> LIGHT_SET = tag("storm_light_set");

    private static TagKey<Block> tag(String path) {
        return TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path));
    }

    /** Clients are told, neighbours and shapes are not updated, no light update. */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static final Map<ServerLevel, State> STATES = new WeakHashMap<>();

    private StormBlockDamageService() {}

    /** Per-level counters and scratch. Counters count since the world loaded (a transient meter, not saved). */
    private static final class State {
        long scoured, tufts, broken;
        final StormDamageEngine.Scratch scratch = new StormDamageEngine.Scratch();
        final StormColumnWalk.Result walk = new StormColumnWalk.Result();
        final Map<Long, LevelChunk> chunks = new HashMap<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        double dropTokens;
        final StormBreakBudget breakBudget = new StormBreakBudget();
    }

    private static State state(ServerLevel level) {
        return STATES.computeIfAbsent(level, l -> new State());
    }

    /** Registers the tick and installs the counters for {@code /weather query}. */
    public static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(level -> WeatherTickGuard.run(level, "StormBlockDamageService",
                level.getGameTime(), () -> tick(level)));
        StormDamageStats.install(new StormDamageStats.Source() {
            @Override
            public long blocksChanged(ServerLevel level) {
                long[] d = detail(level);
                return d[0] + d[1] + d[2];
            }

            @Override
            public long entitiesLifted(ServerLevel level) {
                return level == null ? 0 : VortexEntityEffects.entitiesLifted(level);
            }

            @Override
            public long[] detail(ServerLevel level) {
                return StormBlockDamageService.detail(level);
            }
        });
    }

    /** {@code {scoured grass, tufts removed, blocks broken}} of a level since the world loaded. */
    public static long[] detail(ServerLevel level) {
        State s = level == null ? null : STATES.get(level);
        return s == null ? new long[3] : new long[] {s.scoured, s.tufts, s.broken};
    }

    // ---------------------------------------------------------------------------------------------------------- tick

    /** One tornado near a player, for the engine and for the destructive pass. */
    private record Funnel(StormDamageEngine.Shot shot, long id) {}

    static void tick(ServerLevel level) {
        if (level.players().isEmpty()) return;
        MinecraftServer server = level.getServer();
        int rule = StormGameRules.blockDamage(server);
        int budget = StormGameRules.natureBudget(server);
        if (rule < 1 || budget < 1 || !enabled(level)) return;
        // Levels 2 and 3 also need mobGriefing: without it the level falls back to 1 (regrowable nature only).
        int dmg = rule >= 2 && !level.getGameRules().get(GameRules.MOB_GRIEFING) ? 1 : rule;
        State st = state(level);
        st.chunks.clear();
        long now = level.getGameTime();
        List<Funnel> funnels = funnels(level);
        int room = budget;
        for (Funnel f : funnels) {
            if (room <= 0) break;
            int cap = Math.min(StormDamagePolicy.PER_TORNADO_TICK, room);
            room -= StormDamageEngine.run(world(level, st), f.shot(), now, dmg, cap, sink(level, st), st.scratch);
        }
        if (dmg >= 2) breaks(level, st, funnels, dmg, now, StormGameRules.blockBudget(server));
        if (!funnels.isEmpty() || now % 1200 == 0) st.chunks.clear();
    }

    /** An atmosphere that is running: never while it catches up after a sleep or a reload, pauses or has failed (as the lift). */
    private static boolean enabled(ServerLevel level) {
        if (!AtmosphereGate.served(level)) return false;
        var snapshot = AtmosphereService.snapshot(level);
        return snapshot != null && VortexEntityEffects.healthAllows(snapshot.health());
    }

    private static double wrapSide(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g
                && g.model().config.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED
                ? g.model().config.side() : 0;
    }

    private static List<Funnel> funnels(ServerLevel level) {
        Map<Long, Funnel> out = new LinkedHashMap<>();
        double wrap = wrapSide(level);
        long seed = level.getSeed();
        double real = 1.0 / AtmosMotion.scale();
        for (ServerPlayer p : level.players()) {
            if (!p.isAlive() || p.isRemoved()) continue;
            for (VortexView v : AtmosphereService.vortices(level, p.getX(), p.getZ())) {
                if (v.isCyclone() || v.kind == VortexRec.KIND_WATERSPOUT || !v.touchdown || !(v.radius > 0)
                        || !(v.presence > 0.05f) || out.containsKey(v.id)) continue;
                double vPeak = v.vmax * v.presence;
                double reach = StormDamagePolicy.damageRadius(vPeak, v.radius);
                if (!(reach > 0)) continue;
                double dx = VortexEntityEffects.delta(v.cx, p.getX(), wrap), dz = VortexEntityEffects.delta(v.cz, p.getZ(), wrap);
                if (Math.hypot(dx, dz) > StormDamagePolicy.PLAYER_RANGE + reach) continue;
                double cx = p.getX() + dx, cz = p.getZ() + dz;
                double tx = v.vx * real, tz = v.vz * real;
                double[] base = baseWind(level, cx, cz, tx * v.presence, tz * v.presence);
                out.put(v.id, new Funnel(new StormDamageEngine.Shot(v.id, cx, cz, vPeak, v.radius, v.sense, v.presence, tx, tz,
                        base[0], base[1], seed, StormDamagePolicy.DEFAULT_KEEPER), v.id));
            }
        }
        return new ArrayList<>(out.values());
    }

    /** The base wind (not the tornado's own) at the storm's centre, sampled once per tornado per tick; 0 on any failure. */
    private static double[] baseWind(ServerLevel level, double cx, double cz, double ownX, double ownZ) {
        try {
            if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g)) return new double[2];
            var sample = AtmosphereWeatherAdapter.at(level, g.model(), WeatherClockService.observe(level), cx, cz);
            return new double[] {sample.windXMps() - ownX, sample.windZMps() - ownZ};
        } catch (RuntimeException e) {
            return new double[2];
        }
    }

    // ---------------------------------------------------------------------------------------------------------- world facade

    private static LevelChunk chunk(ServerLevel level, State st, int x, int z) {
        long key = ((long) (x >> 4) << 32) ^ ((z >> 4) & 0xFFFFFFFFL);
        LevelChunk c = st.chunks.get(key);
        if (c == null && !st.chunks.containsKey(key)) {
            c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            st.chunks.put(key, c);
        }
        return c;
    }

    static Kind classify(BlockState s) {
        if (s.isAir()) return Kind.AIR;
        Block b = s.getBlock();
        if (b == Blocks.GRASS_BLOCK) return s.hasProperty(BlockStateProperties.SNOWY) && s.getValue(BlockStateProperties.SNOWY)
                ? Kind.OTHER : Kind.GRASS;
        // Any leaf is canopy: it shades the grass below (no scour under it) and is never changed by a storm.
        if (b instanceof LeavesBlock) return Kind.LEAF_OTHER;
        if (TUFTS.contains(b)) return Kind.TUFT;
        if (s.is(WALK_THROUGH_LOGS)) return Kind.LOG;
        if (OTHER_PLANTS.contains(b) || s.is(BlockTags.FLOWERS)) return Kind.FLOWER;
        return Kind.OTHER;
    }

    private static StormDamageEngine.World world(ServerLevel level, State st) {
        final BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        final int[] cx = new int[2];
        final LevelChunk[] cur = new LevelChunk[1];
        final StormDamageEngine.DamageColumn col = new StormDamageEngine.DamageColumn() {
            @Override
            public int topY() {
                return cur[0].getHeight(Heightmap.Types.WORLD_SURFACE, cx[0], cx[1]) - 1;
            }

            @Override
            public int minY() {
                return level.getMinY();
            }

            @Override
            public Kind kindAt(int y) {
                return classify(cur[0].getBlockState(mp.set(cx[0], y, cx[1])));
            }

            @Override
            public boolean hostsAttachment(int y) {
                return hosts(level, mp.set(cx[0], y, cx[1]));
            }
        };
        return (x, z) -> {
            LevelChunk c = chunk(level, st, x, z);
            if (c == null) return null;
            cur[0] = c;
            cx[0] = x;
            cx[1] = z;
            return col;
        };
    }

    /** True when the block hosts a weather cover, a surface coating or an icicle root: tearing it would drop that entry (V2 section 10 d). */
    static boolean hosts(ServerLevel level, BlockPos pos) {
        return WeatherLoggedCoverAccess.get(level, pos) != null || WeatherSurfaceCoatingAccess.get(level, pos) != null
                || level.getBlockState(pos.below()).is(WorldgenContent.ICICLE);
    }

    private static boolean spawnProtected(ServerLevel level, int x, int z) {
        if (level.dimension() != Level.OVERWORLD || !(level.getServer() instanceof DedicatedServer d)) return false;
        BlockPos spawn = level.getRespawnData().pos();
        return StormDamagePolicy.inSpawnProtection(x, z, spawn.getX(), spawn.getZ(), d.spawnProtectionRadius());
    }

    private static StormDamageEngine.Sink sink(ServerLevel level, State st) {
        return (type, x, y, z, value) -> {
            BlockPos pos = st.pos.set(x, y, z);
            BlockState cur = level.getBlockState(pos);
            switch (type) {
                case SCOUR -> {
                    if (cur.getBlock() != Blocks.GRASS_BLOCK) return false;
                    level.setBlock(pos, Blocks.DIRT.defaultBlockState(), FLAGS);
                    st.scoured++;
                    return true;
                }
                case TUFT -> {
                    if (!TUFTS.contains(cur.getBlock()) || spawnProtected(level, x, z)) return false;
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                    st.tufts++;
                    return true;
                }
            }
            return false;
        };
    }


    // ---------------------------------------------------------------------------------------------------------- levels 2 and 3

    private static BreakClass breakClass(BlockState s, int dmg) {
        if (s.is(BlockTags.CROPS) || s.is(BlockTags.SAPLINGS)) return BreakClass.CROP_SAPLING;
        if (s.is(LIGHT_SET)) return BreakClass.LIGHT_SET;
        if (dmg >= 3 && s.is(TORNADO_BREAKABLE)) return BreakClass.TAGGED;
        return BreakClass.NONE;
    }

    /**
     * Destructive breaks of V1 2.3: for sampled columns of each tornado, the first non-air block under the sky that is a
     * candidate of the level, at or over its {@code Vbreak}, surviving the 0.25 draw, not denied by the code deny rule and not
     * excluded (next to a fluid source, holding up attached or gravity blocks). Budget {@code storm_block_budget} per second
     * per level, at most 8 item drops per second, 10% of breaks drop.
     */
    private static void breaks(ServerLevel level, State st, List<Funnel> funnels, int dmg, long now, int perSecond) {
        List<Long> present = new ArrayList<>(funnels.size());
        for (Funnel f : funnels) present.add(f.id());
        st.breakBudget.tick(now, perSecond, present);
        st.dropTokens = Math.min(StormDamagePolicy.DROPS_PER_SECOND, st.dropTokens + StormDamagePolicy.DROPS_PER_SECOND / 20.0);
        double[] off = new double[3];
        for (Funnel f : funnels) {
            var shot = f.shot();
            double rDmg = StormDamagePolicy.damageRadius(shot.vPeak(), shot.rc());
            for (int i = 0; i < StormDamagePolicy.BREAK_SAMPLES && st.breakBudget.allow(f.id()); i++) {
                StormDamagePolicy.sampleOffset(shot.id() ^ 0x5DEECE66DL, now, i, rDmg, off);
                double wind = shot.wind(off[0], off[1]);
                if (wind < StormDamagePolicy.vbreak(0)) continue;
                int x = (int) Math.floor(shot.cx() + off[0]), z = (int) Math.floor(shot.cz() + off[1]);
                if (!nearPlayer(level, x, z)) continue;
                LevelChunk c = chunk(level, st, x, z);
                if (c == null) continue;
                tryBreak(level, st, c, x, z, shot, wind, dmg);
            }
        }
    }

    /** V1's range: breaks only within {@link StormDamagePolicy#BREAK_RANGE} blocks of a player (the funnel range is wider). */
    private static boolean nearPlayer(ServerLevel level, int x, int z) {
        double wrap = wrapSide(level);
        for (ServerPlayer p : level.players())
            if (p.isAlive() && !p.isRemoved() && StormDamagePolicy.inBreakRange(VortexEntityEffects.delta(x + 0.5, p.getX(), wrap),
                    VortexEntityEffects.delta(z + 0.5, p.getZ(), wrap))) return true;
        return false;
    }

    private static void tryBreak(ServerLevel level, State st, LevelChunk c, int x, int z, StormDamageEngine.Shot shot,
                                 double wind, int dmg) {
        int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        for (int y = top; y >= Math.max(level.getMinY(), top - StormDamagePolicy.BREAK_DEPTH); y--) {
            BlockPos pos = st.pos.set(x, y, z);
            BlockState s = c.getBlockState(pos);
            if (s.isAir() || TUFTS.contains(s.getBlock())) continue;
            BreakClass cls = breakClass(s, dmg);
            if (cls == BreakClass.NONE) return;
            double hardness = s.getDestroySpeed(level, pos);
            if (!StormDamagePolicy.breaks(cls, dmg, hardness, s.hasBlockEntity(), wind, StormDamagePolicy.breakU(shot.id(), x, y, z)))
                return;
            if (spawnProtected(level, x, z) || excluded(level, st, pos.immutable(), dmg)) return;
            boolean drop = st.dropTokens >= 1 && StormDamagePolicy.unit(StormDamagePolicy.mix(
                    StormDamagePolicy.key(x, y, z) ^ shot.id())) < StormDamagePolicy.DROP_CHANCE;
            if (drop) st.dropTokens -= 1;
            level.destroyBlock(pos, drop);
            st.broken++;
            st.breakBudget.spend(shot.id());
            return;
        }
    }

    /**
     * V1 2.3: never break a block next to a fluid source, or one that holds up attached blocks (a wall torch, a button, a door,
     * carpet) or gravity blocks above it unless that neighbour is itself something this level breaks. A conservative reading:
     * a neighbour with a facing or attachment property, or a non-full block above, counts as attached.
     */
    private static boolean excluded(ServerLevel level, State st, BlockPos pos, int dmg) {
        // Neighbours are read through getChunkNow only: an unloaded neighbour chunk skips the candidate (never loads or generates).
        for (Direction d : Direction.values()) {
            BlockPos np = pos.relative(d);
            LevelChunk nc = chunk(level, st, np.getX(), np.getZ());
            if (nc == null || nc.getFluidState(np).isSource()) return true;
        }
        for (Direction d : new Direction[] {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            BlockPos np = pos.relative(d);
            LevelChunk nc = chunk(level, st, np.getX(), np.getZ());
            if (nc == null) return true;
            BlockState nb = nc.getBlockState(np);
            if (nb.isAir() || breakClass(nb, dmg) != BreakClass.NONE) continue;
            if (d == Direction.UP && (nb.getBlock() instanceof FallingBlock || !nb.isSolidRender())) return true;
            if (d != Direction.UP && (nb.hasProperty(BlockStateProperties.FACING) || nb.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    || nb.hasProperty(BlockStateProperties.ATTACH_FACE)) && !nb.isSolidRender()) return true;
        }
        return false;
    }
}
