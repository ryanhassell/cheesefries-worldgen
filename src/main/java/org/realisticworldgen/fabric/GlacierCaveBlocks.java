package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.GlacierCaves;
import org.realisticworldgen.planet.GlacierCaveBranches;

/** BUILD-stage realization of C2 glacier meltwater conduits after the glacier ice itself has been laid.
 * Both passes preserve protected cells. Even waterlogging an unopened chest through WorldGenRegion
 * can replace its pending loot record with a dummy block entity.
 * Falling cells are written with liquid level 8. This adapter does not schedule fluid ticks; the prefilled shaft is
 * complete at generation time, while later fluid simulation remains the world's responsibility. */
public final class GlacierCaveBlocks {
    private GlacierCaveBlocks(){}
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public record Laid(int water,int ice) {}
    public static Laid carve(GlacierCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip){
        return apply(caves,minX,minZ,minY,maxY,rock,store,skip,false);
    }
    public static Laid settle(GlacierCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip){
        return apply(caves,minX,minZ,minY,maxY,rock,store,skip,true);
    }
    /** Final C2 union: either family's water wins over either shell, so neither settle pass can close the junction. */
    public static Laid carveComposite(GlacierCaves caves,GlacierCaveBranches branches,int minX,int minZ,int minY,
                                      int maxY,Rock rock,Store store,Skip skip) {
        return applyComposite(caves,branches,minX,minZ,minY,maxY,rock,store,skip,false);
    }
    public static Laid settleComposite(GlacierCaves caves,GlacierCaveBranches branches,int minX,int minZ,int minY,
                                       int maxY,Rock rock,Store store,Skip skip) {
        return applyComposite(caves,branches,minX,minZ,minY,maxY,rock,store,skip,true);
    }
    private static Laid apply(GlacierCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip,boolean settle){
        if(!caves.touches(minX,minZ))return new Laid(0,0);
        int water=0,ice=0;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++){
            int[] bounds=caves.bounds(x,z);
            if(bounds.length==0)continue;
            for(int y=Math.max(minY,bounds[0]);y<=Math.min(maxY,bounds[1]);y++){
                var code=caves.code(x,y,z);
                if(code==GlacierCaves.Code.KEEP||skip.at(x,y,z))continue;
                BlockState old=store.get(x,y,z),put=null;
                if(SolverBlocks.protectedCell(old))continue;
                if(code==GlacierCaves.Code.WATER||code==GlacierCaves.Code.FALLING){
                    BlockState flow=Blocks.WATER.defaultBlockState()
                            .setValue(LiquidBlock.LEVEL,code==GlacierCaves.Code.FALLING?8:0);
                    if(!settle||old.isAir()||old.getBlock()instanceof LiquidBlock
                            ||old.is(Blocks.PACKED_ICE)||old.is(Blocks.BLUE_ICE)||old.is(Blocks.ICE)
                            ||old.is(Blocks.SNOW_BLOCK)||old.is(Blocks.CALCITE)||old.equals(rock.at(x,y,z)))put=flow;
                    else if(old.hasProperty(BlockStateProperties.WATERLOGGED)
                            &&!old.getValue(BlockStateProperties.WATERLOGGED))
                        put=old.setValue(BlockStateProperties.WATERLOGGED,true);
                    water++;
                } else {
                    if(!settle||old.isAir()||!old.getFluidState().isEmpty())
                        put=Blocks.PACKED_ICE.defaultBlockState();
                    ice++;
                }
                if(put!=null&&!put.equals(old))store.set(x,y,z,put);
            }
        }
        return new Laid(water,ice);
    }

    private static Laid applyComposite(GlacierCaves caves,GlacierCaveBranches branches,int minX,int minZ,int minY,
                                       int maxY,Rock rock,Store store,Skip skip,boolean settle) {
        if(!caves.touches(minX,minZ)&&!branches.touches(minX,minZ))return new Laid(0,0);
        int water=0,ice=0;
        for(int x=minX;x<minX+16;x++)for(int z=minZ;z<minZ+16;z++) {
            int[] parentBounds=caves.bounds(x,z),branchBounds=branches.bounds(x,z);
            if(parentBounds.length==0&&branchBounds.length==0)continue;
            int lo=parentBounds.length==0?branchBounds[0]:branchBounds.length==0?parentBounds[0]:Math.min(parentBounds[0],branchBounds[0]);
            int hi=parentBounds.length==0?branchBounds[1]:branchBounds.length==0?parentBounds[1]:Math.max(parentBounds[1],branchBounds[1]);
            for(int y=Math.max(minY,lo);y<=Math.min(maxY,hi);y++) {
                var parentCode=caves.code(x,y,z);var branchCode=branches.code(x,y,z);
                boolean parentWet=parentCode==GlacierCaves.Code.WATER||parentCode==GlacierCaves.Code.FALLING;
                boolean branchWet=branchCode==GlacierCaveBranches.Code.WATER||branchCode==GlacierCaveBranches.Code.FALLING;
                boolean owned=parentCode!=GlacierCaves.Code.KEEP||branchCode!=GlacierCaveBranches.Code.KEEP;
                if(!owned||skip.at(x,y,z))continue;
                boolean wet=branchWet||parentWet;
                boolean falling=branchCode==GlacierCaveBranches.Code.FALLING
                        ||parentCode==GlacierCaves.Code.FALLING;
                BlockState old=store.get(x,y,z),put=null;
                if(SolverBlocks.protectedCell(old))continue;
                if(wet) {
                    BlockState flow=Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,falling?8:0);
                    if(!settle||old.isAir()||old.getBlock()instanceof LiquidBlock||old.is(Blocks.PACKED_ICE)
                            ||old.is(Blocks.BLUE_ICE)||old.is(Blocks.ICE)||old.is(Blocks.SNOW_BLOCK)
                            ||old.is(Blocks.CALCITE)||old.equals(rock.at(x,y,z)))put=flow;
                    else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&!old.getValue(BlockStateProperties.WATERLOGGED))
                        put=old.setValue(BlockStateProperties.WATERLOGGED,true);
                    water++;
                } else if(branchCode==GlacierCaveBranches.Code.BED_ROCK) {
                    put=rock.at(x,y,z);ice++;
                } else {
                    if(!settle||old.isAir()||!old.getFluidState().isEmpty())put=Blocks.PACKED_ICE.defaultBlockState();
                    ice++;
                }
                if(put!=null&&!put.equals(old))store.set(x,y,z,put);
            }
        }
        return new Laid(water,ice);
    }
}
