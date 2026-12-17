package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.BrinePools;

/** R217. The blocks of a brine pool: the carve after the fill and the dressing after the surface pass, each a translation of
 *  {@link BrinePools.Column}'s codes into block states over any block store, so the generator lays them in a chunk and a test
 *  lays them in memory by the same code. */
final class BrinePoolBlocks {
    private BrinePoolBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** A column's own ground: the first solid block at or under {@code from}, read from its blocks, since the fill's
     *  interpolation can leave it a block from the model's height. Brine, water and air are not ground. */
    static int ground(Store store,int x,int z,int from,int minY) {
        for(int y=from;y>=minY;y--) {
            var state=store.get(x,y,z);
            if(!state.isAir()&&state.getFluidState().isEmpty()) return y;
        }
        return minY-1;
    }

    /** Cuts the pools into the sixteen columns at (minX, minZ): the bowl lowered into the ground, sea water over the part of
     *  it above the brine, brine to the pool's surface, and on the first blocks of shore rock laid up to the surface wherever
     *  the fill left the ground lower, so the brine is held; under the brine and behind that shore, air, fluid or a replaceable
     *  block the fill left (a noise cave, an aquifer's pocket) becomes rock too. */
    static void carve(BrinePools pools,int minX,int minZ,int minY,int maxY,int sea,BlockState rock,Store store) {
        if(!pools.touches(minX,minZ)) return;
        var water=Blocks.WATER.defaultBlockState();var brine=WorldgenContent.BRINE.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=pools.column(bx,bz);
            if(column==null) continue;
            int top=ground(store,bx,bz,Math.min(sea,maxY),minY);
            if(top<minY) continue;
            for(int y=Math.max(minY,column.low(top));y<=Math.min(maxY,column.high(top));y++) {
                var code=column.carve(y,top);
                if(code==BrinePools.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                var laid=switch(code) {
                    case BRINE -> brine;
                    case WATER -> water;
                    // Over the fill's ground, always; under it, only into what a cave or aquifer left open.
                    case SEAL -> y>top||old.isAir()||!old.getFluidState().isEmpty()||old.canBeReplaced()?rock:null;
                    default -> null;
                };
                if(laid!=null&&laid!=old) store.set(bx,y,bz,laid);
            }
        }
    }

    /** Dresses the pools in the sixteen columns at (minX, minZ) after the surface pass, where {@code ground} is each column's
     *  top solid block: halite on a saturated pool's floor, the carbonate crust (calcite) or halite crust on the shore, the mussel
     *  bed laid into the shore's ground between the crust's patches, and waterlogged seep mussels heaped on the bed and thinning
     *  out past it. Only solid ground is dressed, and the live mussels only into water. */
    static void dress(BrinePools pools,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Store store) {
        if(!pools.touches(minX,minZ)) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=pools.column(bx,bz);
            if(column==null||column.shore<0) continue;
            int top=ground.applyAsInt(bx,bz);
            if(top<minY||top+1>maxY) continue;
            for(int y=top;y<=top+1;y++) {
                var code=column.dress(y,top);
                if(code==BrinePools.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                BlockState laid=switch(code) {
                    case CRUST -> old.getFluidState().isEmpty()&&!old.isAir()?Blocks.CALCITE.defaultBlockState():null;
                    case HALITE -> old.getFluidState().isEmpty()&&!old.isAir()?WorldgenContent.HALITE.defaultBlockState():null;
                    case MUSSEL_BED -> old.getFluidState().isEmpty()&&!old.isAir()?WorldgenContent.MUSSEL_BED.defaultBlockState():null;
                    case MUSSELS -> old.is(Blocks.WATER)&&old.getFluidState().isSource()
                            ?WorldgenContent.SEEP_MUSSELS.defaultBlockState().setValue(SeepMusselsBlock.WATERLOGGED,true):null;
                    default -> null;
                };
                if(laid!=null&&laid!=old) store.set(bx,y,bz,laid);
            }
        }
    }
}
