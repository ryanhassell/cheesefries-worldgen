package org.realisticworldgen.client.season;

import net.fabricmc.fabric.api.client.model.loading.v1.ExtraModelKey;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.SimpleUnbakedExtraModel;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockModelRotation;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.ModelState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import com.mojang.math.OctahedralGroup;
import org.realisticworldgen.fabric.SnowloggedVegetationBlock;
import org.realisticworldgen.planet.season.FlowerPhenology.State;
import org.realisticworldgen.planet.season.FlowerModelChoice;
import org.realisticworldgen.planet.season.FlowerPhenology;
import org.realisticworldgen.planet.season.FlowerPhenology.Flower;
import org.realisticworldgen.planet.season.FoliageTint.LeafDisplay;
import org.realisticworldgen.planet.season.LeafModelChoice;
import org.realisticworldgen.planet.season.LeafModelChoice.ModelKind;
import org.realisticworldgen.planet.season.LeafPalettes;
import org.realisticworldgen.planet.season.LeafPalettes.Species;
import org.realisticworldgen.planet.season.SeasonLocal;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The seasonal block-model wrapper (SEASONS 4.4, SN-9), the mod's first {@link ModelLoadingPlugin}. It wraps the baked
 * models of the natural leaves that ever change their MODEL (oak, dark oak, birch, the three poplars, cherry) and emits, per
 * position, the quads of the model {@link LeafModelChoice} names: the bare twigs, palette D's poplar or lifted-birch autumn
 * texture, or the oak leaf for a poplar's summer green. The display comes from {@link SeasonalFoliageTint#displayAt}, the
 * same function the tint source uses, so model and tint of one position always agree.
 *
 * <p>Verified by javap (Fabric API 0.160.5+26.3): {@code modifyBlockModelAfterBake}, {@code addModel(ExtraModelKey,
 * SimpleUnbakedExtraModel.blockStateModel(id))} and {@code FabricModelManager.getModel(ExtraModelKey)}; {@code
 * WrapperBlockStateModel.createGeometryKey} delegates to the wrapped model, so the wrapper OVERRIDES it to return null (the
 * geometry varies by position and the renderer must not cache one mesh per state). Persistent (player-placed) leaves keep
 * their own model (the property is in the state, so the wrapper is never applied to them). The twig sprites carry vanilla-like
 * hidden RGB under their transparent texels, so a crown with {@code cutoutLeaves} off ({@code SectionCompiler.forceOpaque})
 * shows dark bark, never a black cube.
 *
 * <p>SN-11a adds the small flowers (SEASONS 4.5): the same wrapper emits, per position, the dormant, bud or seed cross model
 * {@link FlowerModelChoice} names for the state {@link FlowerPhenology} gives at the block (BLOOM keeps the vanilla quads). The
 * state is a pure function of the key cell ({@link SeasonClientField#sample}) and the block position's hash, so
 * {@link SeasonRemesh} (whose cell key holds the tau, wetness, nip and frost buckets) rebuilds exactly the sections whose flowers
 * may have changed state; {@link #register()} tells it which blocks those are.
 *
 * <p>SN-11b widens the same wrapper to the tall plants (lilac, peony, rose bush, sunflower: a model per half, the state taken at
 * the LOWER half's position so both halves agree), the flowerbeds (pink petals, wildflowers: the clusters 1 to {@code
 * flower_amount} of the dormant leaves, each through {@code SimpleUnbakedExtraModel.blockStateModel(id, ModelState)} with the
 * rotation of the block's facing, as vanilla's blockstate rotates its parts) and the snowlogged vegetation block's plant part
 * (the multipart blockstate of {@link SnowloggedVegetationBlock} draws the plant and the snow layer from separate models, so a
 * non-bloom state emits the seasonal plant parts plus the snow-height model of its layers; BLOOM, and any state that keeps the
 * block's own plant, emit the whole vanilla multipart unchanged).
 */
public final class SeasonalPlantModels implements ModelLoadingPlugin {
    private static final Map<ModelKind, ExtraModelKey<BlockStateModel>> KEYS = new EnumMap<>(ModelKind.class);

    static {
        for (ModelKind k : ModelKind.values()) {
            if (k.modelId != null) KEYS.put(k, ExtraModelKey.create(k::name));
        }
    }

    private static final Map<FlowerModelChoice.Model, ExtraModelKey<BlockStateModel>> FLOWER_KEYS = new LinkedHashMap<>();

    static {
        for (var m : FlowerModelChoice.models()) FLOWER_KEYS.put(m, ExtraModelKey.create(m::keyName));
    }

    private static final Map<FlowerModelChoice.Part, ExtraModelKey<BlockStateModel>> PART_KEYS = new LinkedHashMap<>();
    private static final Map<String, ExtraModelKey<BlockStateModel>> SNOW_KEYS = new LinkedHashMap<>();

    static {
        for (var p : FlowerModelChoice.parts()) PART_KEYS.put(p, ExtraModelKey.create(p::keyName));
        for (String id : FlowerModelChoice.snowModels()) SNOW_KEYS.put(id, ExtraModelKey.create(() -> "season_snow_" + id.replace(':', '_').replace('/', '_')));
    }

    /** The rotation of a flowerbed cluster about Y, the way vanilla's blockstate {@code y} turns its parts. */
    private static ModelState rotation(int yaw) {
        return BlockModelRotation.get(switch (yaw) {
            case 90 -> OctahedralGroup.BLOCK_ROT_Y_90;
            case 180 -> OctahedralGroup.BLOCK_ROT_Y_180;
            case 270 -> OctahedralGroup.BLOCK_ROT_Y_270;
            default -> OctahedralGroup.IDENTITY;
        });
    }

    /** The one-line hub call from {@link SeasonClient#register()}. */
    public static void register() {
        ModelLoadingPlugin.register(new SeasonalPlantModels());
        SeasonRemeshClient.addSeasonalBlocks(st -> flowerOf(st.getBlock()) != null || st.getBlock() instanceof SnowloggedVegetationBlock);
    }

    private static volatile Map<Block, Flower> flowerByBlock;

    /** The small flower a vanilla block is (the ones {@link FlowerModelChoice} wraps), or null. */
    static Flower flowerOf(Block block) {
        Map<Block, Flower> m = flowerByBlock;
        if (m == null) {
            m = new HashMap<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                var id = BuiltInRegistries.BLOCK.getKey(b);
                if (!"minecraft".equals(id.getNamespace())) continue;
                Flower f = FlowerPhenology.ofBlockId(id.toString());
                if (FlowerModelChoice.wrapped(f)) m.put(b, f);
            }
            flowerByBlock = m;
        }
        return m.get(block);
    }

    @Override public void initialize(Context context) {
        KEYS.forEach((kind, key) ->
                context.addModel(key, SimpleUnbakedExtraModel.blockStateModel(Identifier.parse(kind.modelId))));
        FLOWER_KEYS.forEach((m, key) ->
                context.addModel(key, SimpleUnbakedExtraModel.blockStateModel(Identifier.parse(m.id()))));
        PART_KEYS.forEach((p, key) -> context.addModel(key, SimpleUnbakedExtraModel.blockStateModel(
                Identifier.parse(p.id()), rotation(p.yaw()))));
        SNOW_KEYS.forEach((id, key) -> context.addModel(key, SimpleUnbakedExtraModel.blockStateModel(Identifier.parse(id))));
        context.modifyBlockModelAfterBake().register((model, ctx) -> {
            BlockState state = ctx.state();
            if (state.getBlock() instanceof SnowloggedVegetationBlock) return new SnowloggedModel(model);
            Flower flower = flowerOf(state.getBlock());
            if (flower != null) return FlowerModelChoice.small(flower) ? new FlowerModel(model, flower) : new PlantModel(model, flower);
            if (!(state.getBlock() instanceof LeavesBlock) || state.getValue(LeavesBlock.PERSISTENT)) return model;
            Species sp = SeasonalFoliageTint.speciesOf(state.getBlock());
            if (sp == null || !LeafModelChoice.wrapped(sp)) return model;
            return new LeafModel(model, sp);
        });
    }

    /** The baked extra model of a kind, or null while the model manager has none (then the block's own model shows). */
    private static BlockStateModel baked(ModelKind kind) {
        var key = KEYS.get(kind);
        return key == null ? null : Minecraft.getInstance().getModelManager().getModel(key);
    }

    /** The baked extra model of a flower state, or null (then the block's own model shows). */
    private static BlockStateModel baked(FlowerModelChoice.Model m) {
        var key = FLOWER_KEYS.get(m);
        return key == null ? null : Minecraft.getInstance().getModelManager().getModel(key);
    }

    private static BlockStateModel baked(FlowerModelChoice.Part p) {
        var key = PART_KEYS.get(p);
        return key == null ? null : Minecraft.getInstance().getModelManager().getModel(key);
    }

    /** The local season state at a position, or null when the vanilla look stays (no season window, no level). */
    private static SeasonLocal.Local localAt(BlockPos pos) {
        if (SeasonClientField.snapshot() == null) return null;
        var level = Minecraft.getInstance().level;
        return level == null ? null : SeasonClientField.sample(level.dimension().identifier(), pos);
    }

    // Cache only Core's immutable descriptions. Baked models still come from
    // the current resource manager and missing parts still fall back as a group.
    static final class PlantLookup {
        private record Key(Flower flower, State state, boolean upper, int amount, String facing) {}
        private static final Map<Key, List<FlowerModelChoice.Part>> PARTS = new HashMap<>();
        private static final FlowerModelChoice.Model[][] SMALL =
                new FlowerModelChoice.Model[Flower.values().length][State.values().length];

        static {
            for (var model : FlowerModelChoice.models()) SMALL[model.flower().ordinal()][model.state().ordinal()] = model;
            for (Flower f : Flower.values()) {
                if (FlowerModelChoice.bed(f)) {
                    for (String facing : List.of("north", "east", "south", "west"))
                        for (int n = 1; n <= 4; n++) add(f, State.DORMANT, false, n, facing);
                } else if (FlowerModelChoice.wrapped(f)) {
                    for (State s : State.values()) {
                        if (s == State.BLOOM) continue;
                        add(f, s, false, 0, null);
                        if (FlowerModelChoice.tallPlant(f)) add(f, s, true, 0, null);
                    }
                }
            }
        }

        private static void add(Flower f, State s, boolean upper, int amount, String facing) {
            PARTS.put(new Key(f, s, upper, amount, facing),
                    List.copyOf(FlowerModelChoice.plantParts(f, s, upper, amount, facing)));
        }

        static FlowerModelChoice.Model small(Flower f, State s) {
            return SMALL[f.ordinal()][s.ordinal()];
        }

        static List<FlowerModelChoice.Part> parts(Flower f, State s, boolean upper, int amount, String facing) {
            if (s == State.BLOOM) return List.of();
            var parts = PARTS.get(new Key(f, s, upper, amount, facing));
            return parts != null ? parts : FlowerModelChoice.plantParts(f, s, upper, amount, facing);
        }
    }

    private static final class FlowerModel extends WrapperBlockStateModel {
        private final Flower flower;

        FlowerModel(BlockStateModel wrapped, Flower flower) {
            super(wrapped);
            this.flower = flower;
        }

        @Override public void emitQuads(QuadEmitter emitter, BlockAndTintGetter region, BlockPos pos, BlockState state,
                                        RandomSource random, Predicate<Direction> cullTest) {
            var st = FlowerModelChoice.choose(flower, localAt(pos), FlowerPhenology.hash(pos.getX(), pos.getY(), pos.getZ()));
            var description = PlantLookup.small(flower, st);
            BlockStateModel swap = description == null ? null : baked(description);
            (swap == null ? wrapped : swap).emitQuads(emitter, region, pos, state, random, cullTest);
        }

        /** Null: the state varies by position, so the renderer must never share one cached mesh per block state. */
        @Override public Object createGeometryKey(BlockAndTintGetter region, BlockPos pos, BlockState state, RandomSource random) {
            return FlowerModelChoice.geometryKey();
        }
    }

    /** The baked models of a part list, or null when any is missing (the block's own model then shows whole). */
    private static List<BlockStateModel> bakedAll(List<FlowerModelChoice.Part> parts) {
        List<BlockStateModel> out = new ArrayList<>(parts.size());
        for (var p : parts) {
            BlockStateModel m = baked(p);
            if (m == null) return null;
            out.add(m);
        }
        return out;
    }

    /** The display state of a plant at a block: the state taken at the lower half's position for a tall plant. */
    private static State stateAt(Flower flower, BlockPos base) {
        return FlowerModelChoice.choose(flower, localAt(base), FlowerPhenology.hash(base.getX(), base.getY(), base.getZ()));
    }

    /** SN-11b: a tall plant or a flowerbed: the seasonal parts of {@link FlowerModelChoice#plantParts}, else the vanilla model. */
    private static final class PlantModel extends WrapperBlockStateModel {
        private final Flower flower;

        PlantModel(BlockStateModel wrapped, Flower flower) {
            super(wrapped);
            this.flower = flower;
        }

        @Override public void emitQuads(QuadEmitter emitter, BlockAndTintGetter region, BlockPos pos, BlockState state,
                                        RandomSource random, Predicate<Direction> cullTest) {
            boolean upper = FlowerModelChoice.tallPlant(flower) && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
            BlockPos base = upper ? pos.below() : pos;
            boolean bed = FlowerModelChoice.bed(flower);
            var parts = PlantLookup.parts(flower, stateAt(flower, base), upper,
                    bed ? state.getValue(BlockStateProperties.FLOWER_AMOUNT) : 0,
                    bed ? state.getValue(BlockStateProperties.HORIZONTAL_FACING).getName() : null);
            var models = parts.isEmpty() ? null : bakedAll(parts);
            if (models == null) {
                wrapped.emitQuads(emitter, region, pos, state, random, cullTest);
                return;
            }
            for (var m : models) m.emitQuads(emitter, region, pos, state, random, cullTest);
        }

        /** Null: the state varies by position, so the renderer must never share one cached mesh per block state. */
        @Override public Object createGeometryKey(BlockAndTintGetter region, BlockPos pos, BlockState state, RandomSource random) {
            return FlowerModelChoice.geometryKey();
        }
    }

    private static volatile Map<SnowloggedVegetationBlock.Original, Flower> snowloggedFlowers;

    /** The flower a snowlogged original is, or null (grasses, ferns, the exempt flowers). */
    private static Flower snowloggedFlower(SnowloggedVegetationBlock.Original o) {
        Map<SnowloggedVegetationBlock.Original, Flower> m = snowloggedFlowers;
        if (m == null) {
            m = new EnumMap<>(SnowloggedVegetationBlock.Original.class);
            for (var original : SnowloggedVegetationBlock.Original.values()) {
                Flower f = FlowerPhenology.ofBlockId(BuiltInRegistries.BLOCK.getKey(original.vanillaLower().getBlock()).toString());
                if (FlowerModelChoice.wrapped(f)) m.put(original, f);
            }
            snowloggedFlowers = m;
        }
        return m.get(o);
    }

    /**
     * SN-11b: the snowlogged vegetation block. Its blockstate draws the plant and the snow layer from separate parts, so in a
     * non-bloom state this emits the seasonal plant parts and then the snow-height model of the layers (the upper
     * half of a tall pair holds only the powder above 8 layers). Otherwise the whole vanilla multipart shows.
     */
    private static final class SnowloggedModel extends WrapperBlockStateModel {
        SnowloggedModel(BlockStateModel wrapped) {
            super(wrapped);
        }

        @Override public void emitQuads(QuadEmitter emitter, BlockAndTintGetter region, BlockPos pos, BlockState state,
                                        RandomSource random, Predicate<Direction> cullTest) {
            var original = state.getValue(SnowloggedVegetationBlock.ORIGINAL);
            Flower flower = snowloggedFlower(original);
            if (flower == null) {
                wrapped.emitQuads(emitter, region, pos, state, random, cullTest);
                return;
            }
            boolean upper = original.tall && state.getValue(SnowloggedVegetationBlock.HALF) == DoubleBlockHalf.UPPER;
            BlockState vanilla = original.vanillaLower();
            boolean bed = FlowerModelChoice.bed(flower);
            var parts = PlantLookup.parts(flower, stateAt(flower, upper ? pos.below() : pos), upper,
                    bed ? vanilla.getValue(BlockStateProperties.FLOWER_AMOUNT) : 0,
                    bed ? vanilla.getValue(BlockStateProperties.HORIZONTAL_FACING).getName() : null);
            var models = parts.isEmpty() ? null : bakedAll(parts);
            BlockStateModel snow = null;
            if (models != null) {
                boolean powder = state.getValue(SnowloggedVegetationBlock.KIND) == SnowloggedVegetationBlock.Kind.POWDER;
                int layers = Math.max(1, Math.min(powder ? 16 : 8, state.getValue(SnowloggedVegetationBlock.LAYERS)));
                String snowId = FlowerModelChoice.snowPartId(powder, layers, upper);
                if (snowId != null) {
                    var key = SNOW_KEYS.get(snowId);
                    snow = key == null ? null : Minecraft.getInstance().getModelManager().getModel(key);
                    if (snow == null) models = null;
                }
            }
            if (models == null) {
                wrapped.emitQuads(emitter, region, pos, state, random, cullTest);
                return;
            }
            for (var m : models) m.emitQuads(emitter, region, pos, state, random, cullTest);
            if (snow != null) snow.emitQuads(emitter, region, pos, state, random, cullTest);
        }

        /** Null: the state varies by position, so the renderer must never share one cached mesh per block state. */
        @Override public Object createGeometryKey(BlockAndTintGetter region, BlockPos pos, BlockState state, RandomSource random) {
            return FlowerModelChoice.geometryKey();
        }
    }

    private static final class LeafModel extends WrapperBlockStateModel {
        private final Species species;

        LeafModel(BlockStateModel wrapped, Species species) {
            super(wrapped);
            this.species = species;
        }

        @Override public void emitQuads(QuadEmitter emitter, BlockAndTintGetter region, BlockPos pos, BlockState state,
                                        RandomSource random, Predicate<Direction> cullTest) {
            LeafDisplay d = SeasonalFoliageTint.displayAt(species, state, region, pos);
            ModelKind kind = LeafModelChoice.choose(LeafPalettes.ACTIVE, species, d);
            BlockStateModel swap = kind == ModelKind.OWN ? null : baked(kind);
            (swap == null ? wrapped : swap).emitQuads(emitter, region, pos, state, random, cullTest);
        }

        /** Null: the geometry varies by position, so the renderer must never share one cached mesh per state. */
        @Override public Object createGeometryKey(BlockAndTintGetter region, BlockPos pos, BlockState state, RandomSource random) {
            return null;
        }
    }
}
