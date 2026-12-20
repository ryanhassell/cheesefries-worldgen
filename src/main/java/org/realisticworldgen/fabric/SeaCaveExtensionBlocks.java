package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SeaCaveExtensions;

/** Chunk-local realization and repair of wave-cut blowholes. */
public final class SeaCaveExtensionBlocks {
    private SeaCaveExtensionBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}

    public static void carve(SeaCaveExtensions caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store) {
        write(caves,minX,minZ,minY,maxY,rock,later,store,false);
    }
    public static void settle(SeaCaveExtensions caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store) {
        write(caves,minX,minZ,minY,maxY,rock,later,store,true);
    }
    private static void write(SeaCaveExtensions caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,
                              Store store,boolean repair) {
        if(!caves.touches(minX,minZ)) return;
        int lo=maxY,hi=minY;
        for(var body:caves.nearChunk(minX,minZ)){lo=Math.min(lo,body.minY());hi=Math.max(hi,body.maxY());}
        lo=Math.max(lo,minY);hi=Math.min(hi,maxY);
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) for(int y=lo;y<=hi;y++) {
            if(later.at(x,y,z)) continue;
            var code=caves.code(x,y,z);if(code==SeaCaveExtensions.Block.KEEP) continue;
            var old=store.get(x,y,z);BlockState put=null;
            if(SeaCaveBlocks.protectedCell(old)) continue;
            if(code==SeaCaveExtensions.Block.AIR) {
                // Clear ordinary obstructions on the accepted access route.
                if(repair&&!old.isAir()&&SeaCaveBlocks.keepWall(old,store::get,x,y,z,minX,minZ,maxY))continue;
                if(!old.isAir()) put=Blocks.AIR.defaultBlockState();
            } else if(!fullSolid(old)) {
                if(repair&&SeaCaveBlocks.openLid(old,store::get,x,y,z,minY))continue;
                put=rock.at(x,y,z);
            }
            if(put!=null&&!put.equals(old)) store.set(x,y,z,put);
        }
    }
    private static boolean fullSolid(BlockState state) {
        return state.getFluidState().isEmpty()
                &&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
    }
}
