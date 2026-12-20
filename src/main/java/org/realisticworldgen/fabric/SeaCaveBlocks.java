package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.SeaCaves;

/** Chunk-local realization and post-feature repair for D1 wave-cut sea caves. */
public final class SeaCaveBlocks {
    private SeaCaveBlocks() {}

    /** Coastal hollows, shafts and seals can be repaired after structures and neighboring features.
     *  Check the current block state without loading a block entity or its loot. */
    static boolean protectedCell(BlockState state) {
        return state.hasBlockEntity()||state.is(BlockTags.FEATURES_CANNOT_REPLACE)
                ||state.is(EruptionWritesLevel.PLAYER_BUILT)||state.is(Blocks.STRUCTURE_VOID)
                ||state.getDestroySpeed(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)<0;
    }

    /** A dry access route can be obstructed by the last wall keeping a waterlogged structure out. */
    static boolean keepWall(BlockState old,SolverBlocks.Read read,int x,int y,int z,int minX,int minZ,int maxY) {
        return old.getFluidState().isEmpty()&&old.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)
                &&SolverBlocks.holdsBackWater(read,x,y,z,minX,minZ,maxY);
    }

    /** Preserve existing lid space. Never dig a new opening in a seal. */
    static boolean openLid(BlockState old,SolverBlocks.Read read,int x,int y,int z,int minY) {
        return old.isAir()&&y>minY&&read.get(x,y-1,z).getBlock() instanceof net.minecraft.world.level.block.AbstractChestBlock<?>;
    }

    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public interface ExistingVoid extends Skip {}
    public record Laid(int air,int water,int seals) {}
    private static final Laid NOTHING=new Laid(0,0,0);
    private static final int[][] AROUND={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    public static Laid carve(SeaCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return carve(caves,minX,minZ,minY,maxY,rock,(x,y,z)->false,store);
    }
    public static Laid carve(SeaCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,
                             ExistingVoid existing,Store store) {
        if(!caves.touches(minX,minZ)) return NOTHING;
        int air=0,water=0;var empty=Blocks.AIR.defaultBlockState();var source=Blocks.WATER.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                byte code=caves.code(x,y,z);var put=code==SeaCaves.WATER?source:empty;
                var old=store.get(x,y,z);
                if(!old.equals(put)) {
                    if(protectedCell(old)) continue;
                    store.set(x,y,z,put);
                }
                if(code==SeaCaves.WATER) water++;else air++;
            }
        }
        return new Laid(air,water,seal(caves,minX,minZ,minY,maxY,rock,existing,store,true));
    }

    public static int settle(SeaCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Store store,Skip skip) {
        if(!caves.touches(minX,minZ)) return 0;
        int fixed=0;var empty=Blocks.AIR.defaultBlockState();var source=Blocks.WATER.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                if(skip.at(x,y,z)) continue;
                byte code=caves.code(x,y,z);var old=store.get(x,y,z);BlockState put=null;
                boolean route=caves.accessRoute(x,y,z);
                if(code==SeaCaves.WATER) {
                    // A waterlogged solid feature is already a sealed source-water cell; retain the feature rather
                    // than replacing it with a bare water block during the post-feature repair pass.
                    if(!route&&old.hasProperty(BlockStateProperties.WATERLOGGED)
                            &&old.getValue(BlockStateProperties.WATERLOGGED)&&old.getFluidState().isSource()) continue;
                    if(!old.is(Blocks.WATER)||!old.getFluidState().isSource()) put=source;
                } else if(route&&!old.isAir()) {
                    if(keepWall(old,store::get,x,y,z,minX,minZ,maxY))continue;
                    put=empty;
                } else if(old.getBlock() instanceof LiquidBlock) put=empty;
                else if(old.hasProperty(BlockStateProperties.WATERLOGGED)&&old.getValue(BlockStateProperties.WATERLOGGED))
                    put=old.setValue(BlockStateProperties.WATERLOGGED,false);
                if(put!=null&&!put.equals(old)&&!protectedCell(old)) {store.set(x,y,z,put);fixed++;}
            }
        }
        return fixed+seal(caves,minX,minZ,minY,maxY,rock,skip,store,false);
    }

    private static int seal(SeaCaves caves,int minX,int minZ,int minY,int maxY,Rock rock,Skip skip,
                            Store store,boolean drySkipOnly) {
        int seals=0;
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=caves.hollowSpans(x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) for(var d:AROUND) {
                byte source=caves.code(x,y,z);
                int nx=x+d[0],ny=y+d[1],nz=z+d[2];
                if(nx<minX||nx>=minX+16||nz<minZ||nz>=minZ+16||ny<minY||ny>maxY
                        ||caves.claims(nx,ny,nz)||!caves.owns(nx,ny,nz)) continue;
                var old=store.get(nx,ny,nz);
                // Only a dry part of this cave may retain an earlier dry junction. Water closes an earlier void so the
                // sea cannot drain sideways into a cave whose own head said it was dry.
                if(skip.at(nx,ny,nz)&&(!drySkipOnly
                        ||source==SeaCaves.AIR&&old.isAir()&&old.getFluidState().isEmpty())) continue;
                if((old.isAir()||!old.getFluidState().isEmpty())&&!protectedCell(old)) {
                    if(!drySkipOnly&&openLid(old,store::get,nx,ny,nz,minY))continue;
                    store.set(nx,ny,nz,rock.at(nx,ny,nz));seals++;
                }
            }
        }
        return seals;
    }
}
