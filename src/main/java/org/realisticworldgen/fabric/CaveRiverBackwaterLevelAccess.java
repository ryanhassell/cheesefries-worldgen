package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Block;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.LoadedChunk;
import org.realisticworldgen.planet.CaveRiverStages.Cell;

/** Server-thread adapter. Never fetch a chunk to inspect a basin. */
public final class CaveRiverBackwaterLevelAccess implements LoadedChunk,CaveRiverBackwaterService.Outlets {
    private record Write(ServerLevel level,BlockPos pos,BlockState state) {}
    private static final ThreadLocal<Write> INTERNAL_WRITE=new ThreadLocal<>();
    private final ServerLevel level;

    public CaveRiverBackwaterLevelAccess(ServerLevel level){this.level=level;}

    @Override public boolean loaded(int chunkX,int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX,chunkZ)!=null;
    }

    @Override public Block observe(Cell cell) {
        var chunk=level.getChunkSource().getChunkNow(cell.x()>>4,cell.z()>>4);
        if(chunk==null)return Block.OTHER;
        var state=chunk.getBlockState(new BlockPos(cell.x(),cell.y(),cell.z()));
        // Recession writes ordinary air. Never replace a different kind of air.
        if(state.is(Blocks.AIR))return Block.AIR;
        if(state.is(Blocks.WATER)&&state.getFluidState().isSource())return Block.SOURCE_WATER;
        return Block.OTHER;
    }

    /** Consume only the matching callback. Synchronous neighbour edits keep their own provenance. */
    public static boolean consumeWrite(ServerLevel level,BlockPos pos,BlockState state) {
        var w=INTERNAL_WRITE.get();
        if(w==null||w.level()!=level||!w.pos().equals(pos)||w.state()!=state)return false;
        INTERNAL_WRITE.remove();
        return true;
    }

    @Override public boolean compareAndSet(Cell cell,Block expected,Block replacement) {
        if(expected==Block.OTHER||replacement==Block.OTHER||expected==replacement||observe(cell)!=expected)
            return false;
        var state=replacement==Block.SOURCE_WATER?Blocks.WATER.defaultBlockState():Blocks.AIR.defaultBlockState();
        return write(cell,state);
    }

    @Override public int flow(Cell cell) {
        var chunk=level.getChunkSource().getChunkNow(cell.x()>>4,cell.z()>>4);
        if(chunk==null)return -1;
        var state=chunk.getBlockState(new BlockPos(cell.x(),cell.y(),cell.z()));
        if(state.is(Blocks.AIR))return 0;
        if(!state.is(Blocks.WATER)||state.getFluidState().isSource())return -1;
        return state.getValue(LiquidBlock.LEVEL);
    }

    @Override public boolean changeFlow(Cell cell,int expected,int replacement) {
        if(expected<0||replacement<0||replacement>15||(expected==0)==(replacement==0)
                ||flow(cell)!=expected)return false;
        return write(cell,replacement==0?Blocks.AIR.defaultBlockState()
                :Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,replacement));
    }

    private boolean write(Cell cell,BlockState state) {
        var pos=new BlockPos(cell.x(),cell.y(),cell.z());
        var previous=INTERNAL_WRITE.get();
        INTERNAL_WRITE.set(new Write(level,pos,state));
        try {
            return level.setBlock(pos,state,net.minecraft.world.level.block.Block.UPDATE_ALL);
        } finally {
            if(previous==null)INTERNAL_WRITE.remove();
            else INTERNAL_WRITE.set(previous);
        }
    }
}
