package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.TravertineCaves;

/** Block realization for A15. Geometry, water and terminal rim ownership remain in {@link TravertineCaves}. */
public final class TravertineCaveBlocks {
    private TravertineCaveBlocks(){}
    public interface Store{BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock{BlockState at(int x,int y,int z);}
    public interface Skip{boolean at(int x,int y,int z);}
    public record Laid(int air,int water,int shell){}
    public static Laid carve(TravertineCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip){return apply(caves,minX,minZ,minY,maxY,rock,store,skip,false);}
    public static Laid settle(TravertineCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip){return apply(caves,minX,minZ,minY,maxY,rock,store,skip,true);}
    private static Laid apply(TravertineCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip,boolean settle){
        if(!caves.touches(minX,minZ))return new Laid(0,0,0);int air=0,water=0,shell=0;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++){int[] bounds=caves.bounds(x,z);if(bounds.length==0)continue;for(int y=Math.max(minY,bounds[0]);y<=Math.min(maxY,bounds[1]);y++){
            var code=caves.code(x,y,z);if(code==TravertineCaves.Code.KEEP||skip.at(x,y,z))continue;var old=store.get(x,y,z);
            // Waterlogging a structure chest can discard its pending loot record.
            if(SolverBlocks.protectedCell(old))continue;
            BlockState put=null;
            switch(code){
                case AIR->{
                    if(!settle)put=Blocks.AIR.defaultBlockState();
                    else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&old.getValue(BlockStateProperties.WATERLOGGED))
                        put=old.setValue(BlockStateProperties.WATERLOGGED,false);
                    else if(!old.getFluidState().isEmpty())put=Blocks.AIR.defaultBlockState();
                    air++;
                }
                case WATER->{
                    if(!settle||old.isAir()||old.getBlock()instanceof LiquidBlock)put=Blocks.WATER.defaultBlockState();
                    else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&!old.getValue(BlockStateProperties.WATERLOGGED))
                        put=old.setValue(BlockStateProperties.WATERLOGGED,true);
                    water++;
                }
                case RIM->{if(!settle||old.isAir()||!old.getFluidState().isEmpty())put=Blocks.CALCITE.defaultBlockState();shell++;}
                case HOST->{if(!settle||old.isAir()||!old.getFluidState().isEmpty())put=rock.at(x,y,z);shell++;}
                default->{}
            }
            if(put!=null&&!put.equals(old))store.set(x,y,z,put);
        }}
        return new Laid(air,water,shell);
    }
}
