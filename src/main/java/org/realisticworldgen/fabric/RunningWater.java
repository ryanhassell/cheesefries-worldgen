package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** WHETHER THE GAME WOULD RUN IT. The one question every piece of this mod that puts water down after a chunk is
 *  generated has to answer before it does, and the one the world smoke asks of what it finds.
 *
 *  A model can say a body of water is level and held; the game does not ask the model. It asks, block by block, whether
 *  water standing here could pass into the block beside it or under it, and if it could, the water runs the moment
 *  anything next to it updates. This class is that question and nothing else, written from 26.3's own
 *  {@code FlowingFluid} (read from its bytecode, not remembered), so a rule here and the fluid engine cannot disagree:
 *  <ul>
 *  <li>water never passes into a block that is already a SOURCE of water -- that is the same body, level with it;</li>
 *  <li>it passes only into a block the game lets a fluid into at all: one that is a {@link LiquidBlockContainer}, or one
 *      in {@code #minecraft:washed_away_by_fluids} -- air, water itself, plants, torches, rails. On 26.3 a solid block
 *      is simply not in that tag, and neither is a plant of this mod's that is not waterlogged;</li>
 *  <li>it passes only where the two blocks' collision shapes leave the shared face open ({@code canPassThroughWall}): a
 *      full block on either side closes it;</li>
 *  <li>and a container takes it only if it would take FLOWING water, which a waterloggable block never does -- it takes
 *      a source from a bucket and nothing that runs.</li>
 *  </ul>
 *  So "faces against air or lower water" is not a proxy: it is the set of faces the fluid engine would move water
 *  through. */
public final class RunningWater {
    private RunningWater() {}

    /** The ways water leaves a block: its four sides and down. It never runs up. */
    public static final Direction[] OUT={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST,Direction.DOWN};

    /** Whether water standing at {@code from} (as {@code fromState}) would pass into {@code to} (as {@code toState}), the
     *  block beside or under it in {@code dir}. 26.3's {@code canMaybePassThrough} and {@code canHoldSpecificFluid}. */
    public static boolean passes(BlockGetter level,BlockPos from,BlockState fromState,Direction dir,BlockPos to,BlockState toState) {
        var there=toState.getFluidState();
        if(there.is(FluidTags.WATER)&&there.isSource()) return false;
        boolean container=toState.getBlock() instanceof LiquidBlockContainer;
        if(!container&&!toState.is(BlockTags.WASHED_AWAY_BY_FLUIDS)) return false;
        if(!wallOpen(dir,level,from,fromState,to,toState)) return false;
        return !container||((LiquidBlockContainer)toState.getBlock()).canPlaceLiquid(null,level,to,toState,Fluids.WATER.getFlowing(dir==Direction.DOWN?8:7));
    }
    /** 26.3's {@code canPassThroughWall}: a full collision box on either side closes the face; two empty ones leave it
     *  open; anything else is the game's own face-occlusion test. */
    static boolean wallOpen(Direction dir,BlockGetter level,BlockPos from,BlockState fromState,BlockPos to,BlockState toState) {
        VoxelShape theirs=toState.getCollisionShape(level,to);
        if(theirs==Shapes.block()) return false;
        VoxelShape ours=fromState.getCollisionShape(level,from);
        if(ours==Shapes.block()) return false;
        if(theirs==Shapes.empty()&&ours==Shapes.empty()) return true;
        return !Shapes.mergedFaceOccludes(ours,theirs,dir);
    }
    /** Whether water standing at {@code from} would pass into the block beside it or under it in {@code dir}. */
    public static boolean passes(BlockGetter level,BlockPos from,BlockState fromState,Direction dir) {
        var to=from.relative(dir);
        return passes(level,from,fromState,dir,to,level.getBlockState(to));
    }
    /** Whether a block of plain water put at {@code at} would run: whether any of its five ways out is open. What a
     *  runtime placement asks of each block before it lays it; the block itself need not be there yet. Every
     *  neighbour must be in a loaded chunk -- see {@link #loaded}. */
    public static boolean wouldRun(BlockGetter level,BlockPos at) {
        var water=net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        for(var dir:OUT) if(passes(level,at,water,dir)) return true;
        return false;
    }
    /** Whether a block and its five ways out all stand in loaded chunks, so that asking about them loads nothing and
     *  the answer is about blocks that exist. */
    public static boolean loaded(LevelReader level,BlockPos at) {
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            if((dx==0||dz==0)&&!level.hasChunkAt(at.getX()+dx,at.getZ()+dz)) return false;
        return true;
    }
    /** The open ways out of the water standing in the block at {@code pos}, or 0 where there is no water there or it is
     *  not a source (water that is not a source has already run, and is counted as such, not as a face). */
    public static int faces(LevelReader level,BlockPos pos) {
        var state=level.getBlockState(pos);
        var fluid=state.getFluidState();
        if(!fluid.is(FluidTags.WATER)||!fluid.isSource()) return 0;
        int n=0;
        for(var dir:OUT) {
            var to=pos.relative(dir);
            if(!level.hasChunkAt(to.getX(),to.getZ())) continue;
            if(passes(level,pos,state,dir,to,level.getBlockState(to))) n++;
        }
        return n;
    }

    /** The ways water comes INTO a block that is taken away: its four sides and the block over it. */
    private static final Direction[] IN={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST,Direction.UP};

    /** Whether taking the block at {@code at} away -- leaving air -- would let water beside it or over it run in: what
     *  anything that digs, fells or clears asks first, because a block that holds water back is as much the water's as
     *  the water is. Neighbours in chunks that are not loaded are not read, and count as holding nothing back. */
    public static boolean releases(LevelReader level,BlockPos at) {
        var air=net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for(var dir:IN) {
            var from=at.relative(dir);
            if(!level.hasChunkAt(from.getX(),from.getZ())) continue;
            var state=level.getBlockState(from);
            if(!state.getFluidState().is(FluidTags.WATER)) continue;
            // From the neighbour's side: it spreads toward this block, which is the way opposite to the one it lies in.
            if(passes(level,from,state,dir.getOpposite(),at,air)) return true;
        }
        return false;
    }

    /** TAKES A BLOCK AWAY WITHOUT LETTING WATER RUN, and says whether it did. What it leaves:
     *  <ul>
     *  <li>the water the block held, where it was waterlogged and that water would stand;</li>
     *  <li>air, where nothing beside it or over it would run in;</li>
     *  <li>water, where something would run in but a block of water there would stand -- a trunk in the middle of a pond,
     *      whose felling closes the pond over the place it stood;</li>
     *  <li>and otherwise nothing: the block stays, because taking it would open a bank, a dam or a pond's side.</li>
     *  </ul>
     *  Every neighbour must be in a loaded chunk, or the block stays too. */
    public static boolean clear(net.minecraft.world.level.LevelAccessor level,BlockPos at,int flags) {
        if(!loaded(level,at)||!level.hasChunkAt(at.getX(),at.getZ())) return false;
        var water=net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        boolean held=level.getFluidState(at).isSourceOfType(Fluids.WATER);
        if(!held&&!releases(level,at)) return level.setBlock(at,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),flags);
        if(wouldRun(level,at)) return false;
        return level.setBlock(at,water,flags);
    }

    /** What a box of the world holds: every block with water in it, those that are not sources (water that has run),
     *  and the open faces of those that are (water that will run the moment anything beside it updates), with the first
     *  few offenders by position and what they are. */
    public record Tally(long water,long run,long faces,List<String> samples) {
        public static final Tally NONE=new Tally(0,0,0,List.of());
        public String line() {
            return String.format(Locale.ROOT,"%d water blocks, %d not source (run), %d faces against air or lower water",water,run,faces);
        }
        public String withSamples() {
            return samples.isEmpty()?line():line()+"\n        "+String.join("\n        ",samples);
        }
    }
    /** Scans a box, inclusive, counting only blocks {@code counts} accepts; neighbours in unloaded chunks are never read. */
    public static Tally scan(LevelReader level,int x0,int y0,int z0,int x1,int y1,int z1,Predicate<BlockPos> counts) {
        long water=0,run=0,faces=0;var samples=new ArrayList<String>();
        var pos=new BlockPos.MutableBlockPos();
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            if(!level.hasChunkAt(x,z)) continue;
            for(int y=y0;y<=y1;y++) {
                var state=level.getBlockState(pos.set(x,y,z));
                var fluid=state.getFluidState();
                if(!fluid.is(FluidTags.WATER)) continue;
                if(counts!=null&&!counts.test(pos)) continue;
                water++;
                if(!fluid.isSource()) {
                    run++;
                    if(samples.size()<8) samples.add(String.format(Locale.ROOT,"[%d, %d, %d] %s has run (amount %d)",x,y,z,name(state),fluid.getAmount()));
                    continue;
                }
                for(var dir:OUT) {
                    var to=pos.relative(dir);
                    if(!level.hasChunkAt(to.getX(),to.getZ())) continue;
                    var there=level.getBlockState(to);
                    if(!passes(level,pos,state,dir,to,there)) continue;
                    faces++;
                    if(samples.size()<8) samples.add(String.format(Locale.ROOT,"[%d, %d, %d] %s open %s to %s",x,y,z,name(state),
                            dir.getName(),name(there)));
                }
            }
        }
        return new Tally(water,run,faces,samples);
    }
    private static String name(BlockState state) {
        var id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return state.getFluidState().is(FluidTags.WATER)&&!state.is(net.minecraft.world.level.block.Blocks.WATER)?id+" (waterlogged)":id;
    }
}
