package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.RiverEntrenchedMeanders;

/** Chunk-local realization and repair of accepted entrenched cave-river bends. */
public final class RiverEntrenchedMeanderBlocks {
    private RiverEntrenchedMeanderBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public record Laid(int air,int solids) {}
    private static final Laid NOTHING=new Laid(0,0);

    public static Laid carve(RiverEntrenchedMeanders meanders,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store){return write(meanders,minX,minZ,minY,maxY,rock,later,store,false);}
    public static Laid settle(RiverEntrenchedMeanders meanders,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store){return write(meanders,minX,minZ,minY,maxY,rock,later,store,true);}
    private static Laid write(RiverEntrenchedMeanders meanders,int minX,int minZ,int minY,int maxY,Rock rock,Skip later,Store store,boolean repair){var bodies=meanders.bodiesNear(minX,minZ);if(bodies.isEmpty())return NOTHING;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;for(var b:bodies){lo=Math.min(lo,b.minY());hi=Math.max(hi,b.maxY());}lo=Math.max(lo,minY);hi=Math.min(hi,maxY);if(lo>hi)return NOTHING;
        int air=0,solids=0;var empty=Blocks.AIR.defaultBlockState();for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)for(int y=lo;y<=hi;y++){
            var code=meanders.code(x,y,z);
            if(code==RiverEntrenchedMeanders.Block.KEEP||later.at(x,y,z))continue;
            var old=store.get(x,y,z);
            if(RiverCaveFeatureBlocks.protectedCell(old))continue;
            if(repair&&code==RiverEntrenchedMeanders.Block.AIR&&fullSolid(old)
                    &&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY))continue;
            BlockState placed=null;
            if(code==RiverEntrenchedMeanders.Block.AIR){if(!repair||!old.isAir())placed=empty;if(placed!=null)air++;}
            else if(!fullSolid(old)){placed=rock.at(x,y,z);solids++;}if(placed!=null&&!placed.equals(old))store.set(x,y,z,placed);}return new Laid(air,solids);}
    private static boolean fullSolid(BlockState state){return state.getFluidState().isEmpty()&&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
}
