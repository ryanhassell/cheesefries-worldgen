package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.RiverCaveCascades;

/** Chunk-local realization and repair of accepted profile-following cave-river cascades. */
public final class RiverCaveCascadeBlocks {
    private RiverCaveCascadeBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public record Laid(int air,int water,int falling,int solids) {}
    private static final Laid NOTHING=new Laid(0,0,0,0);

    public static Laid carve(RiverCaveCascades cascades,int minX,int minZ,int minY,int maxY,
                             Rock rock,Skip later,Store store) {
        return write(cascades,minX,minZ,minY,maxY,rock,later,store,false);
    }

    public static Laid settle(RiverCaveCascades cascades,int minX,int minZ,int minY,int maxY,
                              Rock rock,Skip later,Store store) {
        return write(cascades,minX,minZ,minY,maxY,rock,later,store,true);
    }

    private static Laid write(RiverCaveCascades cascades,int minX,int minZ,int minY,int maxY,
                              Rock rock,Skip later,Store store,boolean repair) {
        var bodies=cascades.bodiesNear(minX,minZ);
        if(bodies.isEmpty())return NOTHING;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var body:bodies){lo=Math.min(lo,body.minY());hi=Math.max(hi,body.maxY());}
        lo=Math.max(lo,minY);hi=Math.min(hi,maxY);
        if(lo>hi)return NOTHING;
        int air=0,water=0,falling=0,solids=0;
        var empty=Blocks.AIR.defaultBlockState();
        var source=Blocks.WATER.defaultBlockState();
        var fall=source.setValue(LiquidBlock.LEVEL,8);
        for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)for(int y=lo;y<=hi;y++) {
            var code=cascades.code(x,y,z);
            if(code==RiverCaveCascades.Block.KEEP||later.at(x,y,z))continue;
            var old=store.get(x,y,z);
            if(RiverCaveFeatureBlocks.protectedCell(old))continue;
            if(repair&&code==RiverCaveCascades.Block.AIR&&fullSolid(old)
                    &&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY))continue;
            BlockState placed=null;
            switch(code) {
                // The model publishes the exact validated dry route. Keeping the containing accepted gorge AIR
                // authoritative also preserves that route while feature settlement repairs the whole bounded chamber.
                case AIR -> {if(!repair||!old.isAir())placed=empty;if(placed!=null)air++;}
                case WATER -> {if(!old.is(Blocks.WATER)||!old.getFluidState().isSource())placed=source;if(placed!=null)water++;}
                case FALLING -> {if(!old.equals(fall))placed=fall;if(placed!=null)falling++;}
                case SHELL,FLOOR,BANK -> {if(!fullSolid(old))placed=rock.at(x,y,z);if(placed!=null)solids++;}
                default -> {}
            }
            if(placed!=null&&!placed.equals(old))store.set(x,y,z,placed);
        }
        return new Laid(air,water,falling,solids);
    }

    private static boolean fullSolid(BlockState state) {
        return state.getFluidState().isEmpty()
                &&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
    }
}
