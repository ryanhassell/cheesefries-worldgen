package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.StructureManager;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

import java.util.List;
import java.util.function.Predicate;

/** DECO-BLOCKS 2.0. The frame every decoration placer of the program runs in: ONE call in {@code applyBiomeDecoration}
 *  after the dry and cold blocks, five placers in a FIXED order (the first writer of a cell wins; each writes only air or
 *  the cell its rule names), and the common laws they all keep.
 *
 *  <p>THE ORDER. {@link RiverRockDressing} (rock_moss, river_algae, moss carpet), {@link ShoreDeco} (sea_shells,
 *  beach_wrack, mussel_bed), {@link PebbleDeco}, {@link BranchDeco}, {@link LichenDeco}. A later placer reads what an
 *  earlier one wrote as ground that is no longer air, and so leaves it alone.
 *
 *  <p>THE COMMON LAWS, enforced here in {@link #lay} and {@link #supportOk} and tested once in {@code DecoFrameTests}:
 *  <ul>
 *   <li>the ground a litter lies on is {@link DecoGround#natural} (a placer with a stricter or wider ground list passes its
 *       own predicate to {@link #layOn});</li>
 *   <li>the cell is AIR (a dry block) or a plain water SOURCE that stays a source (a waterlogged block);</li>
 *   <li>never in a structure box, never on or under snow, powder snow, ice or any of the mod's snow, frost and ice sheets;</li>
 *   <li>a block that cannot hold water is never laid with water face-adjacent at its own level or above it: vanilla puts
 *       such a block in {@code #washed_away_by_fluids}, so a water face would be an open face (the RiverMarginDecoration law);</li>
 *   <li>every decision is a hash of the seed and the position ({@link #roll}), never a {@code RandomSource}, so a chunk
 *       lays the same blocks in any order of chunks;</li>
 *   <li>each placer has a PER-CHUNK CAP ({@link Budget}).</li>
 *  </ul> */
final class DecoDecoration {
    private DecoDecoration() {}

    /** Read the decorating chunk's structure starts once. All passes see the live blocks. */
    static DecoGround groundOf(WorldGenLevel level,ChunkAccess chunk,StructureManager structures) {
        var boxes=structures.startsForStructure(chunk.getPos().x(),chunk.getPos().z(),structure->true).stream()
                .filter(start -> !start.getPieces().isEmpty()).map(StructureStart::getBoundingBox).toList();
        return groundOf(level,chunk,boxes);
    }

    /** Run after DryColdDecoration, sharing the spray and ceiling passes' structure bounds. */
    static void place(DecoGround ground,ChunkAccess chunk,PlanetModel model) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var site=new DecoSite.OfPlanet(model,minX,minZ,(x,z)->{
            int y=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z);
            return chunk.getBiome(x,y,z).unwrapKey().orElse(null);
        });
        run(ground,site,minX,minZ);
    }

    /** The game's ground for the chunk being decorated (the structure boxes that touch it are passed in). */
    static DecoGround groundOf(WorldGenLevel level,ChunkAccess chunk,List<BoundingBox> boxes) {return new LevelGround(level,chunk,boxes);}

    /** The five placers in their fixed order, over any ground and site (the game's or a test's). */
    static void run(DecoGround ground,DecoSite site,int minX,int minZ) {
        RiverRockDressing.place(ground,site,minX,minZ);
        ShoreDeco.place(ground,site,minX,minZ);
        PebbleDeco.place(ground,site,minX,minZ);
        BranchDeco.place(ground,site,minX,minZ);
        LichenDeco.place(ground,site,minX,minZ);
    }

    // ---------------------------------------------------------------- hash and budget

    /** A uniform number in [0,1) from the seed, a salt and a cell: the one source of chance in the program. */
    static double roll(long seed,long salt,int x,int y,int z) {
        return Noise.unit(seed^salt^(x*0x9e3779b97f4a7c15L)^(y*0x632be59bd9b4e019L)^(z*0x85157af5d66d8415L));
    }

    /** A per-chunk cap: {@link #take} is true until {@code limit} writes have been taken. */
    static final class Budget {
        private int left;
        Budget(int limit) {left=limit;}
        boolean take() {
            if(left<=0) return false;
            left--;return true;
        }
        int left() {return left;}
    }

    // ---------------------------------------------------------------- the common laws

    /** Snow, powder snow, ice, and the mod's own sheets of snow, frost and ice: a litter is never laid on or under one. */
    static boolean snowLike(BlockState state) {
        return state.is(BlockTags.SNOW)||state.is(BlockTags.ICE)||state.is(WorldgenContent.SURFACE_SNOW)||state.is(WorldgenContent.SURFACE_FROST)
                ||state.is(WorldgenContent.ICE_SHEET)||state.is(WorldgenContent.SEASONAL_ICE)
                ||state.is(WorldgenContent.POWDER_SNOW_LAYER)||state.is(WorldgenContent.SNOWLOGGED_VEGETATION)||state.is(WorldgenContent.DIRTY_ICE);
    }

    /** Whether the block can take water into itself (a waterloggable block that is not the dry moss, which refuses it). */
    static boolean holdsWater(BlockState state) {
        return state.getBlock() instanceof SimpleWaterloggedBlock sw
                &&sw.canPlaceLiquid(null,EmptyBlockGetter.INSTANCE,BlockPos.ZERO,state,Fluids.WATER.getSource());
    }

    /** Whether the cell may be the foot of a decoration: inside the chunk, not boxed, of the ground the placer accepts, and not snow or ice. */
    static boolean supportOk(DecoGround g,int sx,int sy,int sz,Predicate<BlockState> ground) {
        if(!g.inside(sx,sz)||sy<=g.minY()||sy>=g.maxY()||g.boxed(sx,sy,sz)) return false;
        var state=g.get(sx,sy,sz);
        return ground.test(state)&&!snowLike(state);
    }

    /** The cell laws, for a block laid in the cell {@code (x,y,z)}: see the class comment. Writes and returns true when it lays. */
    static boolean lay(DecoGround g,int x,int y,int z,BlockState state,boolean waterlogged) {
        if(!g.inside(x,z)||y<=g.minY()+1||y>=g.maxY()-2||g.boxed(x,y,z)) return false;
        var here=g.get(x,y,z);
        if(waterlogged) {
            if(!here.is(Blocks.WATER)||!here.getFluidState().isSource()) return false;
            if(state.hasProperty(BlockStateProperties.WATERLOGGED)) state=state.setValue(BlockStateProperties.WATERLOGGED,true);
        } else {
            if(!here.isAir()) return false;
            if(!holdsWater(state)&&(wet(g,x+1,y,z)||wet(g,x-1,y,z)||wet(g,x,y,z+1)||wet(g,x,y,z-1)||wet(g,x,y+1,z))) return false;
        }
        if(snowLike(g.get(x,y+1,z))) return false;
        g.set(x,y,z,state);
        return true;
    }
    private static boolean wet(DecoGround g,int x,int y,int z) {
        return g.wetOrFrozen(x,y,z);
    }

    /** {@link #lay} on a block that rests on the ground at {@code (x,sy,z)}-style support {@code (sx,sy,sz)} accepted by {@code ground}. */
    static boolean layOn(DecoGround g,int x,int y,int z,BlockState state,boolean waterlogged,int sx,int sy,int sz,Predicate<BlockState> ground) {
        return supportOk(g,sx,sy,sz,ground)&&lay(g,x,y,z,state,waterlogged);
    }
    /** {@link #layOn} on {@link DecoGround#natural} ground: the default law. */
    static boolean layOnNatural(DecoGround g,int x,int y,int z,BlockState state,boolean waterlogged,int sx,int sy,int sz) {
        return layOn(g,x,y,z,state,waterlogged,sx,sy,sz,DecoGround::natural);
    }

    static final Direction[] HORIZONTAL={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};

    // ---------------------------------------------------------------- the game's ground

    /** The generation region and the chunk being decorated, as a {@link DecoGround}. Writes outside the chunk are dropped. */
    private static final class LevelGround implements DecoGround {
        private final WorldGenLevel level;
        private final ChunkAccess chunk;
        private final List<BoundingBox> boxes;
        private final int minX,minZ;
        private final BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();

        LevelGround(WorldGenLevel level,ChunkAccess chunk,List<BoundingBox> boxes) {
            this.level=level;this.chunk=chunk;this.boxes=boxes;
            minX=chunk.getPos().getMinBlockX();minZ=chunk.getPos().getMinBlockZ();
        }
        @Override public BlockState get(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
        @Override public FluidState fluid(int x,int y,int z) {return level.getFluidState(pos.set(x,y,z));}
        @Override public BlockState anywhere(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z));}
        @Override public boolean wetOrFrozen(int x,int y,int z) {
            // An unavailable neighbour cannot prove a dry face. Region metadata alone is insufficient.
            if(!inside(x,z)&&(!level.hasChunk(x>>4,z>>4)
                    ||level instanceof net.minecraft.server.level.WorldGenRegion region&&!region.isWithinWriteZone(pos.set(x,y,z))))
                return true;
            return DecoGround.super.wetOrFrozen(x,y,z);
        }
        @Override public void set(int x,int y,int z,BlockState state) {
            if(inside(x,z)) level.setBlock(pos.set(x,y,z),state,2);
        }
        // THE LIVE MAPS. While features run, ProtoChunk.setBlockState keeps only WORLD_SURFACE, MOTION_BLOCKING,
        // MOTION_BLOCKING_NO_LEAVES and OCEAN_FLOOR up to date; WORLD_SURFACE_WG and OCEAN_FLOOR_WG stay frozen at the terrain step,
        // so they know nothing of the trees the features have stood on the ground since. A _WG read here put a placer on a
        // column where a trunk now stands, and WORLD_SURFACE_WG > MOTION_BLOCKING_NO_LEAVES could never be true (the terrain has
        // no leaves), so no column was ever canopied and no forest-floor branch was ever laid.
        @Override public int top(int x,int z) {return Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);}
        @Override public int floor(int x,int z) {return Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR,x,z);}
        @Override public boolean canopied(int x,int z) {
            return Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z)>Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        }
        @Override public boolean boxed(int x,int y,int z) {
            for(var box:boxes) if(box.isInside(x,y,z)) return true;
            return false;
        }
        @Override public boolean inside(int x,int z) {return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16;}
        @Override public int minY() {return level.getMinY();}
        @Override public int maxY() {return level.getMaxY();}
    }
}
