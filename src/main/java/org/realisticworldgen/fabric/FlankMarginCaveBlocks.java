package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.FlankMarginCaves;

/** Chunk-local realization and final fluid repair for A12 historic shoreline mixing chambers. */
public final class FlankMarginCaveBlocks {
    private FlankMarginCaveBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public interface ExistingVoid extends Skip {}
    public record Laid(int air,int water,int seals) {}
    private static final Laid NOTHING=new Laid(0,0,0);
    private static final int[][] SIDES={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    public static Laid carve(FlankMarginCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return carve(caves,minX,minZ,minY,maxY,rock,(x,y,z)->false,store);
    }
    public static Laid carve(FlankMarginCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,
                             ExistingVoid existing,Store store) {
        if(!caves.touches(minX,minZ)) return NOTHING;
        int air=0,water=0;var empty=Blocks.AIR.defaultBlockState();var source=Blocks.WATER.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                byte code=caves.code(x,y,z);BlockState put=code==FlankMarginCaves.WATER?source:empty;
                var old=store.get(x,y,z);
                if(!old.equals(put)) {
                    if(SeaCaveBlocks.protectedCell(old)) continue;
                    store.set(x,y,z,put);
                }
                if(code==FlankMarginCaves.WATER) water++;else air++;
            }
        }
        return new Laid(air,water,seal(caves,minX,minZ,minY,maxY,rock,existing,store,true));
    }

    /** Reasserts the modeled present water state and the accepted entrance route after later feature placement. */
    public static int settle(FlankMarginCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip) {
        if(!caves.touches(minX,minZ)) return 0;
        int fixed=0;var empty=Blocks.AIR.defaultBlockState();var source=Blocks.WATER.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                if(skip.at(x,y,z)) continue;
                byte code=caves.code(x,y,z);var old=store.get(x,y,z);BlockState put=null;boolean route=caves.accessRoute(x,y,z);
                if(code==FlankMarginCaves.WATER) {
                    if(!route&&old.hasProperty(BlockStateProperties.WATERLOGGED)&&old.getValue(BlockStateProperties.WATERLOGGED)
                            &&old.getFluidState().isSource()) continue;
                    if(!old.is(Blocks.WATER)||!old.getFluidState().isSource()) put=source;
                } else if(route&&!old.isAir()) {
                    if(SeaCaveBlocks.keepWall(old,store::get,x,y,z,minX,minZ,maxY))continue;
                    put=empty;
                } else if(old.getBlock() instanceof LiquidBlock) put=empty;
                else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&old.getValue(BlockStateProperties.WATERLOGGED))
                    put=old.setValue(BlockStateProperties.WATERLOGGED,false);
                if(put!=null&&!put.equals(old)&&!SeaCaveBlocks.protectedCell(old)) {store.set(x,y,z,put);fixed++;}
            }
        }
        return fixed+seal(caves,minX,minZ,minY,maxY,rock,skip,store,false);
    }

    private static int seal(FlankMarginCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip skip,
                            Store store,boolean drySkipOnly) {
        int seals=0;
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) for(var d:SIDES) {
                byte source=caves.code(x,y,z);int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<minX||nx>=minX+16||nz<minZ||nz>=minZ+16||ny<minY||ny>maxY
                        ||caves.claims(nx,ny,nz)||!caves.owns(nx,ny,nz)) continue;
                var old=store.get(nx,ny,nz);
                if(skip.at(nx,ny,nz)&&(!drySkipOnly||source==FlankMarginCaves.AIR&&old.isAir()&&old.getFluidState().isEmpty())) continue;
                if((old.isAir()||!old.getFluidState().isEmpty())&&!SeaCaveBlocks.protectedCell(old)) {
                    if(!drySkipOnly&&SeaCaveBlocks.openLid(old,store::get,nx,ny,nz,minY))continue;
                    store.set(nx,ny,nz,rock.at(nx,ny,nz));seals++;
                }
            }
        }
        return seals;
    }
}
