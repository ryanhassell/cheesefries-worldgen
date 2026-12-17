package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary;
import org.realisticworldgen.planet.CaveRiverStages;

/** Minecraft adapter for one already-loaded cave-backwater chunk. It is intentionally not a chunk ticket. */
public final class CaveRiverBackwaterLevelAccess implements CaveRiverBackwaterRuntimeBoundary.LoadedChunk {
    private static final ThreadLocal<Integer> INTERNAL_WRITE=ThreadLocal.withInitial(()->0);
    private final ServerLevel level;private final BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
    public CaveRiverBackwaterLevelAccess(ServerLevel level){this.level=level;}
    @Override public boolean loaded(int chunkX,int chunkZ){return level.hasChunk(chunkX,chunkZ);}
    @Override public CaveRiverBackwaterRuntimeBoundary.Block observe(CaveRiverStages.Cell cell){var state=level.getBlockState(pos.set(cell.x(),cell.y(),cell.z()));if(state.isAir())return CaveRiverBackwaterRuntimeBoundary.Block.AIR;if(state.is(Blocks.WATER)&&state.getFluidState().isSource())return CaveRiverBackwaterRuntimeBoundary.Block.SOURCE_WATER;return CaveRiverBackwaterRuntimeBoundary.Block.OTHER;}
    /** A future post-setBlock mutation hook must ignore this service's own writes. */
    public static boolean internalWriteInProgress(){return INTERNAL_WRITE.get()>0;}
    @Override public boolean compareAndSet(CaveRiverStages.Cell cell,CaveRiverBackwaterRuntimeBoundary.Block expected,CaveRiverBackwaterRuntimeBoundary.Block replacement){if(observe(cell)!=expected)return false;var state=replacement==CaveRiverBackwaterRuntimeBoundary.Block.SOURCE_WATER?Blocks.WATER.defaultBlockState():Blocks.AIR.defaultBlockState();INTERNAL_WRITE.set(INTERNAL_WRITE.get()+1);try{return level.setBlock(pos.set(cell.x(),cell.y(),cell.z()),state,Block.UPDATE_ALL);}finally{int left=INTERNAL_WRITE.get()-1;if(left==0)INTERNAL_WRITE.remove();else INTERNAL_WRITE.set(left);}}
}
