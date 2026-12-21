package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class HeatherBlock extends VegetationBlock {
    /** Green has its own model. Old shrubs keep their growth stage and share the flowering model. */
    public enum Stage implements StringRepresentable {
        GREEN("green"),FLOWERING("flowering"),OLD("old");
        private final String key;
        Stage(String key) {this.key=key;}
        @Override public String getSerializedName() {return key;}
    }
    public static final EnumProperty<Stage> STAGE=EnumProperty.create("stage",Stage.class);
    /** The bush's own box: a mound 14 across and 13 high. */
    private static final VoxelShape SHAPE=Block.column(14.0,0.0,13.0);

    public HeatherBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(STAGE,Stage.FLOWERING));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(STAGE);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    /** Any dirt, and the moor's own peat and grus; never sand, stone or ice. */
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {return roots(state);}
    /** The mod's gravel tag (granite grus among them), a data tag, so it is read from the tag and not from a field. */
    private static final TagKey<Block> GRAVELS=TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"gravels"));
    /** The rule by block, which needs no bound tags and so is what a test reads. */
    static boolean rootsNamed(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.DIRT)||state.is(Blocks.PODZOL)||state.is(Blocks.COARSE_DIRT)
                ||state.is(Blocks.ROOTED_DIRT)||state.is(Blocks.MOSS_BLOCK)||state.is(WorldgenContent.PEAT);
    }
    /** The rule in a running game: the named blocks, any other dirt by tag, and the mod's gravels. */
    static boolean roots(BlockState state) {return rootsNamed(state)||state.is(BlockTags.DIRT)||state.is(GRAVELS);}
}
