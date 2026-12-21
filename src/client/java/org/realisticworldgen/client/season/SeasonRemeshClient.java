package org.realisticworldgen.client.season;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.realisticworldgen.planet.season.GroundTint;
import org.realisticworldgen.planet.season.LeafPalettes;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/** The client side of {@link SeasonRemesh.Env} (SN-8): the level the player is in, the section palettes, the render distance and
 *  the season clock. The seasonal blocks are the vanilla leaves {@link LeafPalettes} tracks; a later task that adds a block
 *  whose look follows the season appends a predicate with {@link #addSeasonalBlocks}. */
final class SeasonRemeshClient implements SeasonRemesh.Env {
    static final SeasonRemeshClient INSTANCE = new SeasonRemeshClient();

    private static final CopyOnWriteArrayList<Predicate<BlockState>> EXTRA = new CopyOnWriteArrayList<>();
    private static volatile Set<Block> leaves;

    private SeasonRemeshClient() {}

    /** Appends a predicate: sections holding a matching state are rebuilt when the season display changes. */
    static void addSeasonalBlocks(Predicate<BlockState> p) {
        EXTRA.add(p);
    }

    /** Every vanilla leaf block the palette table tracks and that ever changes (deciduous, poplar, acacia, cherry). */
    private static Set<Block> leaves() {
        Set<Block> s = leaves;
        if (s == null) {
            s = new HashSet<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                var id = BuiltInRegistries.BLOCK.getKey(b);
                if (!"minecraft".equals(id.getNamespace())) continue;
                var sp = LeafPalettes.ofBlockId(id.toString());
                if (sp != null && sp.seasonal()) s.add(b);
            }
            leaves = s;
        }
        return s;
    }

    private static volatile Set<Block> ground;

    /** SN-15a: the grass family whose tint follows {@link GroundTint}. */
    private static Set<Block> ground() {
        Set<Block> s = ground;
        if (s == null) {
            s = new HashSet<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                if (GroundTint.registered(BuiltInRegistries.BLOCK.getKey(b).toString())) s.add(b);
            }
            ground = s;
        }
        return s;
    }

    static boolean seasonal(BlockState st) {
        return leaves().contains(st.getBlock()) || extra(st);
    }

    private static boolean extra(BlockState st) {
        for (var p : EXTRA) if (p.test(st)) return true;
        return false;
    }

    private static ClientLevel level() {
        return Minecraft.getInstance().level;
    }

    /** The env while a level is open, else null. */
    static SeasonRemesh.Env current() {
        return level() == null ? null : INSTANCE;
    }

    @Override public int minSectionY() { return level().getMinSectionY(); }
    @Override public int maxSectionY() { return level().getMaxSectionY(); }

    @Override public int[] viewChunks() {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        int r = mc.options.getEffectiveRenderDistance() + 1;
        var p = mc.player.chunkPosition();
        return new int[] {p.x() - r, p.x() + r, p.z() - r, p.z() + r};
    }

    private static LevelChunk chunk(int cx, int cz) {
        var l = level();
        return l == null ? null : l.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
    }

    @Override public boolean columnLoaded(int cx, int cz) { return chunk(cx, cz) != null; }

    @Override public boolean mayHaveSeasonal(int cx, int sy, int cz) {
        return seasonalSection(cx, sy, cz, true);
    }

    @Override public boolean mayHaveActiveSeasonal(int cx, int sy, int cz) {
        return seasonalSection(cx, sy, cz, false);
    }

    private boolean seasonalSection(int cx, int sy, int cz, boolean forceLeaves) {
        var c = chunk(cx, cz);
        var l = level();
        if (c == null || l == null) return false;
        int i = l.getSectionIndexFromSectionY(sy);
        if (i < 0 || i >= c.getSections().length) return false;
        var section = c.getSection(i);
        return !section.hasOnlyAir() && section.maybeHas(forceLeaves || SeasonalLeafColors.enabled()
                ? SeasonRemeshClient::seasonal : SeasonRemeshClient::extra);
    }

    @Override public boolean mayHaveGround(int cx, int sy, int cz) {
        var c = chunk(cx, cz);
        var l = level();
        if (c == null || l == null) return false;
        int i = l.getSectionIndexFromSectionY(sy);
        if (i < 0 || i >= c.getSections().length) return false;
        var section = c.getSection(i);
        return !section.hasOnlyAir() && section.maybeHas(st -> ground().contains(st.getBlock()));
    }

    @Override public void markDirty(int cx, int sy, int cz) {
        var l = level();
        if (l != null) l.setSectionRangeDirty(cx, sy, cz, cx, sy, cz);
    }

    @Override public boolean catchingUp() { return SeasonClientClock.INSTANCE.catchingUp(); }

    @Override public long gameTime() {
        var l = level();
        return l == null ? 0L : l.getGameTime();
    }
}
