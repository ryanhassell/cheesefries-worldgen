package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.LostWorldSediment;
import org.realisticworldgen.planet.LostWorldVegetation;
import org.realisticworldgen.planet.LostWorlds;

/** Chunk-local realization of immutable collapse, support, transported material and forest plans. */
public final class LostWorldBlocks {
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public record Laid(int air,int fill,int supports,int plants) {}
    private LostWorldBlocks() {}

    /** Restores the modeled collapse after features, leaving protected cells in place. A structure may
     *  still have pending loot, so check the current state before clearing or filling any of its blocks. */
    public static Laid place(LostWorlds worlds,LostWorldVegetation vegetation,int minX,int minZ,int minY,int maxY,
                             Rock rock,Skip later,Store store,boolean plants) {
        int air=0,fill=0,supports=0,trees=0;
        for(var body:worlds.nearChunk(minX,minZ)) {
            for(var foundation:body.foundations) {
                int x=foundation.x(),y=foundation.y(),z=foundation.z();
                if(!inside(x,y,z,minX,minZ,minY,maxY)||later.at(x,y,z))continue;
                var old=store.get(x,y,z);
                if(!fullSolid(old)&&!SolverBlocks.protectedCell(old)){store.set(x,y,z,rock.at(x,y,z));supports++;}
            }
            for(var cell:body.cells())if(cell.block()==LostWorlds.Block.AIR) {
                int x=cell.x(),y=cell.y(),z=cell.z();
                if(!inside(x,y,z,minX,minZ,minY,maxY)||later.at(x,y,z))continue;
                if(clear(store,x,y,z,minX,minZ,maxY,plants))air++;
            }
            // The source roof is gone through its reserved skylight. Clear only these opening columns, not the rim forest.
            for(var opening:body.opening)for(int y=opening.surfaceY()+1;y<=opening.surfaceY()+7;y++) {
                int x=opening.x(),z=opening.z();
                if(!inside(x,y,z,minX,minZ,minY,maxY)||!body.reserved(x,y,z)||later.at(x,y,z))continue;
                if(clear(store,x,y,z,minX,minZ,maxY,plants))air++;
            }
            for(var cell:LostWorldSediment.allocate(body)) {
                int x=cell.x(),y=cell.y(),z=cell.z();
                if(!inside(x,y,z,minX,minZ,minY,maxY)||later.at(x,y,z))continue;
                if(SolverBlocks.protectedCell(store.get(x,y,z)))continue;
                var source=cell.source();
                var state=source.kind()==LostWorlds.SourceKind.SOIL
                        ?(cell.forest()?Blocks.GRASS_BLOCK:Blocks.COARSE_DIRT).defaultBlockState()
                        :rock.at(source.x(),source.y(),source.z());
                store.set(x,y,z,state);fill++;
            }
            // Reassert feet, head, and step-up head sweep in the retained route after all surface features.
            for(var step:body.route)for(int dy=0;dy<=2;dy++) {
                int x=step.x(),y=step.feetY()+dy,z=step.z();
                if(!inside(x,y,z,minX,minZ,minY,maxY)||later.at(x,y,z)||!body.reserved(x,y,z))continue;
                if(dy==2&&!headSweep(body,step))continue;
                if(clear(store,x,y,z,minX,minZ,maxY,plants))air++;
            }
            if(plants)for(var tree:vegetation.plan(body).trees())for(var cell:tree.cells()) {
                int x=cell.x(),y=cell.y(),z=cell.z();
                if(!inside(x,y,z,minX,minZ,minY,maxY)||later.at(x,y,z))continue;
                if(SolverBlocks.protectedCell(store.get(x,y,z)))continue;
                var state=cell.block()==LostWorldVegetation.Block.LOG
                        ?(tree.tropical()?Blocks.JUNGLE_LOG:Blocks.OAK_LOG).defaultBlockState()
                        :(tree.tropical()?Blocks.JUNGLE_LEAVES:Blocks.OAK_LEAVES).defaultBlockState()
                            .setValue(BlockStateProperties.PERSISTENT,false)
                            .setValue(BlockStateProperties.DISTANCE,Math.abs(x-tree.x())+Math.abs(z-tree.z())
                                    +Math.max(0,y-tree.soilY()-tree.height()));
                store.set(x,y,z,state);trees++;
            }
        }
        return new Laid(air,fill,supports,trees);
    }
    private static boolean clear(Store store,int x,int y,int z,int minX,int minZ,int maxY,boolean repair) {
        var old=store.get(x,y,z);
        if(old.isAir()||SolverBlocks.protectedCell(old))return false;
        // Only the second pass (with vegetation) runs after structures. A waterlogged feature
        // can refill the route on its next fluid tick even though its own cell was left alone.
        if(repair&&fullSolid(old)&&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY))return false;
        store.set(x,y,z,Blocks.AIR.defaultBlockState());
        return true;
    }
    private static boolean headSweep(LostWorlds.Body body,LostWorlds.RouteStep step) {
        for(var other:body.route)if(other.feetY()==step.feetY()+1&&Math.abs(other.x()-step.x())+Math.abs(other.z()-step.z())==1)return true;
        return false;
    }
    private static boolean inside(int x,int y,int z,int minX,int minZ,int minY,int maxY) {
        return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16&&y>=minY&&y<=maxY;
    }
    private static boolean fullSolid(BlockState state) {
        return state.getFluidState().isEmpty()&&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
    }
}
