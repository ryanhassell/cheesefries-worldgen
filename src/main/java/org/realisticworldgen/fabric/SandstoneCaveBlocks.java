package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.SandstoneCaves;

/** Places E1 sandstone shelters from their final model volume. All reads and writes are limited to this chunk. */
public final class SandstoneCaveBlocks {
    private SandstoneCaveBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    /** A later authoritative family owns this cell. */
    public interface Skip {boolean at(int x,int y,int z);}
    /** A dry void authored by an earlier family; its intersection remains an open junction. */
    public interface ExistingVoid extends Skip {}
    public record Laid(int air,int seals) {}
    private static final Laid NOTHING=new Laid(0,0);

    public static Laid carve(SandstoneCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return carve(caves,minX,minZ,minY,maxY,rock,(x,y,z)->false,store);
    }
    public static Laid carve(SandstoneCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,
                             ExistingVoid existingVoid,Store store) {
        if(!caves.touches(minX,minZ)) return NOTHING;
        int air=0;var empty=Blocks.AIR.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                var old=store.get(x,y,z);
                if(!old.isAir()) {
                    if(SolverBlocks.protectedCell(old)) continue;
                    store.set(x,y,z,empty);
                }
                air++;
            }
        }
        return new Laid(air,seal(caves,minX,minZ,minY,maxY,rock,existingVoid,store,true));
    }

    /** Repairs later fluid intrusion without replacing solid cave decoration. */
    public static int settle(SandstoneCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip) {
        if(!caves.touches(minX,minZ)) return 0;
        int fixed=0;var empty=Blocks.AIR.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                if(skip.at(x,y,z)) continue;
                var old=store.get(x,y,z);
                // Even a waterlogging change can replace a pending block entity with a dummy.
                if(old.isAir()||SolverBlocks.protectedCell(old)) continue;
                BlockState laid=null;
                if(old.getBlock() instanceof LiquidBlock) laid=empty;
                else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&old.getValue(BlockStateProperties.WATERLOGGED))
                    laid=old.setValue(BlockStateProperties.WATERLOGGED,false);
                if(laid!=null&&!laid.equals(old)) {store.set(x,y,z,laid);fixed++;}
            }
        }
        return fixed+seal(caves,minX,minZ,minY,maxY,rock,skip,store,false);
    }

    private static int seal(SandstoneCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip skip,
                            Store store,boolean drySkipOnly) {
        int seals=0;
        // owns() includes the one-block shell and omits the intentional open cliff face. The halo lets a hollow in the
        // neighbouring chunk repair its wall in this chunk without reading or writing that neighbour.
        int[][] neighbour={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) for(int[] d:neighbour) {
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<minX||nx>=minX+16||nz<minZ||nz>=minZ+16||ny<minY||ny>maxY
                        ||!caves.owns(nx,ny,nz)||caves.claims(nx,ny,nz)) continue;
                var old=store.get(nx,ny,nz);
                if(skip.at(nx,ny,nz)&&(!drySkipOnly||old.isAir()&&old.getFluidState().isEmpty())) continue;
                if((old.isAir()||!old.getFluidState().isEmpty())&&!SolverBlocks.protectedCell(old)) {store.set(nx,ny,nz,rock.at(nx,ny,nz));seals++;}
            }
        }
        return seals;
    }
}
