package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.LavaTubes;
import org.realisticworldgen.planet.VolcanicCaves;

/** Places B2 drained inflation lenses and their B4 roof-collapse pits from authoritative final block volumes. */
public final class VolcanicCaveBlocks {
    private VolcanicCaveBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Skip {boolean at(int x,int y,int z);}
    public interface ExistingVoid extends Skip {}
    public record Laid(int air,int rubble,int lining,int seals,int removedSolid) {}
    private static final Laid NOTHING=new Laid(0,0,0,0,0);

    public static Laid carve(VolcanicCaves caves,VolcanicCaves.Type type,int minX,int minZ,int minY,int maxY,
                             Rock rock,ExistingVoid existing,Store store) {
        if(!caves.touches(type,minX,minZ)) return NOTHING;
        int[] bounds=caves.yBounds(type,minX,minZ);if(bounds.length==0)return NOTHING;
        int air=0,rubble=0,lining=0,seals=0,removed=0,y0=Math.max(minY,bounds[0]),y1=Math.min(maxY,bounds[1]);
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) for(int y=y0;y<=y1;y++) {
            var code=caves.code(type,x,y,z);if(code==VolcanicCaves.Block.KEEP) continue;
            var old=store.get(x,y,z);
            if(SolverBlocks.protectedCell(old)) continue;
            BlockState laid=null;
            switch(code) {
                case AIR -> {if(!old.isAir()) {laid=Blocks.AIR.defaultBlockState();if(old.getFluidState().isEmpty())removed++;}air++;}
                case RUBBLE -> laid=LavaTubeBlocks.rubble(LavaTubes.rubble(caves.seed(),x,y,z));
                case FLOOR -> {if(!existing.at(x,y,z)||!old.isAir()&&!old.getFluidState().isEmpty()) laid=Blocks.SMOOTH_BASALT.defaultBlockState();lining++;}
                case LINING -> {if(!existing.at(x,y,z)||!old.isAir()&&!old.getFluidState().isEmpty()) laid=Blocks.BASALT.defaultBlockState();lining++;}
                case SHELL -> {if((old.isAir()||!old.getFluidState().isEmpty())
                        &&!(existing.at(x,y,z)&&old.isAir()&&old.getFluidState().isEmpty())) {laid=rock.at(x,y,z);seals++;}}
                default -> {}
            }
            if(laid!=null&&!laid.equals(old)) {store.set(x,y,z,laid);if(code==VolcanicCaves.Block.RUBBLE)rubble++;}
        }
        return new Laid(air,rubble,lining,seals,removed);
    }

    /** Restores the accepted access route to open air and repairs the authored shell after later features. */
    public static int settle(VolcanicCaves caves,VolcanicCaves.Type type,int minX,int minZ,int minY,int maxY,
                             Rock rock,Store store,Skip skip) {
        if(!caves.touches(type,minX,minZ)) return 0;int fixed=0;
        int[] bounds=caves.yBounds(type,minX,minZ);if(bounds.length==0)return 0;
        int y0=Math.max(minY,bounds[0]),y1=Math.min(maxY,bounds[1]);
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) for(int y=y0;y<=y1;y++) {
            if(skip.at(x,y,z)) continue;var code=caves.code(type,x,y,z);if(code==VolcanicCaves.Block.KEEP) continue;
            var old=store.get(x,y,z);
            if(SolverBlocks.protectedCell(old)) continue;
            BlockState laid=null;
            if(code==VolcanicCaves.Block.AIR&&caves.route(type,x,y,z)&&!old.isAir()) {
                // Keep an intact wall holding back a protected source. The region store checks across seams.
                if(old.getFluidState().isEmpty()&&old.isCollisionShapeFullBlock(
                        net.minecraft.world.level.EmptyBlockGetter.INSTANCE,net.minecraft.core.BlockPos.ZERO)
                        &&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY)) continue;
                laid=Blocks.AIR.defaultBlockState();
            } else if(code==VolcanicCaves.Block.RUBBLE&&(old.isAir()||!old.getFluidState().isEmpty()))
                laid=LavaTubeBlocks.rubble(LavaTubes.rubble(caves.seed(),x,y,z));
            else if((code==VolcanicCaves.Block.SHELL||code==VolcanicCaves.Block.LINING||code==VolcanicCaves.Block.FLOOR)
                    &&(old.isAir()||!old.getFluidState().isEmpty()))
                laid=code==VolcanicCaves.Block.FLOOR?Blocks.SMOOTH_BASALT.defaultBlockState():
                        code==VolcanicCaves.Block.LINING?Blocks.BASALT.defaultBlockState():rock.at(x,y,z);
            if(laid!=null&&!laid.equals(old)) {store.set(x,y,z,laid);fixed++;}
        }
        return fixed;
    }
}
