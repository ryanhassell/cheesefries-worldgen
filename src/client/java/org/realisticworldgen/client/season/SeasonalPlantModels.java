package org.realisticworldgen.client.season;

import net.fabricmc.fabric.api.client.model.loading.v1.ExtraModelKey;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.SimpleUnbakedExtraModel;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.season.FoliageTint.LeafDisplay;
import org.realisticworldgen.planet.season.LeafModelChoice;
import org.realisticworldgen.planet.season.LeafModelChoice.ModelKind;
import org.realisticworldgen.planet.season.LeafPalettes;
import org.realisticworldgen.planet.season.LeafPalettes.Species;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Predicate;

/** Only natural leaves change models. Flowers and snowlogged plants keep their baked block models. */
public final class SeasonalPlantModels implements ModelLoadingPlugin {
    private static final Map<ModelKind, ExtraModelKey<BlockStateModel>> KEYS = new EnumMap<>(ModelKind.class);

    static {
        for (ModelKind k : ModelKind.values()) {
            if (k.modelId != null) KEYS.put(k, ExtraModelKey.create(k::name));
        }
    }

    public static void register() {
        ModelLoadingPlugin.register(new SeasonalPlantModels());
    }

    @Override public void initialize(Context context) {
        KEYS.forEach((kind, key) ->
                context.addModel(key, SimpleUnbakedExtraModel.blockStateModel(Identifier.parse(kind.modelId))));
        context.modifyBlockModelAfterBake().register((model, ctx) -> {
            BlockState state = ctx.state();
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
