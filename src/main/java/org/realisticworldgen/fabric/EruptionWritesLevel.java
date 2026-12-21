package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.fabric.EruptionWrites.Channel;
import org.realisticworldgen.fabric.EruptionWrites.Gates;
import org.realisticworldgen.fabric.EruptionWrites.Occupant;
import org.realisticworldgen.fabric.EruptionWrites.Verdict;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The live half of the eruption block-write policy (VOLCANOES-V2 2.6, card VO-6): binds the pure {@link EruptionWrites} to a
 * {@link ServerLevel}. EVERY runtime volcano block write goes through {@link #setBlock} (or {@link #claim} when the writer
 * places the block itself, as a falling-block landing does); a lane that writes a block any other way is rejected in review.
 *
 * <p>Gates are read from the level each time: {@code minecraft:mob_griefing} AND {@code realistic_worldgen:volcano_changes_blocks},
 * the budget from {@code realistic_worldgen:volcano_block_budget}, and whether fire ticks from the vanilla rule
 * {@code fire_spread_radius_around_player} (0 stops fire from ticking; any other value is read as "fire ticks", an
 * inference about 26.3 not run in a game). The player-built set is the block tag {@code realistic_worldgen:player_built}.
 *
 * <p>The owned-lava set of the COOL channel belongs to the lava-front lane (VO-24): it installs an {@link OwnedLava} with
 * {@link #setOwnedLava}. Until then no cell is owned, so COOL grants nothing.
 */
public final class EruptionWritesLevel {
    private EruptionWritesLevel() {}

    /** {@code #realistic_worldgen:player_built}: crafted blocks worldgen never places (the deny box is drawn around them). */
    public static final TagKey<Block> PLAYER_BUILT =
            TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "player_built"));

    /** The set of lava cells the program itself placed (VO-24 keeps it in a SavedData). */
    @FunctionalInterface
    public interface OwnedLava {
        boolean owns(ServerLevel level, BlockPos pos);
    }

    private static volatile OwnedLava ownedLava = (level, pos) -> false;
    private static final Map<ServerLevel, EruptionWrites> POLICIES = new WeakHashMap<>();

    /**
     * Invalidate cached protection on chunk unload or tag reload. A policy retains its level through
     * {@link LiveWorld}, so it must also be removed explicitly when the level closes.
     */
    public static void register() {
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            synchronized (POLICIES) {
                EruptionWrites policy = POLICIES.get(level);
                if (policy != null) policy.chunkUnloaded(chunk.getPos().x(), chunk.getPos().z());
            }
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (!success) return;
            synchronized (POLICIES) {
                for (ServerLevel level : server.getAllLevels()) {
                    EruptionWrites policy = POLICIES.get(level);
                    if (policy != null) policy.builtTagsChanged();
                }
            }
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> {
            synchronized (POLICIES) {
                POLICIES.remove(level);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
    }

    /** Drops the policy of every level (the server stopped). */
    public static void forgetAll() {
        synchronized (POLICIES) {
            POLICIES.clear();
        }
    }

    /** How many levels hold a policy now (for the test that pins the leak fix). */
    static int policyCount() {
        synchronized (POLICIES) {
            return POLICIES.size();
        }
    }

    /** Installs the owned-lava set the COOL channel asks (null clears it). */
    public static void setOwnedLava(OwnedLava owned) {
        ownedLava = owned == null ? (level, pos) -> false : owned;
    }

    // ---------------------------------------------------------------- the policy of a level

    /** The policy of this level, made on first use. Its tick state is brought up to date by {@link #claim} and friends. */
    public static EruptionWrites of(ServerLevel level) {
        synchronized (POLICIES) {
            return POLICIES.computeIfAbsent(level, l -> new EruptionWrites(new LiveWorld(l)));
        }
    }

    /** The gates of this level now. */
    public static Gates gates(ServerLevel level) {
        var server = level.getServer();
        var fire = level.getGameRules().get(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER);
        return new Gates(level.getGameRules().get(GameRules.MOB_GRIEFING), VolcanoGameRules.changesBlocks(server),
                VolcanoGameRules.blockBudget(server), fire == null || fire != 0);
    }

    private static EruptionWrites synced(ServerLevel level) {
        EruptionWrites policy = of(level);
        policy.sync(level.getGameTime(), gates(level));
        return policy;
    }

    /** Asks for one write at the cell; on OK the caller must make it. */
    public static Verdict claim(ServerLevel level, Channel channel, BlockPos pos) {
        return synced(level).claim(channel, pos.getX(), pos.getY(), pos.getZ());
    }

    /** The block-update flags a write uses: decorative layers (ash, dust) update clients only; everything else updates as normal. */
    public static int flags(boolean decorative) {
        return decorative ? Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE : Block.UPDATE_ALL;
    }

    /**
     * The one way an eruption changes a block: asks the policy and, only on OK, sets the block. Returns the verdict; anything but
     * OK means nothing was written.
     */
    public static Verdict setBlock(ServerLevel level, BlockPos pos, BlockState state, Channel channel, boolean decorative) {
        Verdict v = claim(level, channel, pos);
        if (v.ok()) {
            level.setBlock(pos, state, flags(decorative));
        }
        return v;
    }

    /** May one fire block stand at this cell now? Changes nothing. */
    public static boolean mayPlaceFire(ServerLevel level, BlockPos pos) {
        return synced(level).mayPlaceFire(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Asks for one fire block (counted like a write); on OK the caller places it. */
    public static Verdict claimFire(ServerLevel level, BlockPos pos) {
        return synced(level).claimFire(pos.getX(), pos.getY(), pos.getZ());
    }

    // ---------------------------------------------------------------- the block-change hook (LevelChunkPlayerBuiltMixin)

    /** A block was set in a chunk: if it is player-built and the level has a policy, mark its cell in the builtMask. */
    public static void blockChanged(LevelChunk chunk, BlockPos pos, BlockState state) {
        if (!state.is(PLAYER_BUILT) || !(chunk.getLevel() instanceof ServerLevel level)) {
            return;
        }
        EruptionWrites policy;
        synchronized (POLICIES) {
            policy = POLICIES.get(level);
        }
        if (policy != null) {
            policy.builtPlaced(pos.getX(), pos.getY(), pos.getZ());
        }
    }

    // ---------------------------------------------------------------- what stands at a cell

    /** The never-replace class of a block state (see {@link Occupant}). */
    public static Occupant occupant(BlockState state, BlockGetter level, BlockPos pos) {
        if (state.is(Blocks.SPAWNER) || state.is(Blocks.TRIAL_SPAWNER)) {
            return Occupant.SPAWNER;
        }
        if (state.hasBlockEntity()) {
            return Occupant.BLOCK_ENTITY;
        }
        if (state.is(PLAYER_BUILT)) {
            return Occupant.PLAYER_BUILT;
        }
        if (state.is(Blocks.BEDROCK) || state.is(Blocks.END_PORTAL_FRAME) || state.getDestroySpeed(level, pos) < 0F) {
            return Occupant.UNBREAKABLE;
        }
        var fluid = state.getFluidState();
        if (fluid.isSourceOfType(Fluids.WATER) || fluid.isSource() && fluid.is(FluidTags.WATER)) {
            return Occupant.WATER_SOURCE;
        }
        return Occupant.FREE;
    }

    /**
     * Can this block catch fire: vanilla's ignite odds above 0. In a running game Fabric's flammable registry answers (it carries
     * vanilla's values and every mod's additions); where Fabric's fire hook is not applied (a plain unit-test bootstrap) the
     * vanilla odds map of {@code Blocks.FIRE} is read instead.
     */
    public static boolean flammable(BlockState state) {
        if (state.isAir()) {
            return false;
        }
        try {
            var entry = FlammableBlockRegistry.getInstance(Blocks.FIRE).get(state.getBlock());
            return entry != null && entry.getIgniteOdds() > 0;
        } catch (RuntimeException noFabricFireHook) {
            return vanillaIgniteOdds(state.getBlock()) > 0;
        }
    }

    private static volatile java.lang.reflect.Field igniteOddsField;

    /** The ignite odds in vanilla's own map (the fallback of {@link #flammable}); 0 when it cannot be read. */
    static int vanillaIgniteOdds(Block block) {
        try {
            java.lang.reflect.Field f = igniteOddsField;
            if (f == null) {
                f = net.minecraft.world.level.block.FireBlock.class.getDeclaredField("igniteOdds");
                f.setAccessible(true);
                igniteOddsField = f;
            }
            @SuppressWarnings("unchecked")
            var odds = (it.unimi.dsi.fastutil.objects.Object2IntMap<Block>) f.get(Blocks.FIRE);
            return odds.getInt(block);
        } catch (ReflectiveOperationException | ClassCastException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- the world as the pure policy sees it

    private record LiveWorld(ServerLevel level) implements EruptionWrites.World {
        @Override
        public boolean loaded(int cx, int cz) {
            return level.getChunkSource().getChunkNow(cx, cz) != null;
        }

        @Override
        public boolean ticking(int cx, int cz) {
            return level.shouldTickBlocksAt(net.minecraft.world.level.ChunkPos.pack(cx, cz));
        }

        @Override
        public long inhabited(int cx, int cz) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            return chunk == null ? 0L : chunk.getInhabitedTime();
        }

        @Override
        public Occupant occupant(int x, int y, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            return EruptionWritesLevel.occupant(level.getBlockState(pos), level, pos);
        }

        @Override
        public boolean playerBuilt(int x, int y, int z) {
            return level.getBlockState(new BlockPos(x, y, z)).is(PLAYER_BUILT);
        }

        @Override
        public void scanBuilt(int cx, int cz, EruptionWrites.CellSink sink) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                return;
            }
            LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection section = sections[i];
                if (section.hasOnlyAir() || !section.maybeHas(s -> s.is(PLAYER_BUILT))) {
                    continue;
                }
                int baseY = (chunk.getMinSectionY() + i) << 4;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            if (section.getBlockState(lx, ly, lz).is(PLAYER_BUILT)) {
                                sink.accept((cx << 4) + lx, baseY + ly, (cz << 4) + lz);
                            }
                        }
                    }
                }
            }
        }

        @Override
        public boolean flammable(int x, int y, int z) {
            return EruptionWritesLevel.flammable(level.getBlockState(new BlockPos(x, y, z)));
        }

        @Override
        public boolean ownedLava(int x, int y, int z) {
            return ownedLava.owns(level, new BlockPos(x, y, z));
        }

        @Override
        public int minY() {
            return level.getMinY();
        }

        @Override
        public int maxY() {
            return level.getMaxY();
        }
    }
}
