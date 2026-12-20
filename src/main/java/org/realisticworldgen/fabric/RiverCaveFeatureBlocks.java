package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import org.realisticworldgen.planet.RiverCaveFeatures;

/** Chunk-local placement and repair for the authoritative large river feature volume. */
public final class RiverCaveFeatureBlocks {
    private RiverCaveFeatureBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public record Laid(int air,int water,int falling,int banks,int seals) {}
    private static final Laid NOTHING=new Laid(0,0,0,0,0);

    /** Shared by the initial carve and by repairs after vanilla decoration, including in
     *  neighboring chunks. Inspect the actual state, not the model's earlier prediction. */
    static boolean protectedCell(BlockState state) {
        return SolverBlocks.protectedCell(state);
    }

    public static Laid carve(RiverCaveFeatures features,int minX,int minZ,int minY,int maxY,
                             Rock rock,Skip later,Store store) {
        if(!features.touches(minX,minZ))return NOTHING;
        var codes=features.codes(minX,minZ);int y0=Math.max(minY,codes.minY),y1=Math.min(maxY,codes.maxY);
        if(y0>y1)return NOTHING;int air=0,water=0,falling=0,banks=0,seals=0;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(int y=y0;y<=y1;y++) {
            var code=codes.at(x,y,z);if(code==RiverCaveFeatures.Block.KEEP||later.at(x,y,z))continue;
            BlockState state=null,old=store.get(x,y,z);
            if(protectedCell(old))continue;
            switch(code) {
                case AIR -> {state=Blocks.AIR.defaultBlockState();air++;}
                case WATER -> {state=Blocks.WATER.defaultBlockState();water++;}
                case FALLING -> {state=Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,8);falling++;}
                case FLOOR -> {state=rock.at(x,y,z);banks++;}
                case BANK -> {state=rock.at(x,y,z);banks++;}
                case SHELL -> {if(!fullSolid(old)){state=rock.at(x,y,z);seals++;}}
                default -> {}
            }
            if(state!=null&&!state.equals(old))store.set(x,y,z,state);
        }
        return new Laid(air,water,falling,banks,seals);
    }

    /** Restores water heads, falling columns and the one-block containment shell after later features. */
    public static void settle(RiverCaveFeatures features,int minX,int minZ,int minY,int maxY,
                              Rock rock,Skip later,Store store) {
        if(!features.touches(minX,minZ))return;
        var codes=features.codes(minX,minZ);int y0=Math.max(minY,codes.minY),y1=Math.min(maxY,codes.maxY);if(y0>y1)return;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++)for(int y=y0;y<=y1;y++) {
            var code=codes.at(x,y,z);
            if(code==RiverCaveFeatures.Block.KEEP||later.at(x,y,z))continue;
            var old=store.get(x,y,z);
            if(protectedCell(old))continue;
            BlockState state=null;
            if(code==RiverCaveFeatures.Block.WATER)state=Blocks.WATER.defaultBlockState();
            else if(code==RiverCaveFeatures.Block.FALLING)state=Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,8);
            else if(code==RiverCaveFeatures.Block.AIR&&!old.isAir()&&(!old.getFluidState().isEmpty()
                    ||old.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO))) {
                if(old.getFluidState().isEmpty()&&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY))continue;
                state=Blocks.AIR.defaultBlockState();
            }
            else if((code==RiverCaveFeatures.Block.SHELL||code==RiverCaveFeatures.Block.BANK||code==RiverCaveFeatures.Block.FLOOR)
                    &&!fullSolid(old))state=rock.at(x,y,z);
            if(state!=null&&!state.equals(old))store.set(x,y,z,state);
        }
    }
    private static boolean fullSolid(BlockState state){return state.getFluidState().isEmpty()
            &&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
}
