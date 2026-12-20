package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.RockArches;

/** Chunk-local realization and post-feature repair for E2 fin arches. */
public final class RockArchBlocks {
    private RockArchBlocks() {}
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public interface ExistingVoid extends Skip {}
    public record Laid(int air,int seals) {}
    private static final Laid NOTHING=new Laid(0,0);

    public static Laid carve(RockArches arches,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return carve(arches,minX,minZ,minY,maxY,rock,(x,y,z)->false,store);
    }
    public static Laid carve(RockArches arches,int minX,int minZ,int minY,int maxY,Rock rock,
                             ExistingVoid existing,Store store) {
        if(!arches.touches(minX,minZ)) return NOTHING;
        int air=0;var empty=Blocks.AIR.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=arches.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                var old=store.get(x,y,z);
                if(!old.isAir()) {
                    if(SolverBlocks.protectedCell(old)) continue;
                    store.set(x,y,z,empty);
                }
                air++;
            }
        }
        return new Laid(air,seal(arches,minX,minZ,minY,maxY,rock,existing,store,true));
    }
    public static int settle(RockArches arches,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip) {
        if(!arches.touches(minX,minZ)) return 0;
        int fixed=0;var empty=Blocks.AIR.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=arches.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                if(skip.at(x,y,z)) continue;
                var old=store.get(x,y,z);
                // Even a waterlogging change can replace a pending block entity with a dummy.
                if(old.isAir()||SolverBlocks.protectedCell(old)) continue;
                BlockState put=null;
                if(old.getBlock() instanceof LiquidBlock) put=empty;
                else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&old.getValue(BlockStateProperties.WATERLOGGED))
                    put=old.setValue(BlockStateProperties.WATERLOGGED,false);
                if(put!=null&&!put.equals(old)) {store.set(x,y,z,put);fixed++;}
            }
        }
        return fixed+seal(arches,minX,minZ,minY,maxY,rock,skip,store,false);
    }
    private static int seal(RockArches arches,int minX,int minZ,int minY,int maxY,Rock rock,Skip skip,
                            Store store,boolean drySkipOnly) {
        int seals=0;int[][] around={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=arches.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) for(var d:around) {
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<minX||nx>=minX+16||nz<minZ||nz>=minZ+16||ny<minY||ny>maxY
                        ||!arches.owns(nx,ny,nz)||arches.claims(nx,ny,nz)) continue;
                var old=store.get(nx,ny,nz);
                if(skip.at(nx,ny,nz)&&(!drySkipOnly||old.isAir()&&old.getFluidState().isEmpty())) continue;
                if((old.isAir()||!old.getFluidState().isEmpty())&&!SolverBlocks.protectedCell(old)) {
                    store.set(nx,ny,nz,rock.at(nx,ny,nz));seals++;
                }
            }
        }
        return seals;
    }
}
