package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SteamCaves;

/** Chunk adapter for exact B5 geyser-fed steam conduits and head-controlled sumps. */
public final class SteamCaveBlocks {
    private SteamCaveBlocks(){}
    public interface Store{BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock{BlockState at(int x,int y,int z);}
    public interface Skip{boolean at(int x,int y,int z);}
    public record Laid(int air,int water,int seals){}
    private static final Laid NOTHING=new Laid(0,0,0);

    public static Laid carve(SteamCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store){
        return write(caves,minX,minZ,minY,maxY,rock,later,store,false);
    }
    public static Laid settle(SteamCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store){
        return write(caves,minX,minZ,minY,maxY,rock,later,store,true);
    }
    private static Laid write(SteamCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store,boolean repair){
        var bodies=caves.nearChunk(minX,minZ);if(bodies.isEmpty())return NOTHING;int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var body:bodies){lo=Math.min(lo,body.minY());hi=Math.max(hi,body.maxY());}lo=Math.max(lo,minY);hi=Math.min(hi,maxY);
        int air=0,water=0,seals=0;var empty=Blocks.AIR.defaultBlockState();var source=Blocks.WATER.defaultBlockState();
        for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)for(int y=lo;y<=hi;y++){
            if(later.at(x,y,z))continue;var code=caves.code(x,y,z);if(code==SteamCaves.Block.KEEP)continue;var old=store.get(x,y,z);BlockState put=null;
            // A neighboring chunk can already contain structures with unopened loot.
            if(SolverBlocks.protectedCell(old))continue;
            if(code==SteamCaves.Block.AIR){
                // Keep an existing dry wall holding back a protected source within this chunk.
                boolean solid=repair&&fullSolid(old);
                if(solid&&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY))continue;
                // Ordinary chamber AIR may keep legal decoration during settlement.
                if(!repair||caves.route(x,y,z)||!old.getFluidState().isEmpty()||solid)put=empty;
                if(put!=null)air++;
            }
            else if(code==SteamCaves.Block.WATER){if(!old.is(Blocks.WATER)||!old.getFluidState().isSource())put=source;if(put!=null)water++;}
            else if(!fullSolid(old)){put=rock.at(x,y,z);if(put!=null)seals++;}
            if(put!=null&&!put.equals(old))store.set(x,y,z,put);
        }
        return new Laid(air,water,seals);
    }
    private static boolean fullSolid(BlockState state){return state.getFluidState().isEmpty()&&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
}
