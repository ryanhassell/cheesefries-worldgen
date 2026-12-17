package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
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

public final class WindCombedGrassBlock extends VegetationBlock {
    /** The direction the grass leans TOWARD, a compass heading on the block axes (x east, z south), named from the north. */
    public enum Heading implements StringRepresentable {
        N("n",0,-1),NE("ne",1,-1),E("e",1,0),SE("se",1,1),S("s",0,1),SW("sw",-1,1),W("w",-1,0),NW("nw",-1,-1);
        private final String key;
        /** The unit-grid offset of the lean: x east, z south. */
        public final int dx,dz;
        Heading(String key,int dx,int dz) {this.key=key;this.dx=dx;this.dz=dz;}
        @Override public String getSerializedName() {return key;}
        /** The heading nearest a downwind vector (x east, z south), eighths of a turn centred on the eight headings. */
        public static Heading ofVector(double dx,double dz) {
            double a=Math.atan2(dz,dx);// 0 = east, +pi/2 = south
            int k=Math.floorMod((int)Math.round(a/(Math.PI/4)),8);// 0 E, 1 SE, 2 S, 3 SW, 4 W, 5 NW, 6 N, 7 NE
            return switch(k) {case 0->E;case 1->SE;case 2->S;case 3->SW;case 4->W;case 5->NW;case 6->N;default->NE;};
        }
        /** The heading nearest {@code Winds.heading}'s bearing in radians, the angle of the downwind vector (cos, sin). */
        public static Heading ofWindHeading(double radians) {return ofVector(Math.cos(radians),Math.sin(radians));}
    }
    public static final EnumProperty<Heading> HEADING=EnumProperty.create("heading",Heading.class);
    private static final VoxelShape SHAPE=Block.column(12.0,0.0,13.0);

    public WindCombedGrassBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(HEADING,Heading.S));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(HEADING);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {return roots(state);}
    /** The rule by block, which needs no bound tags and so is what a test reads. */
    static boolean rootsNamed(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.DIRT)||state.is(Blocks.PODZOL)||state.is(Blocks.COARSE_DIRT)
                ||state.is(Blocks.SAND)||state.is(Blocks.RED_SAND)||state.is(Blocks.TERRACOTTA);
    }
    /** The rule in a running game: the named blocks and the dirt, sand and terracotta tags, as vanilla's dry grass roots. */
    static boolean roots(BlockState state) {
        return rootsNamed(state)||state.is(BlockTags.DIRT)||state.is(BlockTags.SAND)||state.is(BlockTags.TERRACOTTA);
    }
}
