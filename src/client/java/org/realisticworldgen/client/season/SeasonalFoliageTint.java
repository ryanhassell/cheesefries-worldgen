package org.realisticworldgen.client.season;

import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.realisticworldgen.planet.season.FoliageTint.LeafDisplay;
import org.realisticworldgen.planet.season.LeafPalettes;
import org.realisticworldgen.planet.season.LeafPalettes.Species;
import org.realisticworldgen.planet.season.LeafTintLogic;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.TreeId;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * The seasonal leaf tint (SEASONS 4.4, SN-8): a {@link BlockTintSource} for the deciduous vanilla leaves that rebuilds
 * vanilla's own source (the biome foliage colour, or the birch constant) and applies the autumn step, the dead brown, the
 * spring flush or acacia's drought khaki on top. No {@code BlockColors} mixin is needed: Fabric's register REPLACES vanilla's
 * entry, and {@link BlockTintSource#colorInWorld} is asked per position (advisor-verified by javap).
 *
 * <p>Persistent (player-placed) leaves, a client with no season window and the leaves of other species (spruce, jungle,
 * mangrove, pale oak, azaleas, cherry) keep their vanilla look. The poplar leaves have no tint of their own: SN-9 owns them.
 * The colour is a pure function of the key cells ({@link SeasonClientField#sample}) and the tree id, so two meshes of one
 * position agree; {@link SeasonRemesh} rebuilds the sections when a key changes. The decisions live in the pure
 * {@link LeafTintLogic}.
 *
 * <p>Palette D draws the autumn steps from another texture ({@link org.realisticworldgen.planet.season.FoliageTint#texture});
 * SN-9 swaps that model in and adds the texture to the remesh key. This source returns the TINT for it, and answers the
 * particle question with the colour the leaf SHOWS ({@link org.realisticworldgen.planet.season.FoliageTint#shown}), never
 * the tint (a red leaf's tint is a pink-purple).
 */
public final class SeasonalFoliageTint {
    private SeasonalFoliageTint() {}

    /** Per-thread state of a section compile: the tree id cache and a read cursor, cleared when the compile moves on. */
    private static final class Worker {
        final TreeId.Cache cache = new TreeId.Cache();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        WeakReference<BlockGetter> region;
        SectionTreeIds section;
    }

    private static final ThreadLocal<Worker> WORKER = ThreadLocal.withInitial(Worker::new);

    /** The block reads of the tree walk, limited to the sections around the leaf being tinted (the compile region covers one section each way). */
    private static final class Access implements TreeId.Access {
        private final BlockGetter region;
        private final BlockPos.MutableBlockPos mp;
        private final int sx, sy, sz;

        Access(BlockGetter region, BlockPos.MutableBlockPos mp, BlockPos origin) {
            this.region = region;
            this.mp = mp;
            this.sx = origin.getX() >> 4;
            this.sy = origin.getY() >> 4;
            this.sz = origin.getZ() >> 4;
        }

        @Override public boolean readable(int x, int y, int z) {
            return Math.abs((x >> 4) - sx) <= 1 && Math.abs((y >> 4) - sy) <= 1 && Math.abs((z >> 4) - sz) <= 1;
        }

        @Override public int leafDistance(int x, int y, int z) {
            BlockState st = region.getBlockState(mp.set(x, y, z));
            if (!(st.getBlock() instanceof LeavesBlock)) return 0;
            if (st.getValue(LeavesBlock.PERSISTENT)) return -1;
            return st.getValue(LeavesBlock.DISTANCE);
        }

        @Override public int log(int x, int y, int z) {
            BlockState st = region.getBlockState(mp.set(x, y, z));
            return st.is(BlockTags.LOGS) ? BuiltInRegistries.BLOCK.getId(st.getBlock()) + 1 : 0;
        }
    }

    private static final class Source implements BlockTintSource {
        private final Species species;

        Source(Species species) {
            this.species = species;
        }

        @Override public int color(BlockState state) {
            return species == Species.POPLAR ? 0xFFFFFFFF : LeafTintLogic.itemArgb(species);
        }

        @Override public int colorInWorld(BlockState state, BlockAndTintGetter region, BlockPos pos) {
            return argb(state, region, pos, false);
        }

        @Override public int colorAsTerrainParticle(BlockState state, BlockAndTintGetter region, BlockPos pos) {
            return argb(state, region, pos, true);
        }

        @Override public Set<Property<?>> relevantProperties() {
            return Set.of(LeavesBlock.PERSISTENT);
        }

        private int argb(BlockState state, BlockAndTintGetter region, BlockPos pos, boolean particle) {
            int vanilla = species == Species.BIRCH ? LeafPalettes.BIRCH_BASE_RGB
                    : BlockTintSources.foliage().colorInWorld(state, region, pos) & 0xFFFFFF;
            if (!SeasonalLeafColors.enabled() || state.getValue(LeavesBlock.PERSISTENT) || SeasonClientField.snapshot() == null) return LeafTintLogic.OPAQUE | vanilla;
            var level = Minecraft.getInstance().level;
            if (level == null) return LeafTintLogic.OPAQUE | vanilla;
            SeasonLocal.Local local = SeasonClientField.sample(level.dimension().identifier(), pos);
            if (local == null) return LeafTintLogic.OPAQUE | vanilla;
            LongSupplier id = () -> treeId(region, pos);   // called synchronously, before the caller moves a mutable pos
            return particle
                    ? LeafTintLogic.particleArgb(LeafPalettes.ACTIVE, species, local, false, vanilla, id)
                    : LeafTintLogic.worldArgb(LeafPalettes.ACTIVE, species, local, false, vanilla, id);
        }
    }

    private static long treeId(BlockGetter region, BlockPos origin) {
        Worker w = WORKER.get();
        var access = new Access(region, w.pos, origin);
        int x = origin.getX(), y = origin.getY(), z = origin.getZ();
        // Only vanilla's copied sections guarantee stable blocks across adjacent walks.
        if (region.getClass() == RenderSectionRegion.class) {
            w.region = null; // invalidate the fallback if that view returns later
            if (w.section == null) w.section = new SectionTreeIds();
            return w.section.of(region, access, x, y, z);
        }
        if (w.region == null || !w.region.refersTo(region)) {
            w.cache.clear();
            w.region = new WeakReference<>(region);
        }
        return w.cache.of(access, x, y, z);
    }

    /** Registers the tint sources of the deciduous vanilla leaves (called from {@link SeasonClient#register()}). */
    public static void register() {
        BlockColorRegistry.register(List.of(new Source(Species.OAK)), Blocks.OAK_LEAVES);
        BlockColorRegistry.register(List.of(new Source(Species.DARK_OAK)), Blocks.DARK_OAK_LEAVES);
        BlockColorRegistry.register(List.of(new Source(Species.BIRCH)), Blocks.BIRCH_LEAVES);
        BlockColorRegistry.register(List.of(new Source(Species.ACACIA)), Blocks.ACACIA_LEAVES);
        // SN-9: the poplars have no tint source of their own. While the OAK leaf model is shown on them (their summer green)
        // its tint index 0 asks this source; their own model has no tint index, so the white answer is never used for it.
        BlockColorRegistry.register(List.of(new Source(Species.POPLAR)),
                Blocks.YELLOW_POPLAR_LEAVES, Blocks.ORANGE_POPLAR_LEAVES, Blocks.RED_POPLAR_LEAVES);
    }

    private static Map<Block, Species> speciesByBlock;

    /** The tracked species of a leaf block (vanilla namespace only), or null. */
    static Species speciesOf(Block block) {
        Map<Block, Species> m = speciesByBlock;
        if (m == null) {
            m = new HashMap<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                var id = BuiltInRegistries.BLOCK.getKey(b);
                if (!"minecraft".equals(id.getNamespace())) continue;
                Species sp = LeafPalettes.ofBlockId(id.toString());
                if (sp != null) m.put(b, sp);
            }
            speciesByBlock = m;
        }
        return m.get(block);
    }

    /**
     * The display of a natural leaf at a position, or null when the vanilla look stays (a persistent leaf, no season window,
     * no level). The same inputs as the tint source, so the model and the tint of one position always agree.
     */
    static LeafDisplay displayAt(Species sp, BlockState state, BlockGetter region, BlockPos pos) {
        if (!SeasonalLeafColors.enabled() || state.getValue(LeavesBlock.PERSISTENT) || SeasonClientField.snapshot() == null) return null;
        var level = Minecraft.getInstance().level;
        if (level == null) return null;
        SeasonLocal.Local local = SeasonClientField.sample(level.dimension().identifier(), pos);
        if (local == null) return null;
        return LeafTintLogic.display(sp, local, false, () -> treeId(region, pos));
    }

}
